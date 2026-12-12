package com.termux.app.mcp.tunnel;

import android.content.Context;
import android.os.PowerManager;

import com.termux.app.mcp.BridgeLog;
import com.termux.app.mcp.McpPrefs;
import com.termux.app.mcp.TunnelBeacon;
import com.termux.app.mcp.TunnelLog;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 隧道引擎：单线程事件循环。
 *
 * <p>所有外部动作都被翻译成 {@link TunnelEvent} 投进同一条队列，由唯一的
 * engine 线程依次处理。因此状态只有一个写入者，不需要锁，也不可能出现
 * "两条路径同时起两个 cloudflared"。</p>
 *
 * <p>三条纪律：</p>
 * <ol>
 *   <li>engine 线程绝不阻塞——杀进程、探测端口都在别的线程做，结果以事件回来。</li>
 *   <li>任何进程回调都必须带 gen，与当前代次不符的一律丢弃。</li>
 *   <li>状态只在这里改，UI 只能读。</li>
 * </ol>
 */
public final class TunnelEngine implements ProcessHost.Sink {

    private static final TunnelEngine INSTANCE = new TunnelEngine();

    public static TunnelEngine get() {
        return INSTANCE;
    }

    private static final int TICK_SECONDS = 10;
    private static final int PROBE_TIMEOUT_MS = 700;
    private final ArrayBlockingQueue<TunnelEvent> queue = new ArrayBlockingQueue<>(512);

    private final ExecutorService loop = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tunnel-engine");
        t.setDaemon(true);
        return t;
    });

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tunnel-timer");
        t.setDaemon(true);
        return t;
    });

    private final ExecutorService prober = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tunnel-probe");
        t.setDaemon(true);
        return t;
    });

    private final ProcessHost host = new ProcessHost(this);

    private Context app;

    private volatile TunnelState state = TunnelState.IDLE;
    private volatile long upSince;
    private volatile String url = "";
    private volatile boolean userStopped;
    private volatile boolean probing;

    // 以下字段只在 engine 线程读写
    private int restartStep;
    private int healthFails;
    private boolean pendingRestart;
    private long lastRegisteredAt;
    private PowerManager.WakeLock wakeLock;

    private TunnelEngine() {
        loop.execute(this::run);
        timer.scheduleAtFixedRate(
            () -> post(TunnelEvent.of(TunnelEvent.TICK)),
            TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------ 对外只读

    public TunnelState state() {
        return state;
    }

    public long upSince() {
        return upSince;
    }

    public boolean alive() {
        return host.alive();
    }

    // ------------------------------------------------------------ 对外命令

    /** App 启动 / 回到前台时调用：用户没手动关就确保在跑。 */
    public void start(Context context) {
        if (context != null) app = context.getApplicationContext();
        userStopped = false;
        post(TunnelEvent.of(TunnelEvent.START));
    }

    /** 用户长按：彻底停掉，且不再自动恢复。 */
    public void stop() {
        userStopped = true;
        post(TunnelEvent.of(TunnelEvent.STOP));
    }

    /**
     * 用户长按重开。返回值直接用于 toast，必须是真话：
     * 冷却中就说冷却中，不能一律回"已重启"骗用户反复按。
     */
    public String retry(Context context) {
        if (context != null) app = context.getApplicationContext();
        // 手动重试是最高优先级：不设冷却、不看退避，用户按了就是立刻重来
        post(TunnelEvent.of(TunnelEvent.RETRY));
        return "正在重连…";
    }

    // ------------------------------------------------------------ 事件循环

    private void post(TunnelEvent e) {
        if (!queue.offer(e)) {
            BridgeLog.w(BridgeLog.TUNNEL, "事件队列满，丢弃 type=" + e.type);
        }
    }

    private void run() {
        while (!Thread.currentThread().isInterrupted()) {
            TunnelEvent e;
            try {
                e = queue.take();
            } catch (InterruptedException x) {
                return;
            }
            try {
                handle(e);
            } catch (Throwable t) {
                BridgeLog.e(BridgeLog.TUNNEL, "隧道事件处理异常 type=" + e.type, t);
            }
        }
    }

    private void handle(TunnelEvent e) {
        switch (e.type) {
            case TunnelEvent.START: onStart(); break;
            case TunnelEvent.STOP: onStop(); break;
            case TunnelEvent.RETRY: onRetry(); break;
            case TunnelEvent.TICK: onTick(); break;
            case TunnelEvent.HEALTH: onHealth(e.ok); break;
            case TunnelEvent.LINE: handleLine(e.gen, e.text); break;
            case TunnelEvent.EXIT: handleExit(e.gen, e.code); break;
            case TunnelEvent.KILLED: handleKilled(); break;
            default: break;
        }
    }

    private void onStart() {
        if (app == null) return;
        if (userStopped) {
            transit(TunnelState.IDLE, "用户已手动关闭，不自动重启");
            return;
        }
        if (host.alive()) return;
        if (inBackoff()) {
            transit(TunnelState.BACKOFF, "退避中");
            return;
        }
        spawn();
    }

    private void onStop() {
        Context c = app;
        pendingRestart = false;
        restartStep = 0;
        healthFails = 0;
        upSince = 0;
        if (c != null) {
            McpPrefs.setLastError(c, "隧道已手动关闭 · 长按地址栏或状态徽章可重开");
        }
        transit(TunnelState.IDLE, "手动关闭");
        releaseAwake();
        host.killAsync();
    }

    private void onRetry() {
        Context c = app;
        if (c == null) return;
        McpPrefs.setTunnelFails(c, 0);
        McpPrefs.setTunnelFailAt(c, 0L);
        McpPrefs.setBackoffUntil(c, 0L);
        restartStep = 0;
        healthFails = 0;
        userStopped = false;
        BridgeLog.i(BridgeLog.TUNNEL, "手动重试");
        if (host.alive()) {
            // 先杀干净再起：否则旧进程还在连，新进程又申请一个隧道，白烧一次配额
            pendingRestart = true;
            transit(TunnelState.SPAWNING, "重试：先终止旧进程");
            host.killAsync();
        } else {
            spawn();
        }
    }

    private void onTick() {
        Context c = app;
        if (c == null || userStopped) return;

        if (host.alive()) {
            // 息屏后 CPU 睡下去 QUIC 心跳会停摆：每 10 秒续一次 60 秒超时，
            // 进程活着就一直持有，进程没了自然过期释放。
            keepAwake();

            // L2：连接注册后 90 秒内没有任何重新注册的迹象，说明链路已被摘掉
            if (state == TunnelState.UP && lastRegisteredAt > 0L
                && System.currentTimeMillis() - lastRegisteredAt > 90_000L) {
                lastRegisteredAt = System.currentTimeMillis();
                transit(TunnelState.DEGRADED, "90 秒无注册心跳");
            }

            if (probing) return;
            probing = true;
            final int port = McpPrefs.getPort(c);
            prober.execute(() -> {
                boolean ok = listening(port, PROBE_TIMEOUT_MS);
                probing = false;
                post(TunnelEvent.health(ok));
            });
            return;
        }

        if (state == TunnelState.GIVEN_UP) return;
        if (inBackoff()) {
            if (state != TunnelState.BACKOFF) transit(TunnelState.BACKOFF, "退避中");
            return;
        }
        // 没有进程、也不在退避：看门狗职责
        spawn();
    }

    private void onHealth(boolean ok) {
        Context c = app;
        if (c == null || !host.alive()) return;

        if (ok) {
            healthFails = 0;
            if (state == TunnelState.DEGRADED) {
                transit(TunnelState.UP, "本地服务恢复");
                McpPrefs.setLastError(c, "");
            }
            return;
        }

        healthFails++;
        if (healthFails < RetryPolicy.HEALTH_FAILS_TO_DEGRADE) return;

        healthFails = 0;
        transit(TunnelState.DEGRADED, "本地 8765 不可达（MCP 服务没起来）");
        // 关键：8765 不通是本地服务的问题，隧道本身是好的（QUIC 仍注册着）。
        // 这里如果 killAsync 重启隧道，引擎会重新申请一条 quick tunnel，
        // 每次申请都吃一次出口 IP 配额 —— 连试几次就把配额打穿变成 429。
        // 正确做法：只把 MCP 服务拉起来，隧道原地不动。
        BridgeLog.w(BridgeLog.TUNNEL, "本地端口无人监听：只拉起 MCP 服务，隧道保持不动");
        McpPrefs.setLastError(c, "本地 8765 无响应，正在拉起 MCP 服务（隧道不动）");
        try {
            com.termux.app.mcp.TermuxMcpServer.restart(c);
        } catch (Throwable ignored) {
        }
    }

    private void handleLine(int gen, String line) {
        // 代次不符：旧进程残留输出，直接丢
        if (gen != host.gen()) return;
        Context c = app;
        if (c == null) return;

        BridgeLog.d(BridgeLog.TUNNEL, line);
        TunnelLog.append(line);

        String found = CloudflaredParser.urlFrom(line);
        if (found != null && !found.equals(url)) {
            url = found;
            McpPrefs.setTunnelUrl(c, found);
            McpPrefs.setTunnelUrlAt(c, System.currentTimeMillis());
            BridgeLog.i(BridgeLog.TUNNEL, "隧道地址 " + found);
            TunnelBeacon.announce(c, found);
        }

        if (CloudflaredParser.isRegistered(line)) {
            lastRegisteredAt = System.currentTimeMillis();
            McpPrefs.setTunnelFails(c, 0);
            McpPrefs.setTunnelFailAt(c, 0L);
            McpPrefs.setBackoffUntil(c, 0L);
            McpPrefs.setLastError(c, "");
            restartStep = 0;
            if (upSince == 0L) upSince = System.currentTimeMillis();
            transit(TunnelState.UP, "QUIC 连接已注册");
        }

        if (CloudflaredParser.isConnectionLost(line) && state == TunnelState.UP) {
            transit(TunnelState.CONNECTING, "连接被断开，等待重新注册");
        }

        if (CloudflaredParser.isRateLimited(line)) {
            onRateLimited();
        }
    }

    private void onRateLimited() {
        Context c = app;
        if (c == null) return;
        // 已经连上还出现 429 字样，属于误抓（比如某行日志里带了状态码）
        if (state == TunnelState.UP) return;

        long now = System.currentTimeMillis();
        RetryPolicy.RateLimited r = RetryPolicy.onRateLimited(
            now, McpPrefs.getTunnelFails(c), McpPrefs.getTunnelFailAt(c));
        McpPrefs.setTunnelFails(c, r.count);
        McpPrefs.setTunnelFailAt(c, r.windowStart);

        if (r.giveUp) {
            McpPrefs.setBackoffUntil(c, Long.MAX_VALUE);
            McpPrefs.setLastError(c, "429 已满 " + r.count + " 次（5 分钟内），停止自动重试；"
                + "出口 IP 配额耗尽，通常几小时后恢复，可长按手动重开");
            BridgeLog.w(BridgeLog.TUNNEL, "429 满 " + r.count + " 次，停止自动重试");
            transit(TunnelState.GIVEN_UP, "429 满额");
        } else {
            McpPrefs.setBackoffUntil(c, now + r.delayMs);
            McpPrefs.setLastError(c, "429 限流第 " + r.count + "/" + RetryPolicy.RATE_LIMIT + " 次，"
                + (r.delayMs / 1000) + " 秒后重试");
            BridgeLog.w(BridgeLog.TUNNEL, "429 第 " + r.count + "/" + RetryPolicy.RATE_LIMIT
                + " 次，退避 " + (r.delayMs / 1000) + " 秒");
            transit(TunnelState.BACKOFF, "429 限流");
        }
        pendingRestart = false;
        host.killAsync();
    }

    private void handleExit(int gen, int code) {
        if (gen != host.gen()) return; // 已被替换的旧进程
        upSince = 0;
        Context c = app;

        if (userStopped) {
            transit(TunnelState.IDLE, "进程退出（已手动关闭）");
            return;
        }
        if (state == TunnelState.GIVEN_UP) return;
        if (inBackoff()) {
            transit(TunnelState.BACKOFF, "进程退出，退避中");
            return;
        }
        releaseAwake();
        BridgeLog.w(BridgeLog.TUNNEL, "隧道进程退出 code=" + code);
        if (c != null) McpPrefs.setLastError(c, "隧道断开（code=" + code + "），准备重连");
        scheduleRestart("进程退出");
    }

    private void handleKilled() {
        if (!pendingRestart) return;
        pendingRestart = false;
        if (userStopped) {
            transit(TunnelState.IDLE, "已关闭");
            return;
        }
        if (inBackoff()) {
            transit(TunnelState.BACKOFF, "退避中");
            return;
        }
        spawn();
    }

    private void scheduleRestart(String why) {
        if (userStopped) return;
        long delay = RetryPolicy.restartDelay(restartStep);
        restartStep++;
        BridgeLog.i(BridgeLog.TUNNEL, why + "，" + (delay / 1000) + " 秒后重连（第 "
            + restartStep + " 次）");
        transit(TunnelState.BACKOFF, why);
        timer.schedule(() -> post(TunnelEvent.of(TunnelEvent.START)), delay, TimeUnit.MILLISECONDS);
    }

    // ------------------------------------------------------------ 进程

    private void spawn() {
        Context c = app;
        if (c == null) return;
        if (host.alive()) return;

        // App 被杀留下的孤儿 cloudflared 不属于任何一代，gen 管不到，
        // 它还会继续占着隧道和出口 IP 的配额，起新进程前先清掉。
        sweepOrphans();

        File cf = binary(c);
        if (cf == null) {
            transit(TunnelState.IDLE, "cloudflared 不可用");
            McpPrefs.setLastError(c, "cloudflared 释放失败，无法启动隧道");
            return;
        }
        ensureResolv(c);

        int port = McpPrefs.getPort(c);
        List<String> cmd = new ArrayList<>();
        cmd.add(cf.getAbsolutePath());
        cmd.add("--no-autoupdate");
        cmd.add("--edge-ip-version");
        cmd.add("4");
        // 4 条并发边缘连接：WiFi/5G 切换时一条断其余接管，地址不变
        cmd.add("--ha-connections");
        cmd.add("4");
        cmd.add("--protocol");
        cmd.add("quic");
        cmd.add("tunnel");
        cmd.add("--url");
        cmd.add("http://127.0.0.1:" + port);

        try {
            int gen = host.spawn(cmd);
            url = "";
            lastRegisteredAt = 0L;
            healthFails = 0;
            transit(TunnelState.SPAWNING, "启动 cloudflared gen=" + gen);
            BridgeLog.i(BridgeLog.TUNNEL, "隧道启动 gen=" + gen + " → 127.0.0.1:" + port);
        } catch (Throwable t) {
            BridgeLog.e(BridgeLog.TUNNEL, "启动 cloudflared 失败", t);
            McpPrefs.setLastError(c, "启动失败：" + t);
            scheduleRestart("启动失败");
        }
    }

    /** APK 内置的 Termux 源 cloudflared，首次使用时释放到私有目录。 */
    private File binary(Context c) {
        File dst = new File(c.getFilesDir(), "cloudflared-termux");
        if (dst.canExecute() && dst.length() > 1_000_000L) return dst;
        try {
            InputStream in = c.getAssets().open("cloudflared-termux-arm64");
            FileOutputStream out = new FileOutputStream(dst, false);
            byte[] buf = new byte[1 << 16];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            in.close();
            out.close();
            dst.setReadable(true, false);
            dst.setExecutable(true, false);
            BridgeLog.i(BridgeLog.TUNNEL, "释放内置 cloudflared " + (total / 1024 / 1024) + " MB");
            return dst.canExecute() ? dst : null;
        } catch (Throwable e) {
            BridgeLog.e(BridgeLog.TUNNEL, "释放 cloudflared 失败", e);
            return null;
        }
    }

    /** cloudflared 是 Go 二进制，读不到 resolv.conf 会退回 [::1]:53 然后解析失败。 */
    private void ensureResolv(Context c) {
        try {
            File files = c.getFilesDir().getParentFile();
            if (files == null) return;
            File etc = new File(new File(files, "usr"), "etc");
            if (!etc.isDirectory() && !etc.mkdirs()) return;
            File f = new File(etc, "resolv.conf");
            if (f.isFile() && f.length() > 0) {
                String cur = readAll(f);
                if (cur != null && cur.contains("nameserver")) return;
            }
            String body = "nameserver 223.5.5.5\nnameserver 119.29.29.29\nnameserver 1.1.1.1\n";
            FileOutputStream out = new FileOutputStream(f, false);
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.close();
            BridgeLog.i(BridgeLog.TUNNEL, "DNS: 已写入公网 nameserver");
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ 工具

    private void keepAwake() {
        Context c = app;
        if (c == null) return;
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                if (pm == null) return;
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "termux:mcp-tunnel");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(60_000L);
        } catch (Throwable ignored) {
        }
    }

    private void releaseAwake() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {
        }
    }

    /** 扫 /proc 清掉同 uid 的孤儿 cloudflared（包括用户自己在终端手动跑的那份）。 */
    private int sweepOrphans() {
        String[] names = new File("/proc").list();
        if (names == null) return 0;
        int uid = android.os.Process.myUid();
        int myPid = android.os.Process.myPid();
        int killed = 0;
        for (String n : names) {
            if (n == null || n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            int pid;
            try {
                pid = Integer.parseInt(n);
            } catch (Throwable e) {
                continue;
            }
            if (pid == myPid) continue;
            try {
                String cmd = readAll(new File("/proc/" + n + "/cmdline"));
                if (cmd == null || !cmd.contains("cloudflared")) continue;
                String st = readAll(new File("/proc/" + n + "/status"));
                if (st == null || !st.contains("Uid:\t" + uid + "\t")) continue;
                Runtime.getRuntime().exec(new String[]{"kill", "-9", n}).waitFor();
                killed++;
                BridgeLog.w(BridgeLog.TUNNEL, "清扫孤儿隧道进程 pid=" + pid);
            } catch (Throwable ignored) {
            }
        }
        return killed;
    }

    private boolean inBackoff() {
        Context c = app;
        if (c == null) return false;
        return System.currentTimeMillis() < McpPrefs.getBackoffUntil(c);
    }

    private void transit(TunnelState to, String why) {
        TunnelState from = state;
        if (from == to) return;
        state = to;
        BridgeLog.i(BridgeLog.TUNNEL, "隧道 " + from + " → " + to + " · " + why);
    }

    private static boolean listening(int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static String readAll(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[4096];
            int n = in.read(b);
            return n <= 0 ? null : new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------ ProcessHost.Sink

    @Override public void onLine(int gen, String line) {
        // 在投递前先降噪：一次启动有 40+ 行 precheck，全塞进队列没意义
        if (!BridgeLog.verbose() && !CloudflaredParser.worthKeeping(line)) return;
        post(TunnelEvent.line(gen, line));
    }

    @Override public void onExit(int gen, int code) {
        post(TunnelEvent.exit(gen, code));
    }

    @Override public void onKilled(int gen) {
        post(TunnelEvent.killed(gen));
    }
}
