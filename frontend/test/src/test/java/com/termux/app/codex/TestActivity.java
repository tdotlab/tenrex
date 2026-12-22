package com.termux.app.codex;

import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/** The chat with a stand-in behind the Terminal tab, which only remembers what it was asked. */
public class TestActivity extends CodexChatActivity {

    static final class FakeTerminal implements TerminalTab {
        final FrameLayout view;
        final List<String> names = new ArrayList<>();
        int current = -1;
        boolean shown, keys = true, lit;
        int size = 9, menus;

        private final CodexChatActivity a;

        FakeTerminal(CodexChatActivity a) { this.a = a; view = new FrameLayout(a); }

        @Override public View view() { return view; }
        @Override public void shown(boolean on) { shown = on; if (on && names.isEmpty()) add(); }
        @Override public String title() { return current < 0 ? "Terminal" : names.get(current); }
        @Override public String subtitle() { return "~"; }
        @Override public int count() { return names.size(); }
        @Override public int current() { return current; }
        @Override public String label(int i) { return names.get(i); }
        @Override public String detail(int i) { return ""; }
        @Override public void select(int i) { current = i; }
        @Override public void add() { names.add("Terminal " + (names.size() + 1)); current = names.size() - 1; a.refreshTerminalHeader(); }
        @Override public void rename(int i, String name) { names.set(i, name); }
        @Override public void close(int i) { names.remove(i); current = names.size() - 1; }
        @Override public void textMenu() { menus++; }
        @Override public boolean keysShown() { return keys; }
        @Override public void showKeys(boolean on) { keys = on; }
        @Override public int textSize() { return size; }
        @Override public void stepText(boolean larger) { size += larger ? 1 : -1; }
        @Override public boolean screenOn() { return lit; }
        @Override public void setScreenOn(boolean on) { lit = on; }
        @Override public void storage() {}
    }

    FakeTerminal mFake;

    @Override TerminalTab createTerminal() { return mFake = new FakeTerminal(this); }
}
