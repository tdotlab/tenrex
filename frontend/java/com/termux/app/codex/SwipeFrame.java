package com.termux.app.codex;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** A frame that notices a swipe to the right over whatever is in it. The drawer's own swipe only
 *  starts at the very edge, which is where phones with gestures go back. Anything under the finger
 *  that scrolls sideways itself keeps the gesture. */
final class SwipeFrame extends FrameLayout {
    private final Runnable mDo;
    private final int mSlop;
    private float mX, mY;
    private boolean mWatch;

    SwipeFrame(Context c, Runnable then) {
        super(c);
        mDo = then;
        mSlop = ViewConfiguration.get(c).getScaledPagingTouchSlop();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mX = e.getX(); mY = e.getY();
                mWatch = !scrolls(this, mX, mY);
                break;
            case MotionEvent.ACTION_POINTER_DOWN: mWatch = false; break;
            case MotionEvent.ACTION_MOVE: return swiped(e);
            default: break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        // Nothing under the finger wanted it: keep watching the same gesture here.
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE) swiped(e);
        return mWatch || e.getActionMasked() == MotionEvent.ACTION_DOWN;
    }

    private boolean swiped(MotionEvent e) {
        if (!mWatch) return false;
        float dx = e.getX() - mX, dy = Math.abs(e.getY() - mY);
        if (dy > mSlop && dy > Math.abs(dx)) { mWatch = false; return false; }
        if (dx < 1.5f * mSlop || Math.abs(dx) < 2 * dy) return false;
        mWatch = false;
        mDo.run();
        return true;
    }

    private static boolean scrolls(ViewGroup g, float x, float y) {
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View v = g.getChildAt(i);
            if (v.getVisibility() != VISIBLE) continue;
            float cx = x + g.getScrollX() - v.getLeft() - v.getTranslationX(), cy = y + g.getScrollY() - v.getTop() - v.getTranslationY();
            if (cx < 0 || cy < 0 || cx >= v.getWidth() || cy >= v.getHeight()) continue;
            if (v.canScrollHorizontally(1) || v.canScrollHorizontally(-1)) return true;
            if (v instanceof ViewGroup && scrolls((ViewGroup) v, cx, cy)) return true;
        }
        return false;
    }
}
