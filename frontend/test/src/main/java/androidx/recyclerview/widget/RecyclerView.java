package androidx.recyclerview.widget;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** Shows every row, built again after each change: enough to find out whether a row can be drawn. */
public class RecyclerView extends FrameLayout {

    public static final int NO_POSITION = -1;

    public abstract static class ViewHolder {
        public final View itemView;
        int mPosition = NO_POSITION;
        public ViewHolder(View v) { itemView = v; }
        public int getAdapterPosition() { return mPosition; }
    }

    public abstract static class Adapter<H extends ViewHolder> {
        RecyclerView mList;
        public abstract H onCreateViewHolder(ViewGroup parent, int type);
        public abstract void onBindViewHolder(H h, int position);
        public abstract int getItemCount();
        public long getItemId(int position) { return -1; }
        public int getItemViewType(int position) { return 0; }
        public void setHasStableIds(boolean on) {}
        private void changed(int position, int max) {
            if (position < 0 || position >= max) throw new IndexOutOfBoundsException("row " + position + " of " + max);
            notifyDataSetChanged();
        }
        public final void notifyDataSetChanged() { if (mList != null) mList.rebuildSoon(); }
        public final void notifyItemChanged(int i) { changed(i, getItemCount()); }
        public final void notifyItemChanged(int i, Object payload) { changed(i, getItemCount()); }
        public final void notifyItemInserted(int i) { changed(i, getItemCount()); }
        public final void notifyItemRemoved(int i) { changed(i, getItemCount() + 1); }
        public final void notifyItemRangeInserted(int i, int n) { changed(i, getItemCount()); }
        public final void notifyItemRangeRemoved(int i, int n) { changed(i, getItemCount() + n); }
    }

    public abstract static class LayoutManager { RecyclerView mList; }
    public abstract static class ItemAnimator {}

    public static class LayoutParams extends FrameLayout.LayoutParams {
        public LayoutParams(int w, int h) { super(w, h); }
    }

    private Adapter<ViewHolder> mAdapter;
    private final Runnable mRebuild = this::rebuild;

    public RecyclerView(Context c) { super(c); }
    public void setLayoutManager(LayoutManager m) { m.mList = this; }
    public ItemAnimator getItemAnimator() { return null; }
    public void scrollToPosition(int i) {}
    public void setHasFixedSize(boolean on) {}

    @SuppressWarnings("unchecked")
    public <H extends ViewHolder> void setAdapter(Adapter<H> a) {
        mAdapter = (Adapter<ViewHolder>) a;
        a.mList = this;
    }

    private void rebuildSoon() {
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        removeCallbacks(mRebuild);
        h.post(mRebuild);
    }

    private void rebuild() {
        removeAllViews();
        for (int i = 0; i < mAdapter.getItemCount(); i++) {
            ViewHolder h = mAdapter.onCreateViewHolder(this, mAdapter.getItemViewType(i));
            h.mPosition = i;
            mAdapter.onBindViewHolder(h, i);
            addView(h.itemView);
        }
    }
}
