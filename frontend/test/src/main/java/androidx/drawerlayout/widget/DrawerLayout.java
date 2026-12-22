package androidx.drawerlayout.widget;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/** Opens and closes at once. */
public class DrawerLayout extends FrameLayout {

    public static final int STATE_IDLE = 0;

    public static class LayoutParams extends FrameLayout.LayoutParams {
        public LayoutParams(int w, int h) { super(w, h); }
    }

    public interface DrawerListener {
        void onDrawerOpened(View v);
        void onDrawerStateChanged(int state);
    }

    public abstract static class SimpleDrawerListener implements DrawerListener {
        @Override public void onDrawerOpened(View v) {}
        @Override public void onDrawerStateChanged(int state) {}
    }

    private DrawerListener mListener;
    private boolean mOpen;

    public DrawerLayout(Context c) { super(c); }
    public void setScrimColor(int color) {}
    public void addDrawerListener(DrawerListener l) { mListener = l; }
    public boolean isDrawerOpen(int gravity) { return mOpen; }
    public void closeDrawer(int gravity) { mOpen = false; }
    public void closeDrawer(int gravity, boolean animate) { mOpen = false; }
    public void openDrawer(int gravity) {
        mOpen = true;
        if (mListener != null) mListener.onDrawerOpened(this);
    }
}
