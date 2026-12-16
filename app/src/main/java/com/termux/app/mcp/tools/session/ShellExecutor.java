package com.termux.app.mcp.tools.session;

import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.log.BridgeLog;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 一次性命令执行：跑完即退，超时强杀，读线程避免管道阻塞。 */
final class ShellExecutor {
    private ShellExecutor() {}

    static ShellResult exec(String command, long timeoutMs) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(TermuxEnv.shell().getAbsolutePath(), "-c", command);
        pb.directory(new File(TermuxEnv.HOME));
        pb.environment().clear();
        pb.environment().putAll(TermuxEnv.vars());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();

        final StringBuilder sb = new StringBuilder();
        final boolean[] truncated = new boolean[1];
        Thread pump = new Thread(() -> {
            try {
                truncated[0] = drain(p.getInputStream(), sb, ShellSessions.MAX_OUTPUT);
            } catch (Throwable ignored) {
            }
        }, "mcp-exec-reader");
        pump.setDaemon(true);
        pump.start();

        boolean finished;
        try {
            finished = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            finished = false;
        }
        if (!finished) {
            p.destroyForcibly();
            try {
                pump.join(1000);
            } catch (InterruptedException ignored) {
            }
            BridgeLog.w(BridgeLog.SHELL, "命令超时 " + timeoutMs + "ms，已强杀", null);
            return new ShellResult(124, sb + "\n[超时 " + timeoutMs + "ms，进程已强杀]", truncated[0]);
        }
        try {
            pump.join(2000);
        } catch (InterruptedException ignored) {
        }
        int code;
        try {
            code = p.exitValue();
        } catch (IllegalThreadStateException e) {
            code = -1;
        }
        return new ShellResult(code, sb.toString(), truncated[0]);
    }

    private static boolean drain(InputStream in, StringBuilder sb, int limit) throws IOException {
        try (java.io.Reader r = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
            char[] buf = new char[4096];
            int n;
            boolean truncated = false;
            while ((n = r.read(buf)) > 0) {
                if (sb.length() >= limit) {
                    truncated = true;
                    continue;
                }
                int room = limit - sb.length();
                if (n > room) {
                    sb.append(buf, 0, room);
                    truncated = true;
                } else {
                    sb.append(buf, 0, n);
                }
            }
            return truncated;
        }
    }
}
