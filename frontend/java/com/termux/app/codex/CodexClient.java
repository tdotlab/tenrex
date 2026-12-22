package com.termux.app.codex;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs {@code codex app-server} and speaks its newline-delimited JSON-RPC over stdio.
 * Parsing happens on the reader thread; callbacks and listeners run on the main thread.
 * One instance lives for the whole app process, so the conversation survives the activity.
 */
public final class CodexClient {

    public interface Callback {
        void onResult(JSONObject result, JSONObject error);
    }

    public interface Listener {
        void onNotification(String method, JSONObject params);
        /** A request from the server (approvals, questions). Answer with {@link #respond}. */
        void onServerRequest(Object id, String method, JSONObject params);
        void onStateChanged(State state, String detail);
    }

    public enum State { STOPPED, STARTING, READY, EXITED }

    private static CodexClient sInstance;

    public static synchronized CodexClient get() {
        if (sInstance == null) sInstance = new CodexClient();
        return sInstance;
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mWriter = Executors.newSingleThreadExecutor();
    private final Map<Integer, Callback> mPending = new HashMap<>();
    private final List<Listener> mListeners = new ArrayList<>();
    private final StringBuilder mLog = new StringBuilder();

    private Process mProcess;
    private OutputStream mStdin;
    private int mNextId = 1;
    private State mState = State.STOPPED;
    private String mStateDetail = "";
    private JSONObject mInitializeResult;
    /** Chats with a turn running, and questions for the user (request id to chat), whether or not a
     *  screen is there to see them: the notification counts these. */
    private final Set<String> mWorking = new HashSet<>();
    private final Map<String, String> mAsking = new HashMap<>();

    private CodexClient() {}

    int working() { return mWorking.size(); }
    int asking() { return mAsking.size(); }

    private void track(String method, JSONObject p) {
        String chat = p.optString("threadId");
        switch (method) {
            case "turn/started": mWorking.add(chat); break;
            case "turn/completed":
            case "thread/closed":
                mWorking.remove(chat);
                mAsking.values().remove(chat);
                break;
            case "serverRequest/resolved": mAsking.remove(String.valueOf(p.opt("requestId"))); break;
            default: return;
        }
        Status.changed();
    }

    private void answered(Object id) {
        if (mAsking.remove(String.valueOf(id)) != null) Status.changed();
    }

    public State getState() { return mState; }
    public String getStateDetail() { return mStateDetail; }
    public JSONObject getInitializeResult() { return mInitializeResult; }

    public void addListener(Listener l) { if (!mListeners.contains(l)) mListeners.add(l); }
    public void removeListener(Listener l) { mListeners.remove(l); }

    public synchronized String getLog() { return mLog.toString(); }

    private synchronized void log(String line) {
        mLog.append(line).append('\n');
        if (mLog.length() > 200_000) mLog.delete(0, mLog.length() - 150_000);
    }

    /** Starts the server unless it is running. {@code env} is a full environment. */
    public void start(String codexPath, String cwd, Map<String, String> env, String version) {
        if (mState == State.STARTING || mState == State.READY) return;
        setState(State.STARTING, "Starting Codex");
        try {
            ProcessBuilder pb = new ProcessBuilder(codexPath, "app-server");
            pb.directory(new File(cwd));
            pb.environment().clear();
            pb.environment().putAll(env);
            mProcess = pb.start();
        } catch (Exception e) {
            log("start failed: " + e);
            setState(State.EXITED, "Could not start Codex: " + e.getMessage());
            return;
        }
        mStdin = mProcess.getOutputStream();
        final Process proc = mProcess;
        Thread out = new Thread(() -> readStdout(proc), "codex-stdout");
        out.start();
        Thread err = new Thread(() -> readStderr(proc), "codex-stderr");
        err.setDaemon(true);
        err.start();

        JSONObject params = new JSONObject();
        try {
            params.put("clientInfo", new JSONObject()
                .put("name", "tenrex").put("title", "Tenrex").put("version", version));
            params.put("capabilities", new JSONObject()
                .put("experimentalApi", true).put("requestAttestation", false));
        } catch (JSONException ignored) {}
        request("initialize", params, (result, error) -> {
            if (proc != mProcess) return; // it died first; its exit is reported on its own
            if (error != null) {
                // It is still running, but no use: end it, or a restart would leave two.
                mProcess = null;
                mStdin = null;
                proc.destroy();
                setState(State.EXITED, "Codex refused to start: " + error.optString("message"));
                return;
            }
            mInitializeResult = result;
            notifyServer("initialized", null);
            setState(State.READY, "");
        });
    }

    /** The process that was told to stop, or null if there was none. */
    public Process stop() {
        if (mProcess != null) mProcess.destroy();
        return mProcess;
    }

    private void readStdout(Process proc) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) != '{') {
                    if (!line.isEmpty()) log("stdout: " + line);
                    continue;
                }
                final JSONObject msg;
                try {
                    msg = new JSONObject(line);
                } catch (JSONException e) {
                    log("bad json: " + line.substring(0, Math.min(200, line.length())));
                    continue;
                }
                mMain.post(() -> dispatch(msg));
            }
        } catch (Exception e) {
            log("stdout closed: " + e);
        }
        int code = -1;
        try { code = proc.waitFor(); } catch (InterruptedException ignored) {}
        final int exit = code;
        log("codex exited " + exit);
        mMain.post(() -> {
            if (proc != mProcess) return;
            // Everything about the old process goes before anyone hears of it: a callback or a
            // listener may start a new one, whose requests and pipe must survive this.
            List<Callback> waiting = new ArrayList<>(mPending.values());
            mPending.clear();
            mProcess = null;
            mStdin = null; // later requests fail at once instead of writing into a dead pipe
            mState = State.EXITED;
            mWorking.clear();
            mAsking.clear();
            for (Callback cb : waiting) cb.onResult(null, errorObject("Codex stopped"));
            if (mProcess == null) setState(State.EXITED, "Codex stopped (exit " + exit + ")");
        });
    }

    private void readStderr(Process proc) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) log(line);
        } catch (Exception ignored) {}
    }

    private void dispatch(JSONObject msg) {
        boolean hasId = msg.has("id") && !msg.isNull("id");
        String method = msg.optString("method", null);
        if (hasId && method == null) {
            Callback cb = mPending.remove(msg.optInt("id", -1));
            if (cb != null) cb.onResult(msg.optJSONObject("result"), msg.optJSONObject("error"));
            return;
        }
        if (method == null) return;
        JSONObject params = msg.optJSONObject("params");
        if (params == null) params = new JSONObject();
        if (hasId) {
            Object id = msg.opt("id");
            if (ServerRequests.asksUser(method)) {
                mAsking.put(String.valueOf(id), params.optString("threadId"));
                Status.changed();
            }
            for (Listener l : new ArrayList<>(mListeners)) l.onServerRequest(id, method, params);
            // With the screen closed a question for the user waits: the server sends it again
            // when the chat is opened.
            if (mListeners.isEmpty() && !ServerRequests.asksUser(method)) respondError(id, "No client is open");
        } else {
            track(method, params);
            for (Listener l : new ArrayList<>(mListeners)) l.onNotification(method, params);
        }
    }

    public void request(String method, JSONObject params, Callback cb) {
        final int id = mNextId++;
        JSONObject msg = new JSONObject();
        try {
            msg.put("id", id).put("method", method);
            if (params != null) msg.put("params", params);
        } catch (JSONException ignored) {}
        if (cb != null) mPending.put(id, cb);
        send(msg, () -> {
            Callback c = mPending.remove(id);
            if (c != null) c.onResult(null, errorObject("Codex is not running"));
        });
    }

    public void notifyServer(String method, JSONObject params) {
        JSONObject msg = new JSONObject();
        try {
            msg.put("method", method);
            if (params != null) msg.put("params", params);
        } catch (JSONException ignored) {}
        send(msg, null);
    }

    public void respond(Object id, JSONObject result) {
        answered(id);
        JSONObject msg = new JSONObject();
        try { msg.put("id", id).put("result", result == null ? new JSONObject() : result); } catch (JSONException ignored) {}
        send(msg, null);
    }

    public void respondError(Object id, String message) {
        answered(id);
        JSONObject msg = new JSONObject();
        try { msg.put("id", id).put("error", new JSONObject().put("code", -32000).put("message", message)); } catch (JSONException ignored) {}
        send(msg, null);
    }

    private void send(JSONObject msg, Runnable onFail) {
        final OutputStream os = mStdin;
        if (os == null) {
            if (onFail != null) mMain.post(onFail);
            return;
        }
        final byte[] bytes = (msg.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        mWriter.execute(() -> {
            try {
                os.write(bytes);
                os.flush();
            } catch (Exception e) {
                log("write failed: " + e);
                if (onFail != null) mMain.post(onFail);
            }
        });
    }

    private void setState(State s, String detail) {
        mState = s;
        mStateDetail = detail;
        Status.changed();
        for (Listener l : new ArrayList<>(mListeners)) l.onStateChanged(s, detail);
    }

    static JSONObject errorObject(String message) {
        JSONObject e = new JSONObject();
        try { e.put("message", message); } catch (JSONException ignored) {}
        return e;
    }
}
