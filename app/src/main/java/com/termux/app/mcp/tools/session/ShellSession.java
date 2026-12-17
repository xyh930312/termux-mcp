package com.termux.app.mcp.tools.session;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 一个常驻 shell 会话：cwd/环境留在进程内，marker 分隔命令输出边界。 */
public final class ShellSession {
    public final String id;
    public final Process process;
    private final OutputStream stdin;
    private final InputStream stdout;
    private final StringBuilder buffer = new StringBuilder();
    public volatile long lastUsed = System.currentTimeMillis();
    public volatile int cmds;

    ShellSession(String id, Process process, OutputStream stdin, InputStream stdout) {
        this.id = id;
        this.process = process;
        this.stdin = stdin;
        this.stdout = stdout;
    }

    public synchronized ShellResult run(String command, long timeoutMs) throws IOException {
        String marker = "__MCP_END_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "__";
        String payload = command + "\nprintf '\\n" + marker + "%s\\n' \"$?\"\n";
        stdin.write(payload.getBytes(StandardCharsets.UTF_8));
        stdin.flush();

        long deadline = System.currentTimeMillis() + timeoutMs;
        StringBuilder out = new StringBuilder();
        byte[] buf = new byte[4096];
        int code = -1;
        boolean seen = false;
        boolean dead = false;
        final int max = ShellSessions.MAX_OUTPUT;
        final int hardCap = max * 2;
        while (System.currentTimeMillis() < deadline) {
            if (stdout.available() > 0) {
                int n = stdout.read(buf);
                if (n <= 0) break;
                String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                buffer.append(chunk);
                if (buffer.length() > hardCap) {
                    buffer.delete(0, buffer.length() - hardCap);
                }
            }
            String all = buffer.toString();
            int idx = all.indexOf(marker);
            if (idx >= 0) {
                int codeStart = idx + marker.length();
                int nl = all.indexOf('\n', codeStart);
                if (nl < 0) {
                    try { Thread.sleep(10); } catch (InterruptedException e) { break; }
                    continue;
                }
                String codeStr = all.substring(codeStart, nl).trim();
                try { code = Integer.parseInt(codeStr); } catch (NumberFormatException ignored) {}
                out.append(all, 0, idx);
                buffer.setLength(0);
                seen = true;
                break;
            }
            if (!process.isAlive()) {
                // 命令把 shell 退出了（如 exit）或进程异常终止：不再傻等到超时
                dead = true;
                try {
                    while (stdout.available() > 0) {
                        int n = stdout.read(buf);
                        if (n <= 0) break;
                        buffer.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    }
                } catch (Throwable ignored) {}
                break;
            }
            try { Thread.sleep(10); } catch (InterruptedException e) { break; }
        }
        lastUsed = System.currentTimeMillis();
        cmds++;
        if (!seen && !dead) {
            // 超时但 shell 仍在：我们写入的 marker printf 还排在 stdin 队列里，命令可能刚好收尾。
            // 再宽限一小段尝试读到 marker 完成同步，避免下一次 run 读到本次残留输出而错位。
            long grace = System.currentTimeMillis() + Math.min(2000L, Math.max(500L, timeoutMs / 2));
            while (System.currentTimeMillis() < grace) {
                if (stdout.available() > 0) {
                    int n = stdout.read(buf);
                    if (n <= 0) break;
                    buffer.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    if (buffer.length() > hardCap) buffer.delete(0, buffer.length() - hardCap);
                    int gi = buffer.indexOf(marker);
                    if (gi < 0) continue;
                    int cs = gi + marker.length();
                    int nl2 = buffer.indexOf("\n", cs);
                    if (nl2 < 0) continue;
                    String codeStr2 = buffer.substring(cs, nl2).trim();
                    try { code = Integer.parseInt(codeStr2); } catch (NumberFormatException ignored) {}
                    out.append(buffer, 0, gi);
                    buffer.setLength(0);
                    seen = true;
                    break;
                }
                try { Thread.sleep(10); } catch (InterruptedException e) { break; }
            }
        }
        if (!seen) {
            String pending = buffer.toString();
            buffer.setLength(0);
            if (pending.length() > max) {
                return new ShellResult(-1, "…（前段已丢弃，仅保留尾部 "
                    + (max / 1024) + "K 字符）\n"
                    + pending.substring(pending.length() - max), true);
            }
            if (dead) {
                int exit = -1;
                try { exit = process.exitValue(); } catch (Throwable ignored) {}
                return new ShellResult(exit, pending, false);
            }
            return new ShellResult(124, pending + "\n[会话等待超时 " + timeoutMs
                + "ms；命令可能仍在运行，下次写入前建议 session_read 确认或 session_kill 重建]", false);
        }
        String text = out.toString();
        if (text.length() > max) {
            String head = text.substring(0, max / 2);
            String tail = text.substring(text.length() - max / 2);
            return new ShellResult(code, head + "\n…（已截断）…\n" + tail, true);
        }
        return new ShellResult(code, text, false);
    }

    public void kill() {
        try { stdin.close(); } catch (Throwable ignored) {}
        try { process.destroy(); } catch (Throwable ignored) {}
    }

    public boolean alive() { return process.isAlive(); }
}
