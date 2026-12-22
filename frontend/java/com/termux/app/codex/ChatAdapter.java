package com.termux.app.codex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.LinkResolverDef;
import io.noties.markwon.Markwon;
import io.noties.markwon.MarkwonConfiguration;
import io.noties.markwon.core.MarkwonTheme;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.linkify.LinkifyPlugin;

final class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    interface Actions {
        void onDecision(ChatItem item, Object decision, String label);
        void onAnswer(ChatItem item, JSONObject answers);
        void onCopy(String text);
    }

    /** Opens or closes a group of tool calls. */
    interface Toggle { void toggle(ChatItem group); }

    private final Context mCtx;
    private final List<ChatItem> mItems;
    private final Actions mActions;
    private final Toggle mToggle;
    private final Markwon mMarkwon;
    /** Parsed markdown per row, reused until the text changes. */
    private final Map<Long, Object[]> mRendered = new HashMap<>();

    ChatAdapter(Context ctx, List<ChatItem> items, Actions actions, Toggle toggle) {
        mCtx = ctx;
        mItems = items;
        mActions = actions;
        mToggle = toggle;
        setHasStableIds(true);
        final int dp = Ui.dp(ctx, 1);
        mMarkwon = Markwon.builder(ctx)
            .usePlugin(new AbstractMarkwonPlugin() {
                @Override
                public void configureTheme(@NonNull MarkwonTheme.Builder b) {
                    b.codeTextColor(0xFFE6E6E6).codeBackgroundColor(0xFF262626)
                        .codeBlockTextColor(0xFFDADADA).codeBlockBackgroundColor(Ui.CODE_BG)
                        .codeTypeface(Ui.MONO).codeBlockTypeface(Ui.MONO)
                        .codeBlockMargin(12 * dp).linkColor(0xFF8AB4F8)
                        .blockMargin(18 * dp).bulletWidth(5 * dp)
                        .headingBreakHeight(0).thematicBreakColor(Ui.BORDER)
                        .blockQuoteColor(Ui.BORDER).listItemColor(Ui.MUTED);
                }
                @Override
                public void configureConfiguration(@NonNull MarkwonConfiguration.Builder b) {
                    // A link to a file on the phone opens it, instead of failing as a web address.
                    b.linkResolver((view, link) -> {
                        String p = Files.resolve(link);
                        if (p != null && new File(p).isFile()) {
                            if (Files.isImage(p)) ImageViewer.show(view.getContext(), p, null);
                            else Files.open(view.getContext(), p);
                            return;
                        }
                        new LinkResolverDef().resolve(view, link);
                    });
                }
            })
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .build();
    }

    @Override public int getItemCount() { return mItems.size(); }
    @Override public long getItemId(int position) { return mItems.get(position).key; }
    @Override public int getItemViewType(int position) { return mItems.get(position).kind; }

    void forget(ChatItem item) { mRendered.remove(item.key); }

    /** A tap can land just as its row goes; then there is nothing left to redraw. */
    private void rowChanged(RecyclerView.ViewHolder h) {
        int at = h.getAdapterPosition();
        if (at != RecyclerView.NO_POSITION) notifyItemChanged(at);
    }
    void clearCache() { mRendered.clear(); }

    private Spanned markdown(ChatItem item) {
        String s = item.text.toString();
        Object[] cached = mRendered.get(item.key);
        if (cached != null && s.equals(cached[0])) return (Spanned) cached[1];
        Spanned sp = mMarkwon.toMarkdown(s);
        mRendered.put(item.key, new Object[]{s, sp});
        return sp;
    }

    // ---------------------------------------------------------------- holders

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int kind) {
        switch (kind) {
            case ChatItem.USER: return new UserHolder();
            case ChatItem.ASSISTANT: return new AssistantHolder();
            case ChatItem.REASONING: return new ReasoningHolder();
            case ChatItem.COMMAND: return new CommandHolder();
            case ChatItem.FILES: return new FilesHolder();
            case ChatItem.PLAN: return new PlanHolder();
            case ChatItem.APPROVAL: return new ApprovalHolder();
            case ChatItem.QUESTION: return new QuestionHolder();
            case ChatItem.GROUP: return new GroupHolder();
            case ChatItem.IMAGE: return new ImageHolder();
            default: return new LineHolder();
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
        ChatItem item = mItems.get(position);
        ((Binder) h).bind(item);
        indent(h.itemView, item.group != null);
    }

    /** Rows inside an open group sit in from the edge, on a thin rail. */
    private void indent(View v, boolean child) {
        int left = Ui.dp(mCtx, child ? 36 : 16);
        if (v.getPaddingLeft() != left) v.setPadding(left, v.getPaddingTop(), v.getPaddingRight(), v.getPaddingBottom());
        if (child && !(v.getBackground() instanceof Rail)) v.setBackground(new Rail());
        else if (!child && v.getBackground() instanceof Rail) v.setBackground(null);
    }

    private final class Rail extends Drawable {
        private final Paint mPaint = new Paint();
        Rail() { mPaint.setColor(Ui.BORDER); }
        @Override public void draw(@NonNull Canvas c) {
            Rect b = getBounds();
            int x = b.left + Ui.dp(mCtx, 24);
            c.drawRect(x, b.top, x + Math.max(1, Ui.dp(mCtx, 1.5f)), b.bottom, mPaint);
        }
        @Override public void setAlpha(int alpha) { mPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter f) { mPaint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private interface Binder { void bind(ChatItem item); }

    private static RecyclerView.LayoutParams fullWidth() {
        return new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private FrameLayout padded(int topDp, int bottomDp) {
        FrameLayout f = new FrameLayout(mCtx);
        f.setLayoutParams(fullWidth());
        f.setPadding(Ui.dp(mCtx, 16), Ui.dp(mCtx, topDp), Ui.dp(mCtx, 16), Ui.dp(mCtx, bottomDp));
        return f;
    }

    private LinearLayout card(int stroke) {
        LinearLayout c = Ui.column(mCtx);
        c.setBackground(Ui.ripple(mCtx, Ui.SURFACE, 12, stroke));
        int p = Ui.dp(mCtx, 12);
        c.setPadding(p, Ui.dp(mCtx, 10), p, Ui.dp(mCtx, 10));
        return c;
    }

    private void copyOnLongPress(View v, final ChatItem[] ref, final boolean output) {
        v.setOnLongClickListener(x -> {
            ChatItem it = ref[0];
            if (it == null) return false;
            String s = output ? (it.title == null ? "" : it.title + "\n") + it.output : it.text.toString();
            mActions.onCopy(s);
            return true;
        });
    }

    private final class UserHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView bubble;
        final FlowLayout files;
        final ChatItem[] ref = new ChatItem[1];
        UserHolder() {
            super(padded(14, 6));
            FrameLayout f = (FrameLayout) itemView;
            LinearLayout col = Ui.column(mCtx);
            col.setGravity(Gravity.END);
            files = new FlowLayout(mCtx, Ui.dp(mCtx, 6));
            col.addView(files, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bubble = Ui.text(mCtx, 16, Ui.TEXT);
            bubble.setBackground(Ui.round(mCtx, Ui.SURFACE2, 18, 0));
            bubble.setPadding(Ui.dp(mCtx, 14), Ui.dp(mCtx, 10), Ui.dp(mCtx, 14), Ui.dp(mCtx, 10));
            bubble.setMaxWidth((int) (mCtx.getResources().getDisplayMetrics().widthPixels * 0.82f));
            col.addView(bubble, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            f.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END));
            copyOnLongPress(bubble, ref, false);
        }
        @Override public void bind(ChatItem item) {
            ref[0] = item;
            boolean hasText = item.text.length() > 0;
            fillFiles(files, item.files, 88);
            bubble.setVisibility(hasText ? View.VISIBLE : View.GONE);
            Ui.margins(bubble, 0, files.getVisibility() == View.VISIBLE && hasText ? Ui.dp(mCtx, 6) : 0, 0, 0);
            bubble.setText(item.text);
            float alpha = item.id == null && "pending".equals(item.status) ? 0.6f : 1f;
            bubble.setAlpha(alpha);
            files.setAlpha(alpha);
        }
    }

    private final class AssistantHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView body;
        final FlowLayout files;
        final ChatItem[] ref = new ChatItem[1];
        AssistantHolder() {
            super(padded(6, 6));
            LinearLayout col = Ui.column(mCtx);
            body = Ui.text(mCtx, 16, Ui.TEXT);
            body.setLineSpacing(0, 1.28f);
            body.setMovementMethod(LinkMovementMethod.getInstance());
            col.addView(body, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            files = new FlowLayout(mCtx, Ui.dp(mCtx, 8));
            col.addView(files, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.margins(files, 0, Ui.dp(mCtx, 10), 0, 0);
            ((FrameLayout) itemView).addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            copyOnLongPress(body, ref, false);
        }
        @Override public void bind(ChatItem item) {
            ref[0] = item;
            mMarkwon.setParsedMarkdown(body, markdown(item));
            fillFiles(files, item.files, 160);
        }
    }

    // ---------------------------------------------------------------- files and pictures

    /** Thumbnails for pictures and videos, chips for other files. Rebuilt only when the list changes. */
    private void fillFiles(FlowLayout row, List<String> files, int thumbDp) {
        if (row.getTag() == files && files != null) return;
        row.setTag(files);
        row.removeAllViews();
        if (files == null || files.isEmpty()) { row.setVisibility(View.GONE); return; }
        row.setVisibility(View.VISIBLE);
        final int size = Ui.dp(mCtx, thumbDp);
        for (final String p : files) {
            View v;
            final boolean video = Files.isVideo(p);
            if (Files.isImage(p) || video) {
                FrameLayout f = new FrameLayout(mCtx);
                ImageView iv = new ImageView(mCtx);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackground(Ui.round(mCtx, Ui.SURFACE2, 12, Ui.BORDER));
                iv.setClipToOutline(true);
                f.addView(iv, new FrameLayout.LayoutParams(size, size));
                if (video) {
                    TextView play = Ui.text(mCtx, 22, 0xFFFFFFFF);
                    play.setText("▶");
                    play.setShadowLayer(6, 0, 0, 0xFF000000);
                    f.addView(play, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
                }
                f.setContentDescription(Files.name(p));
                loadInto(iv, p, null, size, null);
                f.setLayoutParams(new ViewGroup.LayoutParams(size, size));
                v = f;
                v.setOnClickListener(x -> { if (video) Files.open(mCtx, p); else ImageViewer.show(mCtx, p, null); });
            } else {
                v = fileChip(p);
                v.setOnClickListener(x -> Files.open(mCtx, p));
            }
            v.setOnLongClickListener(x -> { Files.share(mCtx, p); return true; });
            row.addView(v);
        }
    }

    private TextView fileChip(String path) {
        File f = new File(path);
        TextView t = Ui.text(mCtx, 13, Ui.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        t.setMaxWidth(Ui.dp(mCtx, 260));
        t.setPadding(Ui.dp(mCtx, 12), Ui.dp(mCtx, 9), Ui.dp(mCtx, 12), Ui.dp(mCtx, 9));
        t.setBackground(Ui.ripple(mCtx, Ui.SURFACE, 12, Ui.BORDER));
        SpannableStringBuilder sb = new SpannableStringBuilder(Files.name(path));
        appendColored(sb, f.isFile() ? "  " + Files.size(f.length()) : "  missing", f.isFile() ? Ui.MUTED : Ui.FAINT);
        t.setText(sb);
        t.setContentDescription("Open " + Files.name(path));
        return t;
    }

    private void loadInto(ImageView v, String path, String data, int maxPx, Runnable done) {
        ImageViewer.load(v, path, data, maxPx, done);
    }

    private final class ImageHolder extends RecyclerView.ViewHolder implements Binder {
        final ImageView image;
        final TextView placeholder, caption;
        final ChatItem[] ref = new ChatItem[1];
        ImageHolder() {
            super(padded(6, 6));
            LinearLayout col = Ui.column(mCtx);
            placeholder = Ui.text(mCtx, 14, Ui.MUTED);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setBackground(Ui.round(mCtx, Ui.SURFACE, 14, Ui.BORDER));
            placeholder.setPadding(Ui.dp(mCtx, 16), 0, Ui.dp(mCtx, 16), 0);
            col.addView(placeholder, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(mCtx, 200)));
            image = new ImageView(mCtx);
            image.setAdjustViewBounds(true);
            image.setMaxHeight(Ui.dp(mCtx, 440));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackground(Ui.round(mCtx, Ui.SURFACE, 14, 0));
            image.setClipToOutline(true);
            col.addView(image, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            caption = Ui.text(mCtx, 12, Ui.FAINT);
            caption.setMaxLines(3);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(caption);
            Ui.margins(caption, 0, Ui.dp(mCtx, 6), 0, 0);
            ((FrameLayout) itemView).addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            image.setOnClickListener(v -> { ChatItem it = ref[0]; if (it != null) ImageViewer.show(mCtx, file(it), it.imageData); });
            image.setOnLongClickListener(v -> {
                ChatItem it = ref[0];
                if (it == null || file(it) == null) return false;
                Files.share(mCtx, file(it));
                return true;
            });
            caption.setOnClickListener(v -> {
                ChatItem it = ref[0];
                if (it == null) return;
                it.expanded = !it.expanded;
                caption.setMaxLines(it.expanded ? Integer.MAX_VALUE : 3);
            });
        }
        private String file(ChatItem it) { return it.path != null && new File(it.path).isFile() ? it.path : null; }
        @Override public void bind(ChatItem item) {
            ref[0] = item;
            String prompt = item.title == null ? "" : item.title.trim();
            caption.setText(prompt);
            caption.setVisibility(prompt.isEmpty() ? View.GONE : View.VISIBLE);
            caption.setMaxLines(item.expanded ? Integer.MAX_VALUE : 3);
            final String path = file(item);
            if (item.error || (path == null && item.imageData == null)) {
                image.setVisibility(View.GONE);
                image.setTag(null);
                placeholder.setVisibility(View.VISIBLE);
                placeholder.setTextColor(item.error ? Ui.RED : Ui.MUTED);
                placeholder.setText(item.error ? (item.text.length() > 0 ? item.text : "Image generation failed")
                    : item.running() ? "Generating image…" : "The image is not on this phone");
                return;
            }
            placeholder.setText("Loading image…");
            placeholder.setTextColor(Ui.MUTED);
            int max = mCtx.getResources().getDisplayMetrics().widthPixels - Ui.dp(mCtx, 32);
            image.setMaxWidth(max);
            loadInto(image, path, path == null ? item.imageData : null, max, () -> {
                placeholder.setVisibility(View.GONE);
                image.setVisibility(View.VISIBLE);
            });
            if (image.getDrawable() == null) {
                placeholder.setVisibility(View.VISIBLE);
                image.setVisibility(View.GONE);
            }
        }
    }

    // ---------------------------------------------------------------- groups

    private static final class Tally {
        int commands, reads, edits, searches, tools, failed, visible, messages;
    }

    private static Tally tally(ChatItem g) {
        Tally t = new Tally();
        for (ChatItem c : g.children) {
            switch (c.kind) {
                case ChatItem.COMMAND: {
                    String label = c.text.toString();
                    if (label.startsWith("Read ")) t.reads += label.split(", ").length;
                    else if (label.startsWith("Search ")) t.searches++;
                    else t.commands++;
                    if ("failed".equals(c.status) || c.exitCode != null && c.exitCode != 0) t.failed++;
                    t.visible++;
                    break;
                }
                case ChatItem.FILES:
                    t.edits += c.changes == null ? 1 : Math.max(1, c.changes.length());
                    if ("failed".equals(c.status)) t.failed++;
                    t.visible++;
                    break;
                case ChatItem.TOOL:
                    if (c.title != null && c.title.startsWith("Searched the web")) t.searches++;
                    else t.tools++;
                    if (c.error) t.failed++;
                    t.visible++;
                    break;
                case ChatItem.ASSISTANT:
                    t.messages++;
                    t.visible++;
                    break;
                case ChatItem.REASONING:
                    if (c.running() || c.text.toString().trim().length() > 0) t.visible++;
                    break;
                default:
                    t.visible++;
            }
        }
        return t;
    }

    private static String plural(int n, String one, String many) { return n + " " + (n == 1 ? one : many); }

    private static String summary(Tally t) {
        List<String> parts = new ArrayList<>();
        if (t.commands > 0) parts.add("ran " + plural(t.commands, "command", "commands"));
        if (t.reads > 0) parts.add("read " + plural(t.reads, "file", "files"));
        if (t.edits > 0) parts.add("edited " + plural(t.edits, "file", "files"));
        if (t.searches > 0) parts.add(plural(t.searches, "search", "searches"));
        if (t.tools > 0) parts.add(plural(t.tools, "tool call", "tool calls"));
        String s = TextUtils.join(" · ", parts);
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** What a row in a group is doing, in a few words, for the live line. */
    private String describe(ChatItem c) {
        switch (c.kind) {
            case ChatItem.COMMAND: return c.text.length() > 0 ? commandLabel(c) : "$ " + c.title;
            case ChatItem.FILES: {
                JSONObject first = c.changes == null ? null : c.changes.optJSONObject(0);
                String what = first == null ? "files" : Ui.shortPath(first.optString("path"));
                return (c.running() ? "Editing " : "Edited ") + what;
            }
            case ChatItem.REASONING: {
                String s = c.text.toString().trim();
                return s.isEmpty() ? "Thinking" : ChatItem.lastLines(s, 1).replace("**", "");
            }
            case ChatItem.ASSISTANT: {
                String s = c.text.toString().trim();
                int nl = s.indexOf('\n');
                return nl < 0 ? s : s.substring(0, nl);
            }
            default: return c.title == null ? "" : c.title;
        }
    }

    private final class GroupHolder extends RecyclerView.ViewHolder implements Binder {
        final LinearLayout box;
        final TextView head, sub, chevron;
        final ChatItem[] ref = new ChatItem[1];
        GroupHolder() {
            super(padded(4, 4));
            box = Ui.row(mCtx);
            LinearLayout col = Ui.column(mCtx);
            head = Ui.text(mCtx, 14, Ui.TEXT);
            sub = Ui.text(mCtx, 12, Ui.MUTED);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(head);
            col.addView(sub);
            Ui.margins(sub, 0, Ui.dp(mCtx, 4), 0, 0);
            chevron = Ui.text(mCtx, 14, Ui.MUTED);
            box.addView(col, Ui.weight());
            box.addView(chevron);
            Ui.margins(chevron, Ui.dp(mCtx, 10), 0, 0, 0);
            ((FrameLayout) itemView).addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            box.setOnClickListener(v -> {
                ChatItem g = ref[0];
                if (g != null && tally(g).visible > 0) mToggle.toggle(g);
            });
        }
        @Override public void bind(ChatItem g) {
            ref[0] = g;
            Tally t = tally(g);
            boolean live = g.running();
            boolean thinkingOnly = t.commands + t.reads + t.edits + t.searches + t.tools + t.messages == 0;
            // Finished thinking with nothing to show: a quiet line, or nothing at all.
            boolean hide = !live && thinkingOnly && t.visible == 0 && g.durationMs < 0;
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp != null) {
                lp.height = hide ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
                itemView.setLayoutParams(lp);
            }
            itemView.setVisibility(hide ? View.GONE : View.VISIBLE);
            if (hide) return;
            boolean plain = !live && thinkingOnly;
            if (plain) {
                box.setBackground(Ui.ripple(mCtx, Ui.BG, 8, 0));
                box.setPadding(0, Ui.dp(mCtx, 2), 0, Ui.dp(mCtx, 2));
                head.setTextColor(Ui.MUTED);
            } else {
                box.setBackground(Ui.ripple(mCtx, Ui.SURFACE, 12, Ui.BORDER));
                box.setPadding(Ui.dp(mCtx, 12), Ui.dp(mCtx, 9), Ui.dp(mCtx, 12), Ui.dp(mCtx, 9));
                head.setTextColor(Ui.TEXT);
            }
            String took = g.durationMs >= 0 ? " for " + Ui.duration(g.durationMs) : "";
            if (live) head.setText("Working for " + Ui.duration(System.currentTimeMillis() - g.startedAt));
            else head.setText((thinkingOnly ? "Thought" : "Worked") + took);
            String line;
            if (live) {
                line = g.children.isEmpty() ? "" : describe(g.children.get(g.children.size() - 1));
            } else {
                line = summary(t);
                if (t.failed > 0) line = (line.isEmpty() ? "" : line + " · ") + t.failed + " failed";
            }
            sub.setText(line);
            sub.setTextColor(!live && t.failed > 0 ? Ui.AMBER : Ui.MUTED);
            sub.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
            chevron.setText(t.visible == 0 ? "" : g.expanded ? "▾" : "▸");
            box.setContentDescription(head.getText() + (line.isEmpty() ? "" : ", " + line) + (t.visible == 0 ? "" : g.expanded ? ", tap to hide steps" : ", tap to show steps"));
        }
    }

    private final class ReasoningHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView head, tail;
        ReasoningHolder() {
            super(padded(4, 4));
            LinearLayout col = Ui.column(mCtx);
            head = Ui.text(mCtx, 14, Ui.MUTED);
            tail = Ui.text(mCtx, 14, Ui.FAINT);
            col.addView(head);
            col.addView(tail);
            Ui.margins(tail, 0, Ui.dp(mCtx, 4), 0, 0);
            ((FrameLayout) itemView).addView(col);
        }
        @Override public void bind(final ChatItem item) {
            boolean live = item.running();
            String summary = item.text.toString().trim();
            // A finished reasoning item with no summary says nothing; it takes no space.
            boolean hide = !live && summary.isEmpty();
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp != null) {
                lp.height = hide ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
                itemView.setLayoutParams(lp);
            }
            itemView.setVisibility(hide ? View.GONE : View.VISIBLE);
            if (hide) return;
            String label = live ? "Thinking" : item.durationMs >= 0 ? "Thought for " + Ui.duration(item.durationMs) : "Thought";
            head.setText(label + (summary.isEmpty() ? "" : item.expanded ? "  ▾" : "  ▸"));
            if (summary.isEmpty()) {
                tail.setVisibility(View.GONE);
            } else if (item.expanded) {
                tail.setVisibility(View.VISIBLE);
                tail.setMaxLines(Integer.MAX_VALUE);
                tail.setEllipsize(null);
                tail.setText(summary.replace("**", ""));
            } else if (live) {
                tail.setVisibility(View.VISIBLE);
                tail.setMaxLines(2);
                tail.setEllipsize(TextUtils.TruncateAt.END);
                tail.setText(ChatItem.lastLines(summary, 1).replace("**", ""));
            } else {
                tail.setVisibility(View.GONE);
            }
            itemView.setOnClickListener(v -> { item.expanded = !item.expanded; rowChanged(this); });
        }
    }

    private String commandLabel(ChatItem item) {
        return item.text.length() > 0 ? item.text.toString() : item.title;
    }

    private final class CommandHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView head, state, out;
        final ChatItem[] ref = new ChatItem[1];
        CommandHolder() {
            super(padded(4, 4));
            LinearLayout c = card(Ui.BORDER);
            LinearLayout top = Ui.row(mCtx);
            head = Ui.mono(mCtx, 13, Ui.TEXT);
            head.setSingleLine(true);
            head.setEllipsize(TextUtils.TruncateAt.END);
            state = Ui.text(mCtx, 12, Ui.MUTED);
            top.addView(head, Ui.weight());
            top.addView(state);
            Ui.margins(state, Ui.dp(mCtx, 10), 0, 0, 0);
            out = Ui.mono(mCtx, 12, Ui.MUTED);
            out.setBackground(Ui.round(mCtx, Ui.CODE_BG, 8, 0));
            out.setPadding(Ui.dp(mCtx, 8), Ui.dp(mCtx, 6), Ui.dp(mCtx, 8), Ui.dp(mCtx, 6));
            c.addView(top);
            c.addView(out, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.margins(out, 0, Ui.dp(mCtx, 8), 0, 0);
            ((FrameLayout) itemView).addView(c);
            copyOnLongPress(c, ref, true);
            c.setOnClickListener(v -> {
                ChatItem it = ref[0];
                if (it == null) return;
                it.expanded = !it.expanded;
                rowChanged(this);
            });
        }
        @Override public void bind(ChatItem item) {
            ref[0] = item;
            head.setText((item.text.length() > 0 ? (item.running() ? "▸ " : "") : "$ ") + commandLabel(item));
            if (item.running()) {
                state.setText(Ui.duration(System.currentTimeMillis() - item.startedAt));
                state.setTextColor(Ui.MUTED);
            } else if ("declined".equals(item.status)) {
                state.setText("declined");
                state.setTextColor(Ui.AMBER);
            } else if (item.exitCode != null && item.exitCode != 0 || "failed".equals(item.status)) {
                state.setText("exit " + (item.exitCode == null ? "?" : item.exitCode));
                state.setTextColor(Ui.RED);
            } else {
                state.setText("✓ " + Ui.duration(item.durationMs));
                state.setTextColor(Ui.GREEN);
            }
            String o = item.output.toString();
            if (o.trim().isEmpty()) {
                out.setVisibility(item.expanded && item.title != null && !item.title.equals(commandLabel(item)) ? View.VISIBLE : View.GONE);
                out.setText(item.title);
                return;
            }
            if (item.expanded) {
                out.setVisibility(View.VISIBLE);
                out.setMaxLines(Integer.MAX_VALUE);
                out.setText((item.title != null && !item.title.equals(commandLabel(item)) ? "$ " + item.title + "\n\n" : "")
                    + (item.outputTrimmed ? "[earlier output trimmed]\n" : "") + o);
            } else if (item.running()) {
                out.setVisibility(View.VISIBLE);
                out.setMaxLines(4);
                out.setText(ChatItem.lastLines(o, 4));
            } else {
                out.setVisibility(View.GONE);
            }
        }
    }

    private final class FilesHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView head, body;
        final ChatItem[] ref = new ChatItem[1];
        FilesHolder() {
            super(padded(4, 4));
            LinearLayout c = card(Ui.BORDER);
            head = Ui.text(mCtx, 14, Ui.TEXT);
            body = Ui.mono(mCtx, 12, Ui.MUTED);
            c.addView(head);
            c.addView(body);
            Ui.margins(body, 0, Ui.dp(mCtx, 6), 0, 0);
            ((FrameLayout) itemView).addView(c);
            c.setOnClickListener(v -> {
                ChatItem it = ref[0];
                if (it == null) return;
                it.expanded = !it.expanded;
                rowChanged(this);
            });
        }
        @Override public void bind(ChatItem item) {
            ref[0] = item;
            JSONArray ch = item.changes == null ? new JSONArray() : item.changes;
            String verb = item.running() ? "Editing" : "declined".equals(item.status) ? "Declined edit to" : "failed".equals(item.status) ? "Failed to edit" : "Edited";
            head.setText(verb + " " + ch.length() + (ch.length() == 1 ? " file" : " files"));
            SpannableStringBuilder sb = new SpannableStringBuilder();
            for (int i = 0; i < ch.length(); i++) {
                JSONObject c = ch.optJSONObject(i);
                if (c == null) continue;
                String diff = c.optString("diff", "");
                // For a new or deleted file the "diff" is the whole content, without +/- marks.
                final String kind = changeKind(c);
                final boolean whole = "add".equals(kind) || "delete".equals(kind);
                int add = 0, del = 0;
                if (whole) {
                    int lines = 0;
                    if (!diff.isEmpty()) {
                        for (int k = 0; k < diff.length(); k++) if (diff.charAt(k) == '\n') lines++;
                        if (!diff.endsWith("\n")) lines++;
                    }
                    if ("add".equals(kind)) add = lines; else del = lines;
                } else {
                    for (String line : diff.split("\n")) {
                        if (line.startsWith("+") && !line.startsWith("+++")) add++;
                        else if (line.startsWith("-") && !line.startsWith("---")) del++;
                    }
                }
                if (sb.length() > 0) sb.append('\n');
                sb.append(Ui.shortPath(c.optString("path"))).append("  ");
                appendColored(sb, "+" + add, Ui.GREEN);
                sb.append(' ');
                appendColored(sb, "−" + del, Ui.RED);
                if (item.expanded && !diff.isEmpty()) {
                    sb.append("\n");
                    for (String line : diff.split("\n")) {
                        int color = whole ? ("add".equals(kind) ? Ui.GREEN : Ui.RED) : line.startsWith("+") ? Ui.GREEN : line.startsWith("-") ? Ui.RED : line.startsWith("@@") ? Ui.FAINT : Ui.MUTED;
                        appendColored(sb, line + "\n", color);
                    }
                }
            }
            body.setText(sb);
        }
    }

    /** "add", "delete" or "update": the kind is a string or an object with a type. */
    private static String changeKind(JSONObject change) {
        Object k = change.opt("kind");
        if (k instanceof JSONObject) return ((JSONObject) k).optString("type");
        return k == null ? "" : String.valueOf(k);
    }

    private static void appendColored(SpannableStringBuilder sb, String s, int color) {
        int start = sb.length();
        sb.append(s);
        sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private final class PlanHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView body;
        PlanHolder() {
            super(padded(4, 4));
            LinearLayout c = card(Ui.BORDER);
            body = Ui.text(mCtx, 14, Ui.TEXT);
            body.setLineSpacing(0, 1.35f);
            c.addView(body);
            ((FrameLayout) itemView).addView(c);
        }
        @Override public void bind(ChatItem item) {
            SpannableStringBuilder sb = new SpannableStringBuilder();
            appendColored(sb, "Plan", Ui.MUTED);
            if (item.text.length() > 0) appendColored(sb, "  " + item.text.toString().trim(), Ui.FAINT);
            JSONArray steps = item.steps == null ? new JSONArray() : item.steps;
            for (int i = 0; i < steps.length(); i++) {
                JSONObject s = steps.optJSONObject(i);
                if (s == null) continue;
                String st = s.optString("status");
                sb.append('\n');
                if ("completed".equals(st)) {
                    appendColored(sb, "✓ " + s.optString("step"), Ui.FAINT);
                } else if ("inProgress".equals(st)) {
                    appendColored(sb, "▸ ", Ui.ACCENT);
                    sb.append(s.optString("step"));
                } else {
                    appendColored(sb, "○ ", Ui.FAINT);
                    appendColored(sb, s.optString("step"), Ui.MUTED);
                }
            }
            body.setText(sb);
        }
    }

    private final class LineHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView line;
        final ChatItem[] ref = new ChatItem[1];
        LineHolder() {
            super(padded(4, 4));
            line = Ui.text(mCtx, 14, Ui.MUTED);
            ((FrameLayout) itemView).addView(line);
            copyOnLongPress(line, ref, false);
            line.setOnClickListener(v -> {
                ChatItem it = ref[0];
                if (it == null || it.path == null || !new File(it.path).isFile()) return;
                if (Files.isImage(it.path)) ImageViewer.show(mCtx, it.path, null);
                else Files.open(mCtx, it.path);
            });
        }
        @Override public void bind(ChatItem item) {
            ref[0] = item;
            boolean warning = "warning".equals(item.status);
            line.setTextColor(item.error ? Ui.RED : warning ? Ui.FAINT : Ui.MUTED);
            line.setTextSize(warning ? 12 : 14);
            line.setText(item.title == null ? item.text : (item.text.length() == 0 ? item.title : item.title + ": " + item.text));
        }
    }

    /** Turns one entry of a request's availableDecisions into a button label. */
    static String decisionLabel(Object d) {
        if (d instanceof String) {
            switch ((String) d) {
                case "accept": return "Allow once";
                case "acceptForSession": return "Allow for this session";
                case "decline": return "Deny";
                case "cancel": return "Deny and stop";
                default: return (String) d;
            }
        }
        if (d instanceof JSONObject) {
            JSONObject o = (JSONObject) d;
            JSONObject amend = o.optJSONObject("acceptWithExecpolicyAmendment");
            if (amend != null) {
                JSONArray prefix = amend.optJSONArray("execpolicy_amendment");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; prefix != null && i < prefix.length(); i++) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(prefix.optString(i));
                }
                return sb.length() == 0 ? "Always allow this" : "Always allow “" + sb + "”";
            }
            if (o.length() == 1) {
                String key = o.keys().next();
                return key.startsWith("accept") || key.startsWith("apply") ? "Always allow (" + key + ")" : key;
            }
        }
        return String.valueOf(d);
    }

    static boolean isPositive(Object d) {
        return !"decline".equals(d) && !"cancel".equals(d);
    }

    private final class ApprovalHolder extends RecyclerView.ViewHolder implements Binder {
        final TextView title, body, reason, result;
        final LinearLayout buttons;
        ApprovalHolder() {
            super(padded(6, 6));
            LinearLayout c = card(Ui.AMBER);
            title = Ui.text(mCtx, 15, Ui.TEXT);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            body = Ui.mono(mCtx, 13, Ui.TEXT);
            body.setBackground(Ui.round(mCtx, Ui.CODE_BG, 8, 0));
            body.setPadding(Ui.dp(mCtx, 8), Ui.dp(mCtx, 6), Ui.dp(mCtx, 8), Ui.dp(mCtx, 6));
            reason = Ui.text(mCtx, 13, Ui.MUTED);
            result = Ui.text(mCtx, 13, Ui.MUTED);
            buttons = Ui.column(mCtx);
            c.addView(title);
            c.addView(body, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            c.addView(reason);
            c.addView(buttons, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            c.addView(result);
            Ui.margins(body, 0, Ui.dp(mCtx, 8), 0, 0);
            Ui.margins(reason, 0, Ui.dp(mCtx, 6), 0, 0);
            Ui.margins(buttons, 0, Ui.dp(mCtx, 6), 0, 0);
            ((FrameLayout) itemView).addView(c);
        }
        @Override public void bind(final ChatItem item) {
            title.setText(item.title);
            body.setText(item.text);
            body.setVisibility(item.text.length() == 0 ? View.GONE : View.VISIBLE);
            String r = item.output.toString();
            reason.setText(r);
            reason.setVisibility(r.isEmpty() ? View.GONE : View.VISIBLE);
            buttons.removeAllViews();
            if (!item.resolved) {
                JSONArray offered = item.requestParams == null ? null : item.requestParams.optJSONArray("availableDecisions");
                if (offered == null || offered.length() == 0) {
                    offered = new JSONArray().put("accept").put("acceptForSession").put("decline");
                }
                boolean first = true;
                for (int i = 0; i < offered.length(); i++) {
                    final Object d = offered.opt(i);
                    final String label = decisionLabel(d);
                    TextView b = Ui.button(mCtx, label, first && isPositive(d));
                    if (isPositive(d)) first = false;
                    b.setOnClickListener(v -> { if (!item.resolved) mActions.onDecision(item, d, label); });
                    buttons.addView(b, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    Ui.margins(b, 0, Ui.dp(mCtx, 6), 0, 0);
                }
            }
            buttons.setVisibility(item.resolved ? View.GONE : View.VISIBLE);
            result.setVisibility(item.resolved ? View.VISIBLE : View.GONE);
            result.setText(item.resolution == null ? "" : item.resolution);
        }
    }

    private final class QuestionHolder extends RecyclerView.ViewHolder implements Binder {
        final LinearLayout box;
        QuestionHolder() {
            super(padded(6, 6));
            box = card(Ui.AMBER);
            ((FrameLayout) itemView).addView(box);
        }
        @Override public void bind(final ChatItem item) {
            box.removeAllViews();
            JSONArray qs = item.requestParams == null ? null : item.requestParams.optJSONArray("questions");
            if (qs == null) qs = new JSONArray();
            if (item.resolved) {
                TextView t = Ui.text(mCtx, 14, Ui.MUTED);
                t.setText(item.resolution);
                box.addView(t);
                return;
            }
            final JSONObject answers = new JSONObject();
            final EditText[] fields = new EditText[qs.length()];
            for (int i = 0; i < qs.length(); i++) {
                final JSONObject q = qs.optJSONObject(i);
                if (q == null) continue;
                TextView h = Ui.text(mCtx, 15, Ui.TEXT);
                h.setTypeface(Typeface.DEFAULT_BOLD);
                h.setText(q.optString("header", "Question"));
                TextView body = Ui.text(mCtx, 14, Ui.TEXT);
                body.setText(q.optString("question"));
                box.addView(h);
                box.addView(body);
                Ui.margins(body, 0, Ui.dp(mCtx, 4), 0, Ui.dp(mCtx, 8));
                JSONArray opts = q.optJSONArray("options");
                final boolean single = qs.length() == 1;
                if (opts != null) {
                    // With several questions a tap picks; the picked option stays bright, the rest dim.
                    final List<TextView> choices = new ArrayList<>();
                    for (int j = 0; j < opts.length(); j++) {
                        JSONObject o = opts.optJSONObject(j);
                        if (o == null) continue;
                        final String label = o.optString("label");
                        TextView b = Ui.button(mCtx, label, false);
                        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        box.addView(b, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        Ui.margins(b, 0, 0, 0, Ui.dp(mCtx, 6));
                        choices.add(b);
                        b.setOnClickListener(v -> {
                            put(answers, q.optString("id"), label);
                            if (single) { mActions.onAnswer(item, answers); return; }
                            for (TextView other : choices) other.setAlpha(other == v ? 1f : 0.4f);
                        });
                    }
                }
                if (opts == null || q.optBoolean("isOther")) {
                    EditText e = new EditText(mCtx);
                    e.setTextColor(Ui.TEXT);
                    e.setHintTextColor(Ui.FAINT);
                    e.setHint(q.optBoolean("isSecret") ? "Answer (hidden)" : "Answer");
                    if (q.optBoolean("isSecret")) e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    fields[i] = e;
                    box.addView(e, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }
            TextView send = Ui.button(mCtx, "Send answer", true);
            box.addView(send, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.margins(send, 0, Ui.dp(mCtx, 8), 0, 0);
            final JSONArray questions = qs;
            send.setOnClickListener(v -> {
                for (int i = 0; i < fields.length; i++) {
                    JSONObject q = questions.optJSONObject(i);
                    if (fields[i] != null && q != null && fields[i].getText().length() > 0)
                        put(answers, q.optString("id"), fields[i].getText().toString());
                }
                mActions.onAnswer(item, answers);
            });
        }
    }

    private static void put(JSONObject answers, String id, String value) {
        try {
            answers.put(id, new JSONObject().put("answers", new JSONArray().put(value)));
        } catch (Exception ignored) {}
    }
}
