package com.termux.app.codex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.Arrays;

/** Level bars, newest on the right. */
final class WaveView extends View {

    private final float[] mLevels = new float[96];
    private int mHead;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();

    WaveView(Context c) {
        super(c);
        mPaint.setColor(Ui.TEXT);
    }

    void reset() {
        Arrays.fill(mLevels, 0f);
        mHead = 0;
        invalidate();
    }

    void add(float v) {
        mLevels[mHead] = v;
        mHead = (mHead + 1) % mLevels.length;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        float bar = 3 * d, gap = 2.5f * d, min = 2 * d;
        int n = Math.min(mLevels.length, (int) ((w + gap) / (bar + gap)));
        int len = mLevels.length;
        for (int i = 0; i < n; i++) {
            float v = mLevels[(mHead - n + i + 2 * len) % len];
            float bh = Math.max(min, v * h);
            float x = w - (n - i) * (bar + gap) + gap;
            mRect.set(x, (h - bh) / 2, x + bar, (h + bh) / 2);
            c.drawRoundRect(mRect, bar / 2, bar / 2, mPaint);
        }
    }
}
