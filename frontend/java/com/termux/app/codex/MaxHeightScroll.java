package com.termux.app.codex;

import android.content.Context;
import android.widget.ScrollView;

/** A ScrollView that wraps its content up to {@code max} pixels, then scrolls. */
final class MaxHeightScroll extends ScrollView {

    int max = Integer.MAX_VALUE;
    MaxHeightScroll(Context c) { super(c); }
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.max(0, max), MeasureSpec.AT_MOST));
    }
}
