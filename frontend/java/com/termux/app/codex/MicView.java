package com.termux.app.codex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** A microphone drawn in place, so it is not an emoji. */
final class MicView extends View {

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();

    MicView(Context c) {
        super(c);
        mPaint.setColor(Ui.TEXT);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        mPaint.setStyle(Paint.Style.FILL);
        mRect.set(cx - 3.5f * d, cy - 8.5f * d, cx + 3.5f * d, cy + 2f * d);
        c.drawRoundRect(mRect, 3.5f * d, 3.5f * d, mPaint);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.8f * d);
        mRect.set(cx - 6.5f * d, cy - 6f * d, cx + 6.5f * d, cy + 5f * d);
        c.drawArc(mRect, 0, 180, false, mPaint);
        c.drawLine(cx, cy + 5f * d, cx, cy + 8.5f * d, mPaint);
    }
}
