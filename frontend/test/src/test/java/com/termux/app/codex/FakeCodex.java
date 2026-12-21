package com.termux.app.codex;

import android.os.Looper;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.robolectric.Shadows.shadowOf;

/**
 * An app-server played by the test. The front end starts "codex app-server" as it always does;
 * that program is a small relay to this object, so its real process handling runs too. The
 * requests every start makes are answered here, the rest wait for the test.
 */
final class FakeCodex implements AutoCloseable {

    /** One run of the program. */
    final class Run {
        final Socket socket;
        final List<JSONObject> requests = new ArrayList<>(); // not yet taken by the test
        final List<JSONObject> answers = new ArrayList<>();  // to requests the test made
        volatile boolean over;

        Run(Socket s) { socket = s; }

        void write(JSONObject m) {
            try {
                socket.getOutputStream().write((m + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        void die() {
            try { socket.close(); } catch (Exception ignored) {}
        }

        private void read() {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) got(new JSONObject(line));
            } catch (Exception ignored) {}
            over = true;
        }

        private void got(JSONObject m) throws Exception {
            String method = m.optString("method", "");
            synchronized (FakeCodex.this) {
                all.add(m);
                if (method.isEmpty()) { answers.add(m); return; }
                if (!m.has("id")) return;
                if (!routine.containsKey(method)) { requests.add(m); return; }
            }
            reply(this, m, routine.get(method));
        }
    }

    final File root;
    final List<Run> runs = new ArrayList<>();
    final List<JSONObject> all = new ArrayList<>();
    final Map<String, String> routine = new HashMap<>();
    private final ServerSocket mServer;

    FakeCodex(File root) throws Exception {
        this.root = root;
        mServer = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        TermuxConstants.TERMUX_PREFIX_DIR_PATH = new File(root, "usr").getPath();
        TermuxConstants.TERMUX_HOME_DIR_PATH = new File(root, "home").getPath();
        new File(root, "home").mkdirs();
        new File(root, "usr/bin").mkdirs();
        new File(root, "usr/etc").mkdirs();
        new File(root, "usr/var/lib/cdxlab").mkdirs();
        File codex = new File(CodexOverlay.codexPath());
        Files.write(codex.toPath(), ("#!/usr/bin/env python3\n"
            + "import os, socket, sys, threading\n"
            + "s = socket.create_connection(('127.0.0.1', " + mServer.getLocalPort() + "))\n"
            + "def up():\n"
            + "    while True:\n"
            + "        b = os.read(0, 65536)\n"
            + "        if not b: os._exit(0)\n"
            + "        s.sendall(b)\n"
            + "threading.Thread(target=up, daemon=True).start()\n"
            + "while True:\n"
            + "    b = s.recv(65536)\n"
            + "    if not b: os._exit(3)\n"
            + "    os.write(1, b)\n").getBytes(StandardCharsets.UTF_8));
        codex.setExecutable(true);
        routine.put("initialize", "{}");
        routine.put("account/read", "{\"account\":{\"type\":\"chatgpt\"},\"requiresOpenaiAuth\":true}");
        routine.put("account/rateLimits/read", "{}");
        routine.put("model/list", "{\"data\":[]}");
        routine.put("thread/unsubscribe", "{}");
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Run run = new Run(mServer.accept());
                    synchronized (this) { runs.add(run); }
                    new Thread(run::read, "fake-codex-run").start();
                } catch (Exception e) {
                    return;
                }
            }
        }, "fake-codex");
        t.setDaemon(true);
        t.start();
    }

    synchronized Run run() { return runs.isEmpty() ? null : runs.get(runs.size() - 1); }

    static void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    /** Runs the main thread until it holds. */
    static void until(String what, BooleanSupplier ok) {
        long end = System.currentTimeMillis() + 15_000;
        while (true) {
            idle();
            if (ok.getAsBoolean()) return;
            if (System.currentTimeMillis() > end) throw new AssertionError("never happened: " + what);
            try { Thread.sleep(5); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
    }

    /** Runs the main thread for a moment: for checking that something does not happen. */
    static void settle() {
        long end = System.currentTimeMillis() + 300;
        while (System.currentTimeMillis() < end) {
            idle();
            try { Thread.sleep(5); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
    }

    private synchronized JSONObject take(String method) {
        Run run = run();
        if (run == null) return null;
        for (int i = 0; i < run.requests.size(); i++) {
            if (method.equals(run.requests.get(i).optString("method"))) return run.requests.remove(i);
        }
        return null;
    }

    /** The next request with this method. */
    JSONObject expect(String method) {
        JSONObject[] got = new JSONObject[1];
        until("a request for " + method, () -> (got[0] = take(method)) != null);
        return got[0];
    }

    synchronized int count(String method) {
        int n = 0;
        for (JSONObject m : all) if (method.equals(m.optString("method"))) n++;
        return n;
    }

    static JSONObject params(JSONObject request) { return request.optJSONObject("params"); }

    private static void reply(Run run, JSONObject request, String result) throws Exception {
        run.write(new JSONObject().put("id", request.get("id")).put("result", new JSONObject(result)));
    }

    void reply(JSONObject request, String result) throws Exception { reply(run(), request, result); idle(); }

    void error(JSONObject request, String message) throws Exception {
        run().write(new JSONObject().put("id", request.get("id")).put("error", new JSONObject().put("message", message)));
    }

    void tell(String method, String params) throws Exception {
        run().write(new JSONObject().put("method", method).put("params", new JSONObject(params)));
    }

    void ask(int id, String method, String params) throws Exception {
        run().write(new JSONObject().put("id", id).put("method", method).put("params", new JSONObject(params)));
    }

    /** The front end's answer to ask(id), or null. */
    synchronized JSONObject answer(int id) {
        for (JSONObject m : run().answers) if (m.optInt("id", -1) == id) return m;
        return null;
    }

    /** What thread/start and thread/resume answer. */
    static String threadWith(String id, String approval, String sandbox, String... turns) {
        return "{\"thread\":{\"id\":\"" + id + "\",\"turns\":[" + String.join(",", turns) + "]},\"model\":\"gpt-6-luna\","
            + "\"cwd\":\"" + CodexOverlay.home() + "\",\"approvalPolicy\":\"" + approval + "\",\"sandbox\":" + sandbox + "}";
    }

    static final String FULL = "{\"type\":\"dangerFullAccess\"}";
    static final String READ_ONLY = "{\"type\":\"readOnly\",\"networkAccess\":false}";

    static String thread(String id, String... turns) { return threadWith(id, "on-request", READ_ONLY, turns); }

    static String turn(String id) { return "{\"turn\":{\"id\":\"" + id + "\",\"status\":\"inProgress\"}}"; }

    @Override public void close() throws Exception {
        mServer.close();
        synchronized (this) { for (Run r : runs) r.die(); }
    }
}
