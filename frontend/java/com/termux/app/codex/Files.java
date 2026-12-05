package com.termux.app.codex;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.LruCache;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Files in the chat: attachments going out, images and documents coming back, and the ways to
 *  open, share and draw them. */
final class Files {

    /** The block a message with attachments ends with; history turns it back into chips. */
    static final String ATTACHED = "[Attached files]";
    private static final int MAX_MENTIONED = 6;

    private Files() {}

    // ---------------------------------------------------------------- user messages

    /** The text of a userMessage's content, with its attachments moved into files. */
    static String userText(JSONArray content, List<String> files) {
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new LinkedHashSet<>();
        if (content == null) return "";
        for (int i = 0; i < content.length(); i++) {
            JSONObject o = content.optJSONObject(i);
            if (o == null) continue;
            String t = o.optString("type");
            String part;
            if ("text".equals(t)) {
                part = stripAttached(o.optString("text"), seen);
            } else if ("localImage".equals(t)) {
                String p = o.optString("path");
                if (!p.isEmpty()) seen.add(p);
                continue;
            } else if ("mention".equals(t) || "skill".equals(t)) {
                part = "@" + o.optString("name");
            } else if ("image".equals(t)) {
                part = "[image]";
            } else {
                part = "[" + t + "]";
            }
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(part);
        }
        files.addAll(seen);
        return sb.toString().trim();
    }

    /** Removes the "[Attached files]" block from a text part and collects its paths. */
    private static String stripAttached(String text, Set<String> out) {
        int at = text.lastIndexOf(ATTACHED);
        if (at < 0) return text;
        String[] lines = text.substring(at + ATTACHED.length()).split("\n");
        for (String line : lines) {
            line = line.trim();
            if (!line.startsWith("- ")) continue;
            String p = line.substring(2);
            int meta = p.lastIndexOf(" (");
            if (meta > 0 && p.endsWith(")")) p = p.substring(0, meta);
            if (p.startsWith("/")) out.add(p);
        }
        return text.substring(0, at).trim();
    }

    /** The block listing attachments by path, for the model to read with its own tools. */
    static String attachedBlock(List<File> files) {
        StringBuilder sb = new StringBuilder(ATTACHED);
        for (File f : files) {
            sb.append("\n- ").append(f.getAbsolutePath()).append(" (").append(mime(f.getName()))
                .append(", ").append(size(f.length())).append(')');
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- assistant messages

    // ![alt](path) or [label](path); `path`; a bare absolute or ~/ path.
    private static final Pattern LINK = Pattern.compile("!?\\[[^\\]]*\\]\\(<?((?:file://)?[~/][^)>\\s]*)>?\\)");
    private static final Pattern TICK = Pattern.compile("`((?:file://)?[~/][^`\\s]+)`");
    private static final Pattern BARE = Pattern.compile("(?<![\\w/.~])((?:file://)?(?:~|/data|/sdcard|/storage)/[^\\s`)\\]\"'<>,;]+)");

    /** Images and documents an assistant message names that exist on the phone. Source files are
     *  left as text: a reply that touches ten files should not grow ten chips. */
    static List<String> mentioned(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.indexOf('/') < 0) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (Pattern p : new Pattern[]{LINK, TICK, BARE}) {
            Matcher m = p.matcher(text);
            while (m.find() && seen.size() < MAX_MENTIONED * 2) seen.add(m.group(1));
        }
        for (String raw : seen) {
            String path = resolve(raw);
            if (path == null || out.contains(path)) continue;
            if (!isImage(path) && !isDocument(path)) continue;
            File f = new File(path);
            if (!f.isFile()) continue;
            out.add(path);
            if (out.size() >= MAX_MENTIONED) break;
        }
        return out;
    }

    /** An absolute path from a link target: no file:// scheme, no ~, no :line suffix. */
    static String resolve(String raw) {
        if (raw == null) return null;
        String p = raw.trim();
        if (p.startsWith("file://")) p = p.substring(7);
        p = Uri.decode(p);
        if (p.startsWith("~/")) p = CodexOverlay.home() + p.substring(1);
        while (p.endsWith(".") || p.endsWith(":")) p = p.substring(0, p.length() - 1);
        p = p.replaceFirst(":\\d+(:\\d+)?$", "").replaceFirst("#L\\d+.*$", "");
        return p.startsWith("/") ? p : null;
    }

    // ---------------------------------------------------------------- kinds

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        int slash = name.lastIndexOf('/');
        return dot <= slash ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    static boolean isImage(String name) {
        switch (ext(name)) {
            case "png": case "jpg": case "jpeg": case "gif": case "webp": case "bmp": case "heic": case "heif":
                return true;
            default:
                return false;
        }
    }

    static boolean isVideo(String name) {
        switch (ext(name)) {
            case "mp4": case "mov": case "webm": case "mkv": case "3gp": case "m4v":
                return true;
            default:
                return false;
        }
    }

    /** Files a person opens in another app, as opposed to code they read in the chat. */
    private static boolean isDocument(String name) {
        if (isVideo(name)) return true;
        switch (ext(name)) {
            case "pdf": case "doc": case "docx": case "xls": case "xlsx": case "ppt": case "pptx":
            case "odt": case "ods": case "odp": case "rtf": case "epub": case "csv":
            case "mp3": case "wav": case "m4a": case "ogg": case "flac": case "opus":
            case "zip": case "tar": case "gz": case "tgz": case "7z": case "apk": case "svg":
                return true;
            default:
                return false;
        }
    }

    static String mime(String name) {
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(name));
        return m == null ? "application/octet-stream" : m;
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
    }

    static String name(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    // ---------------------------------------------------------------- open and share

    static Uri uri(Context ctx, File f) {
        return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
    }

    static void open(Context ctx, String path) {
        File f = new File(path);
        if (!f.isFile()) { toast(ctx, "That file is gone"); return; }
        try {
            Uri u = uri(ctx, f);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime(f.getName()))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(Intent.createChooser(i, null));
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            toast(ctx, "No app opens " + f.getName());
        }
    }

    static void share(Context ctx, String path) {
        File f = new File(path);
        if (!f.isFile()) { toast(ctx, "That file is gone"); return; }
        try {
            Uri u = uri(ctx, f);
            Intent i = new Intent(Intent.ACTION_SEND).setType(mime(f.getName()))
                .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri(f.getName(), u));
            ctx.startActivity(Intent.createChooser(i, null));
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            toast(ctx, "Could not share " + f.getName());
        }
    }

    private static void toast(Context ctx, String s) { Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show(); }

    // ---------------------------------------------------------------- attachments in

    static File attachmentsDir() {
        File d = new File(CodexOverlay.home(), "attachments");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** A fresh file in attachments for the camera to write into. */
    static File newCameraFile() {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
        return new File(attachmentsDir(), stamp + "-photo.jpg");
    }

    /** Copies a picked document into ~/attachments, where Codex can read it. Not on the main thread. */
    static File copyIn(Context ctx, Uri u) throws IOException {
        String name = displayName(ctx, u);
        if (name == null || name.isEmpty()) name = "file";
        name = name.replaceAll("[/\\\\:*?\"<>|\\p{Cntrl}]", "_");
        if (ext(name).isEmpty()) {
            String e = MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.getContentResolver().getType(u));
            if (e != null) name = name + "." + e;
        }
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
        File dest = new File(attachmentsDir(), stamp + "-" + name);
        for (int n = 2; dest.exists(); n++) dest = new File(attachmentsDir(), stamp + "-" + n + "-" + name);
        try (InputStream in = ctx.getContentResolver().openInputStream(u);
             OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new IOException("Could not read " + name);
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            throw e;
        }
        return dest;
    }

    private static String displayName(Context ctx, Uri u) {
        if ("file".equals(u.getScheme())) return u.getLastPathSegment();
        try (Cursor c = ctx.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (Exception ignored) {}
        return u.getLastPathSegment();
    }

    // ---------------------------------------------------------------- pictures

    private static final LruCache<String, Bitmap> sCache = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
    };

    static Bitmap cached(String key) { return key == null ? null : sCache.get(key); }

    /** A picture from a file or base64, scaled to about maxPx on its long side. Not on the main thread. */
    static Bitmap decode(String path, String base64, int maxPx) {
        String key = cacheKey(path, base64, maxPx);
        Bitmap hit = sCache.get(key);
        if (hit != null) return hit;
        Bitmap b = null;
        try {
            if (path != null && isVideo(path)) {
                @SuppressWarnings("deprecation")
                Bitmap t = android.media.ThumbnailUtils.createVideoThumbnail(path, android.provider.MediaStore.Images.Thumbnails.MINI_KIND);
                b = t;
            } else if (path != null && new File(path).isFile()) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(path, o);
                o.inSampleSize = sample(o.outWidth, o.outHeight, maxPx);
                o.inJustDecodeBounds = false;
                b = BitmapFactory.decodeFile(path, o);
            } else if (base64 != null && !base64.isEmpty()) {
                String data = base64;
                int comma = data.startsWith("data:") ? data.indexOf(',') : -1;
                if (comma > 0) data = data.substring(comma + 1);
                byte[] bytes = Base64.decode(data, Base64.DEFAULT);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                o.inSampleSize = sample(o.outWidth, o.outHeight, maxPx);
                o.inJustDecodeBounds = false;
                b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
            }
        } catch (Throwable ignored) {
            b = null; // a corrupt or huge picture just shows as a file chip
        }
        if (b != null) sCache.put(key, b);
        return b;
    }

    static String cacheKey(String path, String base64, int maxPx) {
        return (path != null ? path + "|" + new File(path).lastModified() : "b64:" + (base64 == null ? 0 : base64.hashCode())) + "@" + maxPx;
    }

    private static int sample(int w, int h, int maxPx) {
        int s = 1;
        while (w / (s * 2) >= maxPx || h / (s * 2) >= maxPx) s *= 2;
        return s;
    }

    /** Writes base64 image bytes to a file in cache so they can be shared or opened. */
    static File spill(Context ctx, String base64, String name) throws IOException {
        String data = base64;
        int comma = data.startsWith("data:") ? data.indexOf(',') : -1;
        if (comma > 0) data = data.substring(comma + 1);
        File dir = new File(ctx.getCacheDir(), "images");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File f = new File(dir, name);
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(Base64.decode(data, Base64.DEFAULT));
        }
        return f;
    }
}
