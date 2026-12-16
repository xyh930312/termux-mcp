package com.termux.app.mcp.tools.session;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.log.BridgeLog;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 命令执行层：一次性命令 + 常驻会话。
 *
 * <p>会话是一个活着的 shell 进程，cwd 和环境都留在里面；命令和输出之间靠唯一 marker 分隔，
 * 这样不需要 PTY 也能稳定拿到边界。</p>
 */
public final class ShellSessions {

    private static final ShellSessions INSTANCE = new ShellSessions();

    /** 单例访问器：能力由实例承载，避免静态方法不可替换。 */
    public static ShellSessions get() { return INSTANCE; }


    public final int MAX_OUTPUT = 256 * 1024;

    /** 一次执行的结果。 */
    public final class Result {
        public final int exitCode;
        public final String output;
        public final boolean truncated;

        Result(int exitCode, String output, boolean truncated) {
            this.exitCode = exitCode;
            this.output = output;
            this.truncated = truncated;
        }
    }

    private ShellSessions() {}

    /** 一次性命令：跑完即退，超时强杀。 */
    public Result exec(String command, long timeoutMs) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(TermuxEnv.shell().getAbsolutePath(), "-c", command);
        pb.directory(new File(TermuxEnv.HOME));
        pb.environment().clear();
        pb.environment().putAll(TermuxEnv.vars());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();

        // 先起读线程再等，否则 drain 会一直阻塞到进程自己结束，超时形同虚设
        final StringBuilder sb = new StringBuilder();
        final boolean[] truncated = new boolean[1];
        Thread pump = new Thread(() -> {
            try {
                truncated[0] = drain(p.getInputStream(), sb, MAX_OUTPUT);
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
            return new Result(124, sb + "\n[超时 " + timeoutMs + "ms，进程已强杀]", truncated[0]);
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
        return new Result(code, sb.toString(), truncated[0]);
    }

    private boolean drain(InputStream in, StringBuilder sb, int limit) throws IOException {
        // 用 Reader 而不是 8KB 字节块：按字节切会把跨块的中文变成 U+FFFD
        try (java.io.Reader r = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
            char[] buf = new char[4096];
            int n;
            boolean truncated = false;
            while ((n = r.read(buf)) > 0) {
                if (sb.length() >= limit) {
                    truncated = true;
                    continue;   // 继续读空管道，否则子进程写满缓冲区会卡住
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

    // ------------------------------------------------------------ 会话

    private java.util.concurrent.ScheduledExecutorService IDLE;

    /**
     * 空闲会话自动回收：每 60 秒扫一次，超过 idleMs 没有任何命令的会话直接杀掉。
     * 页脚写着 30 分钟，就得真有 30 分钟的行为，不能只写不管。
     */
    public void startIdleSweeper(final long idleMs) {
        if (IDLE != null) return;
        IDLE = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mcp-idle");
            t.setDaemon(true);
            return t;
        });
        IDLE.scheduleWithFixedDelay(() -> {
            try {
                long now = System.currentTimeMillis();
                for (String[] one : listSessions()) {
                    if (now - Long.parseLong(one[2]) <= idleMs) continue;
                    if (killSession(one[0])) {
                        BridgeLog.i(BridgeLog.SESS, "空闲回收 " + one[0]
                            + "（" + (idleMs / 60000) + " 分钟无操作）");
                    }
                }
            } catch (Throwable ignored) {
            }
        }, 60, 60, java.util.concurrent.TimeUnit.SECONDS);
    }

    public final class Session {
        public final String id;
        public final Process process;
        private final OutputStream stdin;
        private final InputStream stdout;
        private final StringBuilder buffer = new StringBuilder();
        public volatile long lastUsed = System.currentTimeMillis();
        /** 本会话累计执行的命令条数（页面上 CMDS 卡读它）。 */
        public volatile int cmds;

        Session(String id, Process process, OutputStream stdin, InputStream stdout) {
            this.id = id;
            this.process = process;
            this.stdin = stdin;
            this.stdout = stdout;
        }

        /** 发一条命令并读到 marker，返回合并输出。 */
        public synchronized Result run(String command, long timeoutMs) throws IOException {
            String marker = "__MCP_END_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "__";
            String payload = command + "\nprintf '\\n" + marker + "%s\\n' \"$?\"\n";
            stdin.write(payload.getBytes(StandardCharsets.UTF_8));
            stdin.flush();

            long deadline = System.currentTimeMillis() + timeoutMs;
            StringBuilder out = new StringBuilder();
            byte[] buf = new byte[4096];
            int code = -1;
            boolean seen = false;

            // 输出上限保护：marker 在最末尾，正常命令的输出都在它之前。
            // 一旦 buffer 超过硬上限，就丢弃最早的字节、只保留尾部，避免 yes 这类
            // 刷屏命令在超时窗口内把 StringBuilder 撑到数百 MB 导致 OOM。
            final int HARD_CAP = MAX_OUTPUT * 2;
            while (System.currentTimeMillis() < deadline) {
                if (stdout.available() > 0) {
                    int n = stdout.read(buf);
                    if (n <= 0) break;
                    String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                    buffer.append(chunk);
                    if (buffer.length() > HARD_CAP) {
                        buffer.delete(0, buffer.length() - HARD_CAP);
                    }
                }
                String all = buffer.toString();
                int idx = all.indexOf(marker);
                if (idx >= 0) {
                    // marker 后紧跟退出码再换行。若换行还没读到（分块边界正好切在
                    // marker 与码之间），继续读，不要提前用空码结束。
                    int codeStart = idx + marker.length();
                    int nl = all.indexOf('\n', codeStart);
                    if (nl < 0) {
                        // 退出码尚未完整到达，再等下一轮读取
                        try { Thread.sleep(10); } catch (InterruptedException e) { break; }
                        continue;
                    }
                    String codeStr = all.substring(codeStart, nl).trim();
                    try {
                        code = Integer.parseInt(codeStr);
                    } catch (NumberFormatException ignored) {
                    }
                    out.append(all, 0, idx);
                    buffer.setLength(0);
                    seen = true;
                    break;
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    break;
                }
            }
            lastUsed = System.currentTimeMillis();
            cmds++;
            if (!seen) {
                String pending = buffer.toString();
                buffer.setLength(0);
                if (pending.length() > MAX_OUTPUT) {
                    // 以前这里回 124，和"真超时"同码，客户端会去查超时；实际是输出溢出、进程还在跑
                    return new Result(-1, "…（前段已丢弃，仅保留尾部 "
                        + (MAX_OUTPUT / 1024) + "K 字符）\n"
                        + pending.substring(pending.length() - MAX_OUTPUT), true);
                }
                return new Result(124, pending + "\n[会话等待超时 " + timeoutMs + "ms]", false);
            }
            String text = out.toString();
            if (text.length() > MAX_OUTPUT) {
                String head = text.substring(0, MAX_OUTPUT / 2);
                String tail = text.substring(text.length() - MAX_OUTPUT / 2);
                return new Result(code, head + "\n…（已截断）…\n" + tail, true);
            }
            return new Result(code, text, false);
        }

        public void kill() {
            try {
                stdin.close();
            } catch (Throwable ignored) {
            }
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
        }

        public boolean alive() {
            return process.isAlive();
        }
    }

    private final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();

    /** 最近结束的会话，统一记录入口。所有 kill 路径都经 killSession/killAll 汇聚到这里。 */
    private final int ENDED_CAP = 50;
    private final java.util.List<String[]> ENDED = new java.util.ArrayList<>(); // {id, endedAtMs}

    private synchronized void rememberEnded(String id) {
        ENDED.add(0, new String[]{id, String.valueOf(System.currentTimeMillis())});
        while (ENDED.size() > ENDED_CAP) ENDED.remove(ENDED.size() - 1);
    }

    /** 最近结束会话快照（副本），供 UI 渲染。 */
    public synchronized java.util.List<String[]> recentEnded() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (String[] e : ENDED) out.add(e.clone());
        return out;
    }

    /** 存活会话 id 快照：TermuxToolHost 用它清理已退出会话的残留输出。 */
    public java.util.Set<String> ids() {
        return new java.util.HashSet<String>(SESSIONS.keySet());
    }

    private final java.util.concurrent.atomic.AtomicLong sessionSeq =
        new java.util.concurrent.atomic.AtomicLong();

    public Session createSession() throws IOException {
        ProcessBuilder pb = new ProcessBuilder(TermuxEnv.shell().getAbsolutePath(), "-s");
        pb.directory(new File(TermuxEnv.HOME));
        pb.environment().clear();
        pb.environment().putAll(TermuxEnv.vars());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        // 毫秒时间戳 + 进程内自增序号：同毫秒并发创建也不会撞 id 覆盖前一个会话
        String id = "s" + Long.toString(System.currentTimeMillis(), 36)
            + "-" + Long.toString(sessionSeq.incrementAndGet(), 36);
        Session s = new Session(id, p, p.getOutputStream(), p.getInputStream());
        SESSIONS.put(id, s);
        return s;
    }

    public Session session(String id) {
        return SESSIONS.get(id);
    }

    public List<String[]> listSessions() {
        List<String[]> out = new ArrayList<>();
        for (Session s : SESSIONS.values()) {
            out.add(new String[]{s.id, String.valueOf(s.alive()),
                String.valueOf(s.lastUsed), String.valueOf(s.cmds)});
        }
        return out;
    }

    public boolean killSession(String id) {
        Session s = SESSIONS.remove(id);
        if (s == null) return false;
        s.kill();
        rememberEnded(id);
        return true;
    }

    public void killAll() {
        for (Session s : SESSIONS.values()) {
            s.kill();
            rememberEnded(s.id);
        }
        SESSIONS.clear();
    }
}
