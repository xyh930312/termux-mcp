package com.termux.app.mcp.infra;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Termux 的运行环境：所有子进程都用这一套变量，避免 PATH 丢失导致命令找不到。 */
public final class TermuxEnv {

    public static final String PREFIX = "/data/data/com.termux/files/usr";
    public static final String HOME = "/data/data/com.termux/files/home";

    private TermuxEnv() {}

    public static Map<String, String> vars() {
        Map<String, String> env = new HashMap<>(System.getenv());
        env.put("PREFIX", PREFIX);
        env.put("HOME", HOME);
        env.put("TMPDIR", PREFIX + "/tmp");
        env.put("PATH", PREFIX + "/bin:" + PREFIX + "/bin/applets:/system/bin:/system/xbin");
        env.put("LD_LIBRARY_PATH", PREFIX + "/lib");
        env.put("LANG", "en_US.UTF-8");
        env.put("TERM", "xterm-256color");
        env.put("SHELL", PREFIX + "/bin/bash");
        env.remove("LD_PRELOAD");
        return env;
    }

    public static File shell() {
        File bash = new File(PREFIX + "/bin/bash");
        return bash.canExecute() ? bash : new File("/system/bin/sh");
    }

    /** 对外展示的短路径：把 /data/data/com.termux/files 折成 ~ 与 $PREFIX。 */
    public static String pretty(String path) {
        if (path == null) return "";
        // 必须带上分隔符：否则 /…/homex 会被显示成 ~x，看着像正常路径
        if (path.equals(HOME) || path.startsWith(HOME + "/"))
            return "~" + path.substring(HOME.length());
        if (path.equals(PREFIX) || path.startsWith(PREFIX + "/"))
            return "$PREFIX" + path.substring(PREFIX.length());
        return path;
    }
}
