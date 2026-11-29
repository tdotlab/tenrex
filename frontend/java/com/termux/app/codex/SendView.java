package com.termux.app.codex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Send (an up arrow) or stop (a rounded square), drawn on the exact centre of the button.
 * Font glyphs sit on the text baseline, which is why the old ■ looked off-centre.
 */
final class SendView extends View {

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final android.graphics.Path mPath = new android.graphics.Path();
    private boolean mStop;

    SendView(Context c) {
        super(c);
        mPaint.setColor(0xFF000000);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setStop(boolean stop) {
        if (stop == mStop) return;
        mStop = stop;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (mStop) {
            float s = 5.5f * d;
            mPaint.setStyle(Paint.Style.FILL);
            mRect.set(cx - s, cy - s, cx + s, cy + s);
            c.drawRoundRect(mRect, 2f * d, 2f * d, mPaint);
            return;
        }
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(2.2f * d);
        float h = 6.5f * d, w = 5.5f * d;
        c.drawLine(cx, cy + h, cx, cy - h, mPaint);
        mPath.reset();
        mPath.moveTo(cx - w, cy - h + w);
        mPath.lineTo(cx, cy - h);
        mPath.lineTo(cx + w, cy - h + w);
        c.drawPath(mPath, mPaint);
    }
}
