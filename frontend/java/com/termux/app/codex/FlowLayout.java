package com.termux.app.codex;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Lays children out in rows, wrapping to the next row when one is full. */
final class FlowLayout extends ViewGroup {

    int gap;
    FlowLayout(Context c, int gap) { super(c); this.gap = gap; }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int x = 0, y = 0, rowH = 0, widest = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            c.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            if (x > 0 && x + c.getMeasuredWidth() > width) { x = 0; y += rowH + gap; rowH = 0; }
            x += c.getMeasuredWidth() + gap;
            widest = Math.max(widest, x - gap);
            rowH = Math.max(rowH, c.getMeasuredHeight());
        }
        // Wrapped, it is as wide as its widest row, so a parent can align it to the end.
        int w = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthSpec)
            : Math.min(MeasureSpec.getSize(widthSpec), widest + getPaddingLeft() + getPaddingRight());
        setMeasuredDimension(w, y + rowH + getPaddingTop() + getPaddingBottom());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l - getPaddingLeft() - getPaddingRight();
        int x = 0, y = 0, rowH = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            if (x > 0 && x + c.getMeasuredWidth() > width) { x = 0; y += rowH + gap; rowH = 0; }
            c.layout(getPaddingLeft() + x, getPaddingTop() + y, getPaddingLeft() + x + c.getMeasuredWidth(), getPaddingTop() + y + c.getMeasuredHeight());
            x += c.getMeasuredWidth() + gap;
            rowH = Math.max(rowH, c.getMeasuredHeight());
        }
    }
}
