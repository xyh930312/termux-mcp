package com.termux.app.mcp.infra.tunnel;

import com.termux.app.mcp.infra.log.BridgeLog;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 进程宿主：唯一有权 spawn / kill cloudflared 的地方。
 *
 * <p>核心是<b>代次（gen）</b>：每次 spawn 分配一个自增编号，stdout 线程和退出回调
 * 都带着自己那一次的编号。宿主一旦换了新进程，旧编号的所有回调都会被丢弃。</p>
 *
 * <p>以前的实现对不上人：pump 线程读全局 process，旧进程退出时那个变量已经指向
 * 新进程，于是它把新进程当成自己 kill 掉，还顺手清掉新进程刚拿到的域名。</p>
 */
public final class ProcessHost {

    /** 回调进引擎的事件出口。全部在后台线程调用，引擎负责投递到自己的队列。 */
    public interface Sink {
        void onLine(int gen, String line);

        void onExit(int gen, int code);

        void onKilled(int gen);
    }

    private final Sink sink;
    private final java.util.concurrent.atomic.AtomicInteger seq =
        new java.util.concurrent.atomic.AtomicInteger(100);

    private volatile Process proc;
    private volatile int gen;

    public ProcessHost(Sink sink) {
        this.sink = sink;
    }

    public boolean alive() {
        Process p = proc;
        return p != null && p.isAlive();
    }

    /** 当前代次；0 表示没有在世进程。 */
    public int gen() {
        return gen;
    }

    /**
     * 启动新进程并返回它的代次。调用方必须保证此刻没有在世进程——
     * 这是引擎的职责，宿主不替它做判断。
     */
    public int spawn(List<String> cmd) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();

        final int g = seq.incrementAndGet();
        proc = p;
        gen = g;

        Thread t = new Thread(() -> pump(g, p), "tunnel-stdout-" + g);
        t.setDaemon(true);
        t.start();
        return g;
    }

    private void pump(int g, Process p) {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                // 已被新代次取代：立即停止转发，不再产生任何事件
                if (g != gen) return;
                sink.onLine(g, line);
            }
        } catch (Throwable e) {
            // 流被关闭属于正常收尾
            BridgeLog.d(BridgeLog.TUNNEL, "读取隧道输出失败 gen=" + g + ": " + e.getMessage());
        } finally {
            try {
                if (br != null) br.close();
            } catch (Throwable ignored) {
            }
            // 只有"自己还是当前代次"才报退出；被 kill 的情况由 killAsync 回调负责
            if (g == gen) sink.onExit(g, exitCodeOf(p));
        }
    }

    /**
     * 异步终止当前进程。完成后回调 {@link Sink#onKilled(int)}，参数是<b>被终止那一代</b>。
     */
    public void killAsync() {
        final Process p = proc;
        final int g = gen;
        if (proc == p) {
            proc = null;
            gen = 0;
        }
        if (p == null) {
            sink.onKilled(g);
            return;
        }
        Thread t = new Thread(() -> {
            terminate(p);
            sink.onKilled(g);
        }, "tunnel-kill-" + g);
        t.setDaemon(true);
        t.start();
    }

    // ---------------------------------------------------------------- 终止

    private static void terminate(Process p) {
        int pid = pidOf(p);
        try {
            p.destroy();
            if (waitDead(p, 2000)) {
                return;
            }
            try {
                p.destroyForcibly();
            } catch (Throwable e) {
                BridgeLog.d(BridgeLog.TUNNEL, "destroyForcibly 失败 pid=" + pid + ": " + e.getMessage());
            }
            if (waitDead(p, 2000)) {
                return;
            }
            kill9(pid);
            waitDead(p, 1500);
        } catch (Throwable e) {
            BridgeLog.d(BridgeLog.TUNNEL, "终止隧道进程失败: " + e.getMessage());
        }
    }

    private static boolean waitDead(Process p, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (!p.isAlive()) return true;
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !p.isAlive();
            }
        }
        return !p.isAlive();
    }

    private static int exitCodeOf(Process p) {
        try {
            return p.exitValue();
        } catch (Throwable e) {
            return -1;
        }
    }

    /** Android 的 ProcessImpl 没有公开 pid，只能反射取。 */
    private static int pidOf(Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            Object v = f.get(p);
            return v instanceof Integer ? (Integer) v : -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    /**
     * 硬杀。收尾最多等 5.5 秒，这段时间 pid 可能被系统复用给别的进程，
     * 所以动手前必须确认它还是 cloudflared——误杀无关进程比漏杀危险得多。
     */
    private static void kill9(int pid) {
        if (pid <= 0) return;
        String cmd = readProc(pid, "cmdline");
        if (cmd == null || !cmd.contains("cloudflared")) return;
        try {
            Runtime.getRuntime().exec(new String[]{"kill", "-9", String.valueOf(pid)}).waitFor();
        } catch (Throwable e) {
            BridgeLog.d(BridgeLog.TUNNEL, "kill -9 隧道进程失败 pid=" + pid + ": " + e.getMessage());
        }
    }

    private static String readProc(int pid, String name) {
        File f = new File("/proc/" + pid + "/" + name);
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[2048];
            int n = in.read(b);
            if (n <= 0) return null;
            return new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return null;
        }
    }
}
