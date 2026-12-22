package com.termux.app.codex;

import android.view.View;

/** What the rest of the app asks of the Terminal tab: its page, the list of open terminals for the
 *  drawer, and the few settings it has. {@link TerminalPage} is the real one; the tests, which run
 *  without Termux's classes, bring a stand-in. */
interface TerminalTab {

    View view();

    /** The tab is showing (and the Linux side is there), or has gone behind the chat. */
    void shown(boolean on);

    String title();
    String subtitle();

    int count();
    /** The one showing, or -1. */
    int current();
    String label(int i);
    /** What it is doing, in a few words. */
    String detail(int i);
    void select(int i);
    void add();
    void rename(int i, String name);
    void close(int i);

    /** Share, find links, paste and so on, for the terminal that is showing. */
    void textMenu();

    boolean keysShown();
    void showKeys(boolean on);
    int textSize();
    void stepText(boolean larger);
    boolean screenOn();
    void setScreenOn(boolean on);
    /** Asks for the phone's files and links them under ~/storage. */
    void storage();
}
