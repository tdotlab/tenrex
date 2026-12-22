package com.termux.shared.termux.shell.command.environment;

import android.content.Context;

import java.util.HashMap;

/** Stand-in for termux-shared's class: the environment the tests themselves run in. */
public class TermuxShellEnvironment {
    public HashMap<String, String> getEnvironment(Context context, boolean isFailSafe) {
        return new HashMap<>(System.getenv());
    }
    public static void writeEnvironmentToFile(Context context) {}
}
