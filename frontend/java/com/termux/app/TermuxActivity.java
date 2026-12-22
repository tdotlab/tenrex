package com.termux.app;

import android.content.Context;
import android.content.Intent;

import com.termux.app.codex.TenrexActivity;

/** The launcher entry and the only activity. It replaces termux-app's class of the same name and
 *  keeps that name because icons people have pinned to their home screen point at it. */
public final class TermuxActivity extends TenrexActivity {

    public static Intent newInstance(Context context) {
        return new Intent(context, TermuxActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static void startTermuxActivity(Context context) { context.startActivity(newInstance(context)); }
}
