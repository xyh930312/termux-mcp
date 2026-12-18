package com.termux.app.mcp.core;

import java.util.Locale;
import com.termux.shared.mcp.McpToolSpec;
import java.util.regex.Pattern;

/** 命令高危拦截：防手滑，不是安全边界。 */
final class DangerGuard {
    private DangerGuard() {}

    static final Pattern SPLIT_CMDS = Pattern.compile("\\s*(?:;|&&|\\|\\||\\n)\\s*");

    static McpToolSpec.McpError blocked(String what) {
        return new McpToolSpec.McpError(-32001, "已拦截高危操作：" + what
            + "。这是防手滑，不是安全边界；确要执行请在设置里打开「允许高危命令」。", "blocked");
    }

    static void checkDangerous(String cmd, boolean allowDangerous) throws McpToolSpec.McpError {
        if (allowDangerous) return;
        String low = cmd == null ? "" : cmd.toLowerCase(Locale.ROOT);
        for (String seg : SPLIT_CMDS.split(low)) {
            String s = seg.trim();
            if (s.isEmpty()) continue;
            String[] tok = s.split("\\s+");
            for (String t : tok) {
                if (t.equals("mkfs") || t.startsWith("mkfs.") || t.equals("fdisk")
                    || t.equals("reboot") || t.equals("shutdown") || t.equals("halt")
                    || t.equals("poweroff") || t.equals("wipe")) {
                    throw blocked("会破坏分区或直接关机/重启（" + t + "）");
                }
            }
            if (s.contains("dd ") && (s.contains("of=/dev/") || s.contains("of=/proc/"))) {
                throw blocked("dd 直接写裸设备");
            }
            if (s.contains(":(){") || s.contains(":(){:|:&};:")) {
                throw blocked("fork 炸弹");
            }
            int rmAt = -1;
            for (int i = 0; i < tok.length; i++) {
                if (tok[i].equals("rm") || tok[i].endsWith("/rm")) {
                    rmAt = i;
                    break;
                }
            }
            if (rmAt >= 0) {
                boolean rec = false, force = false;
                for (int i = rmAt + 1; i < tok.length; i++) {
                    String t = tok[i];
                    if (t.equals("--recursive")) rec = true;
                    else if (t.equals("--force")) force = true;
                    else if (t.startsWith("-")) {
                        if (t.contains("r")) rec = true;
                        if (t.contains("f")) force = true;
                    } else if (rec || force) {
                        if (t.equals("/") || t.equals("/*") || t.equals("~") || t.equals("~/")
                            || t.equals("$home") || t.equals("$home/") || t.equals("${home}")
                            || t.equals("/data") || t.equals("/system") || t.equals("/sdcard")
                            || t.equals("/storage")) {
                            throw blocked("递归删除指向 " + t);
                        }
                    }
                }
            }
            if (tok[0].equals("mv") && tok.length > 1
                && (tok[1].equals("/") || tok[1].equals("~"))) {
                throw blocked("mv 搬动根目录/家目录");
            }
            if (tok[0].equals("find") && s.contains(" -delete")
                && (s.startsWith("find / ") || s.contains("find / -"))) {
                throw blocked("find / -delete 扫根目录");
            }
            if (tok[0].equals("chmod") && s.contains("777")
                && (s.endsWith(" /") || s.endsWith(" /*"))) {
                throw blocked("chmod 777 根目录");
            }
        }
    }
}
