package com.termux.app.mcp.infra;

import android.content.Context;
import android.content.SharedPreferences;

/** MCP 的全部持久化状态，一个文件名，键名集中在这里。 */
public final class BridgePrefs {

    private static final String FILE = "termux_mcp";

    private BridgePrefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context c) {
        return sp(c).getBoolean("enabled", true);
    }

    public static int getPort(Context c) {
        return sp(c).getInt("port", 8765);
    }

    /** 端口范围 1024–65535（非 root 无法监听特权端口）。 */
    public static void setPort(Context c, int port) {
        if (port < 1024 || port > 65535) return;
        sp(c).edit().putInt("port", port).apply();
    }

    public static boolean allowLan(Context c) {
        return sp(c).getBoolean("allow_lan", true);
    }

    public static void setAllowLan(Context c, boolean v) {
        sp(c).edit().putBoolean("allow_lan", v).apply();
    }

    /** DEBUG 日志是否入缓冲；默认关，重启后保持用户上次的选择。 */
    public static boolean verboseLogs(Context c) {
        return sp(c).getBoolean("verbose_logs", false);
    }

    public static void setVerboseLogs(Context c, boolean v) {
        sp(c).edit().putBoolean("verbose_logs", v).apply();
    }

    public static boolean allowDangerous(Context c) {
        return sp(c).getBoolean("allow_dangerous", false);
    }

    public static void setAllowDangerous(Context c, boolean v) {
        sp(c).edit().putBoolean("allow_dangerous", v).apply();
    }

    public static String getTunnelUrl(Context c) {
        return sp(c).getString("tunnel_url", "");
    }

    public static void setTunnelUrl(Context c, String v) {
        sp(c).edit().putString("tunnel_url", v == null ? "" : v).apply();
    }

    public static void setTunnelUrlAt(Context c, long v) {
        sp(c).edit().putLong("tunnel_url_at", v).apply();
    }

    public static int getTunnelFails(Context c) {
        return sp(c).getInt("tunnel_fails", 0);
    }

    public static void setTunnelFails(Context c, int v) {
        sp(c).edit().putInt("tunnel_fails", v).apply();
    }

    public static long getTunnelFailAt(Context c) {
        return sp(c).getLong("tunnel_fail_at", 0L);
    }

    public static void setTunnelFailAt(Context c, long v) {
        sp(c).edit().putLong("tunnel_fail_at", v).apply();
    }

    public static long getBackoffUntil(Context c) {
        return sp(c).getLong("backoff_until", 0L);
    }

    public static void setBackoffUntil(Context c, long v) {
        sp(c).edit().putLong("backoff_until", v).apply();
    }

    public static int getSeenVersion(Context c) {
        return sp(c).getInt("seen_version", 0);
    }

    public static void setSeenVersion(Context c, int v) {
        sp(c).edit().putInt("seen_version", v).apply();
    }

    /** 被用户关掉的工具名；服务端 listTools 和 callTool 都按它过滤。 */
    public static java.util.Set<String> getDisabledTools(Context c) {
        java.util.Set<String> out = new java.util.HashSet<>();
        String raw = sp(c).getString("disabled_tools", "");
        if (!raw.isEmpty()) {
            for (String one : raw.split(",")) {
                if (!one.isEmpty()) out.add(one);
            }
        }
        return out;
    }

    public static void setDisabledTools(Context c, java.util.Set<String> names) {
        StringBuilder sb = new StringBuilder();
        for (String n : names) {
            if (sb.length() > 0) sb.append(',');
            sb.append(n);
        }
        sp(c).edit().putString("disabled_tools", sb.toString()).apply();
    }

    public static String getLastError(Context c) {
        return sp(c).getString("last_error", "");
    }

    public static void setLastError(Context c, String v) {
        sp(c).edit().putString("last_error", v == null ? "" : v).apply();
    }

}
