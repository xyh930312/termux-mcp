package com.termux.app.mcp.tools.dev;
import com.termux.app.mcp.tools.session.ShellResult;
import com.termux.app.mcp.tools.dev.SysSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.tools.session.ShellSessions;
import android.content.Context;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** SysToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class SysToolSet extends ToolSet {
    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public SysToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(SysSpecs.logcat, this::logcat));
        reg.register(make(SysSpecs.open_settings, this::openSettings));
        reg.register(make(SysSpecs.sys_info, a -> sysInfo()));
    }

    public String logcat(Map<String, Object> args) throws McpToolSpec.McpError {
        int lines = (int) Json.num(args, "lines", 300);
        lines = Math.max(20, Math.min(3000, lines));
        String grep = Json.str(args, "grep", "").trim();
        String level = Json.str(args, "level", "").trim().toUpperCase(java.util.Locale.ROOT);
        boolean self = Json.bool(args, "self", false);
        boolean clear = Json.bool(args, "clear", false);

        List<String> cmd = new ArrayList<>();
        cmd.add("logcat");
        cmd.add("-d");
        cmd.add("-v");
        cmd.add("threadtime");
        cmd.add("-t");
        cmd.add(String.valueOf(lines));
        if (self) {
            cmd.add("--pid");
            cmd.add(String.valueOf(android.os.Process.myPid()));
        }
        if (!level.isEmpty()) {
            if (!"VDIWEFA".contains(level) || level.length() != 1) {
                throw new McpToolSpec.McpError(-32602, "level 只能是 V/D/I/W/E/F/A 中的一个");
            }
            cmd.add("*:" + level);
        }

        String out;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder sb = new StringBuilder();
            int cap = 400_000;               // 单次最多回 400KB，防把上下文灌爆
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (!grep.isEmpty() && !line.toLowerCase(java.util.Locale.ROOT)
                            .contains(grep.toLowerCase(java.util.Locale.ROOT))) continue;
                    if (sb.length() + line.length() + 1 > cap) {
                        sb.append("…(超出 400KB 已截断，收窄 lines/grep)\n");
                        break;
                    }
                    sb.append(line).append('\n');
                }
            }
            try {
                p.waitFor();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            out = sb.toString();
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "读 logcat 失败: " + e);
        }

        if (clear) {
            try {
                ProcessBuilder pb = new ProcessBuilder("logcat", "-c").redirectErrorStream(true);
                Process p = pb.start();
                p.waitFor();
            } catch (Throwable ignored) {
            }
        }
        if (out.isEmpty()) {
            return "没有匹配的日志（lines=" + lines + (grep.isEmpty() ? "" : "，grep=" + grep) + "）";
        }
        int n = out.split("\n", -1).length - 1;
        return "共 " + n + " 行（uid 内，含本应用与 Termux）：\n" + out;
    }
    public String openSettings(Map<String, Object> args) throws McpToolSpec.McpError {
        String target = Json.str(args, "target", "app").trim();
        if (ctx.context == null) throw new McpToolSpec.McpError(-32001, "没有 Context，打不开设置页");
        if (!(target.equals("app") || target.equals("overlay") || target.equals("battery")
            || target.equals("notification_listener") || target.equals("usage")
            || target.equals("write_settings") || target.equals("storage"))) {
            throw new McpToolSpec.McpError(-32602, "不支持的 target: " + target
                + "（可选 app/overlay/battery/notification_listener/usage/write_settings/storage）");
        }
        android.content.Intent intent;
        try {
            switch (target) {
                case "overlay":
                    intent = new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + ctx.context.getPackageName()));
                    break;
                case "battery":
                    intent = new android.content.Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:" + ctx.context.getPackageName()));
                    break;
                case "notification_listener":
                    intent = new android.content.Intent(
                        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
                    break;
                case "usage":
                    intent = new android.content.Intent(
                        android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS);
                    break;
                case "write_settings":
                    intent = new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        android.net.Uri.parse("package:" + ctx.context.getPackageName()));
                    break;
                case "storage":
                    intent = new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + ctx.context.getPackageName()));
                    break;
                case "app":
                default:
                    intent = new android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + ctx.context.getPackageName()));
                    break;
            }
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.context.startActivity(intent);
            BridgeLog.detail("target=" + target);
            return Json.obj("opened", target, "ok", true);
        } catch (Throwable e) {
            throw new McpToolSpec.McpError(-32001, "打开失败: " + e);
        }
    }
    public String sysInfo() throws McpToolSpec.McpError {
        String cmd = "echo model=$(getprop ro.product.model);"
            + "echo android=$(getprop ro.build.version.release);"
            + "echo sdk=$(getprop ro.build.version.sdk);"
            + "echo abi=$(uname -m);"
            + "echo cores=$(nproc);"
            + "echo mem_total_kb=$(awk '/MemTotal/{print $2}' /proc/meminfo);"
            + "echo mem_avail_kb=$(awk '/MemAvailable/{print $2}' /proc/meminfo);"
            + "echo data_total_kb=$(df -k /data | awk 'NR==2{print $2}');"
            + "echo data_free_kb=$(df -k /data | awk 'NR==2{print $4}');"
            + "echo prefix=$(echo $PREFIX);"
            + "echo kernel=$(uname -r);"
            + "echo baseband=$(getprop gsm.version.baseband);"
            + "echo security_patch=$(getprop ro.build.version.security_patch);"
            + "echo build_id=$(getprop ro.build.display.id);"
            + "echo soc=$(getprop ro.soc.model);";
        try {
            ShellResult r = deps.sessions().exec(cmd, 15000);
            java.util.LinkedHashMap<String, Object> m = new java.util.LinkedHashMap<>();
            for (String line : r.output.split("\n")) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim();
                String v = line.substring(i + 1).trim();
                if (k.isEmpty()) continue;
                if (k.endsWith("_kb") || k.endsWith("_s") || k.equals("sdk") || k.equals("cores")) {
                    try {
                        m.put(k, Long.parseLong(v));
                        continue;
                    } catch (NumberFormatException ignored) {
                    }
                }
                m.put(k, v);
            }
            // Android 17 把 /proc/uptime 也锁了，用 Java 的 elapsedRealtime 更稳
            m.put("uptime_s", android.os.SystemClock.elapsedRealtime() / 1000);
            try {
                m.put("overlay", android.provider.Settings.canDrawOverlays(ctx.context));
            } catch (Throwable ignored) {
            }
            try {
                if (ctx.context != null) {
                    m.put("notifications", androidx.core.app.NotificationManagerCompat
                        .from(ctx.context).areNotificationsEnabled());
                }
            } catch (Throwable ignored) {
            }
            return Json.value(m);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "读取失败: " + e);
        }
    }
}
