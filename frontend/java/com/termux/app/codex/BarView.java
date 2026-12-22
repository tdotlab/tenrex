package com.termux.app.codex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** A thin progress bar that eases to each new value. */
final class BarView extends View {
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mShown;
    private int mPercent;

    BarView(Context c) { super(c); }

    void set(int percent) {
        mPercent = Math.max(0, Math.min(100, percent));
        setContentDescription(mPercent + " percent");
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight(), w = getWidth(), r = h / 2;
        mPaint.setColor(Ui.SURFACE2);
        c.drawRoundRect(0, 0, w, h, r, r, mPaint);
        if (Math.abs(mPercent - mShown) > 0.1f) {
            mShown += (mPercent - mShown) * 0.12f;
            postInvalidateOnAnimation();
        }
        mPaint.setColor(Ui.TEXT);
        if (mShown > 0) c.drawRoundRect(0, 0, Math.max(h, w * mShown / 100f), h, r, r, mPaint);
    }
}
