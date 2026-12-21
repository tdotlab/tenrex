package androidx.recyclerview.widget;

import android.content.Context;
import android.view.View;

public class LinearLayoutManager extends RecyclerView.LayoutManager {
    public LinearLayoutManager(Context c) {}
    public void setStackFromEnd(boolean on) {}
    public View findViewByPosition(int i) { return mList == null ? null : mList.getChildAt(i); }
}
