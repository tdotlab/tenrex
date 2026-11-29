package com.termux.app.codex;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Small helpers over org.json. */
final class Json {

    static String message(JSONObject e) {
        return e == null ? "unknown error" : e.optString("message", "unknown error");
    }

    /** optString that treats JSON null as missing. */
    static String str(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        return o.optString(key);
    }

    static String join(JSONArray a, String sep) {
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    static JSONObject obj(String k, Object v) {
        JSONObject o = new JSONObject();
        put(o, k, v);
        return o;
    }

    static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) {}
    }
}
