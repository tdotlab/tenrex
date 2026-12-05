package com.termux.app.codex;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A picture full screen, with Share and Open in another app. */
final class ImageViewer {

    static final ExecutorService DECODER = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ImageViewer() {}

    /** path is a file, or null with base64 data instead. */
    static void show(final Context ctx, final String path, final String data) {
        final Dialog d = new Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(ctx);
        root.setBackgroundColor(0xFF000000);
        final ImageView image = new ImageView(ctx);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final TextView wait = Ui.text(ctx, 14, Ui.MUTED);
        wait.setText("Loading…");
        root.addView(wait, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout bar = Ui.row(ctx);
        int p = Ui.dp(ctx, 14);
        bar.setPadding(p, p, p, p);
        bar.setBackgroundColor(0xB3000000);
        TextView name = Ui.text(ctx, 13, Ui.MUTED);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setText(path == null ? "Generated image" : Ui.shortPath(path));
        bar.addView(name, Ui.weight());
        TextView share = Ui.button(ctx, "Share", false);
        TextView open = Ui.button(ctx, "Open", true);
        bar.addView(share);
        bar.addView(open);
        Ui.margins(share, Ui.dp(ctx, 10), 0, 0, 0);
        Ui.margins(open, Ui.dp(ctx, 8), 0, 0, 0);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        share.setOnClickListener(v -> { String f = file(ctx, path, data); if (f != null) Files.share(ctx, f); });
        open.setOnClickListener(v -> { String f = file(ctx, path, data); if (f != null) Files.open(ctx, f); });
        image.setOnClickListener(v -> d.dismiss());
        root.setOnClickListener(v -> d.dismiss());

        d.setContentView(root);
        d.show();

        final int max = Math.min(2048, Math.max(ctx.getResources().getDisplayMetrics().widthPixels,
            ctx.getResources().getDisplayMetrics().heightPixels));
        DECODER.execute(() -> {
            final Bitmap b = Files.decode(path, data, max);
            MAIN.post(() -> {
                if (b != null) { image.setImageBitmap(b); wait.setText(""); }
                else wait.setText("Could not open this picture");
            });
        });
    }

    /** Decodes off the main thread into v; a recycled view that moved on ignores the late result. */
    static void load(final ImageView v, final String path, final String data, final int maxPx, final Runnable done) {
        final String key = Files.cacheKey(path, data, maxPx);
        if (key.equals(v.getTag()) && v.getDrawable() != null) { if (done != null) done.run(); return; }
        v.setTag(key);
        Bitmap hit = Files.cached(key);
        if (hit != null) { v.setImageBitmap(hit); if (done != null) done.run(); return; }
        v.setImageDrawable(null);
        DECODER.execute(() -> {
            final Bitmap b = Files.decode(path, data, maxPx);
            MAIN.post(() -> {
                if (!key.equals(v.getTag())) return;
                if (b != null) { v.setImageBitmap(b); if (done != null) done.run(); }
            });
        });
    }

    /** A real file for the picture: the path, or the base64 written out to cache. */
    private static String file(Context ctx, String path, String data) {
        if (path != null) return path;
        if (data == null) return null;
        try {
            boolean gif = data.startsWith("R0lGOD");
            File f = Files.spill(ctx, data, "image-" + Integer.toHexString(data.hashCode()) + (gif ? ".gif" : ".png"));
            return f.getAbsolutePath();
        } catch (Exception e) {
            Toast.makeText(ctx, "Could not save the picture", Toast.LENGTH_SHORT).show();
            return null;
        }
    }
}
