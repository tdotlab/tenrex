package com.termux.app.terminal;

import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.terminal.TerminalSession;

/** What TermuxService needs from whoever shows its sessions; codex/Terminals is that. Replaces
 *  termux-app's class of the same name, which was tied to its own activity. */
public abstract class TermuxTerminalSessionActivityClient extends TermuxTerminalSessionClientBase {
    public abstract void setCurrentSession(TerminalSession session);
    public abstract void termuxSessionListNotifyUpdated();
}
