package com.termux.app.mcp.infra.tunnel;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.log.BridgeLog;
import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 隧道单线程事件循环与状态机：所有状态写入都在 engine 线程完成。 */
final class TunnelEventLoop implements ProcessHost.Sink {
    private static final int TICK_SECONDS = 10;
    private static final int PROBE_TIMEOUT_MS = 700;
    /** 进程活着但超过这个时间还没注册成功，就判定为卡死并重启。 */
    private static final long REGISTER_TIMEOUT_MS = 40_000L;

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
    private final TunnelPower power = new TunnelPower();

    private Context app;

    private volatile TunnelState state = TunnelState.IDLE;
    private volatile long upSince;
    private volatile String url = "";
    private volatile boolean userStopped;
    private volatile boolean probing;
    private volatile boolean dnsChecking;

    // 以下字段只在 engine 线程读写
    private int restartStep;
    private int healthFails;
    private boolean pendingRestart;
    private long lastRegisteredAt;
    private String pendingUrl = "";
    private boolean registered;
    /** >0 表示正在等连接注册；到点仍未注册就重启 cloudflared。 */
    private long connectDeadlineAt;
    private final Set<Integer> activeConns = new HashSet<>();
    private int rateLimitedGen = -1;

    TunnelEventLoop() {
        loop.execute(this::run);
        timer.scheduleAtFixedRate(
            () -> post(TunnelEvent.of(TunnelEvent.TICK)),
            TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
    }


    TunnelState state() {
        return state;
    }

    long upSince() {
        return upSince;
    }

    boolean alive() {
        return host.alive();
    }

    // ------------------------------------------------------------ 对外命令

    /** App 启动 / 回到前台时调用：用户没手动关就确保在跑。 */
    void start(Context context) {
        if (context != null) app = context.getApplicationContext();
        userStopped = false;
        post(TunnelEvent.of(TunnelEvent.START));
    }

    /** 用户长按：彻底停掉，且不再自动恢复。 */
    void stop() {
        userStopped = true;
        post(TunnelEvent.of(TunnelEvent.STOP));
    }

    /**
     * 用户长按重开。返回值直接用于 toast，必须是真话：
     * 冷却中就说冷却中，不能一律回"已重启"骗用户反复按。
     */
    String retry(Context context) {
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
            case TunnelEvent.DNS: onDnsResult(e.gen, e.text, e.ok); break;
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
            BridgePrefs.setLastError(c, "隧道已手动关闭 · 长按地址栏或状态徽章可重开");
        }
        transit(TunnelState.IDLE, "手动关闭");
        power.release();
        host.killAsync();
    }

    private void onRetry() {
        Context c = app;
        if (c == null) return;
        BridgePrefs.setTunnelFails(c, 0);
        BridgePrefs.setTunnelFailAt(c, 0L);
        BridgePrefs.setBackoffUntil(c, 0L);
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
            power.keepAwake(app);

            if (registered && !pendingUrl.isEmpty() && url.isEmpty() && !dnsChecking) {
                startDnsCheck();
            }

            // 进程活着不等于隧道在推进：网络不匹配时 cloudflared 会卡在
            // Requesting new quick Tunnel，既不打印域名也不退出。这里按"多久还没注册成功"
            // 设硬超时，杀掉重启，避免 onTick 只探本地端口而永久停在 CONNECTING。
            if (connectDeadlineAt > 0 && System.currentTimeMillis() > connectDeadlineAt) {
                BridgeLog.w(BridgeLog.TUNNEL, "注册超时（>"
                    + (REGISTER_TIMEOUT_MS / 1000) + " 秒），杀掉 cloudflared 重试");
                BridgePrefs.setLastError(c, "隧道注册超时，正在自动重启");
                connectDeadlineAt = 0;
                pendingRestart = true;
                transit(TunnelState.CONNECTING, "注册超时，重启隧道");
                host.killAsync();
                return;
            }

            // L2 已移除：cloudflared 只在建连时打印一次 "Registered tunnel connection"，
            // 之后不再重复，所以"90 秒无注册心跳"每 90 秒必然误报一次，随即被本地探活
            // 拉回 UP，形成 UP→DEGRADED→UP 的抖动。真掉线由 isConnectionLost 覆盖，
            // 本地服务死了由下面那次探活覆盖，不需要这条判据。

            if (probing) return;
            probing = true;
            final int port = BridgePrefs.getPort(c);
            prober.execute(() -> {
                boolean ok = TunnelProcess.listening(port, PROBE_TIMEOUT_MS);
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
                BridgePrefs.setLastError(c, "");
            }
            return;
        }

        healthFails++;
        if (healthFails < RetryPolicy.HEALTH_FAILS_TO_DEGRADE) return;

        healthFails = 0;
        final int port = BridgePrefs.getPort(c);
        transit(TunnelState.DEGRADED, "本地 " + port + " 不可达（MCP 服务没起来）");
        // 关键：本地端口不通是本地服务的问题，隧道本身是好的（QUIC 仍注册着）。
        // 这里如果 killAsync 重启隧道，引擎会重新申请一条 quick tunnel，
        // 每次申请都吃一次出口 IP 配额 —— 连试几次就把配额打穿变成 429。
        // 正确做法：只把 MCP 服务拉起来，隧道原地不动。
        BridgeLog.w(BridgeLog.TUNNEL, "本地端口无人监听：只拉起 MCP 服务，隧道保持不动");
        BridgePrefs.setLastError(c, "本地 " + port + " 无响应，正在拉起 MCP 服务（隧道不动）");
        try {
            com.termux.app.mcp.server.TermuxMcpServer.restartMcpOnly(c);
        } catch (Throwable e) {
            BridgeLog.d(BridgeLog.TUNNEL, "仅重启 MCP 服务失败: " + e.getMessage());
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
        if (found != null && !found.equals(url) && !found.equals(pendingUrl)) {
            pendingUrl = found;
            BridgeLog.i(BridgeLog.TUNNEL, "发现隧道域名 " + found + "，等待注册与 DNS 验证");
            if (registered) startDnsCheck();
        }

        if (CloudflaredParser.isRegistered(line)) {
            int ci = CloudflaredParser.connIndex(line);
            activeConns.add(ci < 0 ? 0 : ci);
            lastRegisteredAt = System.currentTimeMillis();
            registered = true;
            connectDeadlineAt = 0;
            BridgePrefs.setTunnelFails(c, 0);
            BridgePrefs.setTunnelFailAt(c, 0L);
            BridgePrefs.setBackoffUntil(c, 0L);
            restartStep = 0;
            if (url.isEmpty()) {
                if (pendingUrl.isEmpty()) {
                    transit(TunnelState.CONNECTING, "QUIC 已注册，等待隧道域名");
                } else {
                    transit(TunnelState.CONNECTING, "QUIC 已注册，等待域名 DNS 生效");
                    startDnsCheck();
                }
            } else {
                BridgePrefs.setLastError(c, "");
                if (upSince == 0L) upSince = System.currentTimeMillis();
                transit(TunnelState.UP, "QUIC 连接已注册");
            }
        }

        if (CloudflaredParser.isConnectionLost(line)) {
            int ci = CloudflaredParser.connIndex(line);
            if (ci >= 0) {
                activeConns.remove(ci);
            } else if (activeConns.size() <= 1) {
                activeConns.clear();
            }
            // 只有所有边缘连接都掉了才算整条隧道掉线；多连接下单条重连不影响 UP。
            if (state == TunnelState.UP && activeConns.isEmpty()) {
                connectDeadlineAt = System.currentTimeMillis() + REGISTER_TIMEOUT_MS;
                transit(TunnelState.CONNECTING, "边缘连接已全部断开，等待重连");
            }
        }

        // 同一次 cloudflared 启动的多行 429 日志只记一次，避免重复计数冲到放弃。
        if (CloudflaredParser.isRateLimited(line) && gen != rateLimitedGen) {
            rateLimitedGen = gen;
            onRateLimited();
        }
    }

    private void startDnsCheck() {
        if (pendingUrl.isEmpty() || dnsChecking || !host.alive()) return;
        final int g = host.gen();
        final String candidate = pendingUrl;
        dnsChecking = true;
        prober.execute(() -> {
            boolean ok = TunnelProcess.dnsResolves(candidate);
            dnsChecking = false;
            post(TunnelEvent.dns(g, candidate, ok));
        });
    }

    private void onDnsResult(int gen, String candidate, boolean ok) {
        if (gen != host.gen() || !host.alive()) return;
        if (pendingUrl.isEmpty() || !pendingUrl.equals(candidate)) return;
        Context c = app;
        if (c == null) return;
        // cloudflared 输出 Registered tunnel connection 就说明隧道已在 Cloudflare 边缘注册成功。
        // 本机 Java/公共 DNS 探测在部分 Android 网络（Private DNS / 运营商拦截 UDP 53）会误报失败，
        // 不能反过来卡住已注册的地址；DNS 探测仅作日志提示，不再作为上线门槛。
        if (!ok) {
            BridgeLog.w(BridgeLog.TUNNEL, "DNS 探测未命中 " + candidate + "，但隧道已注册，直接启用该地址");
        }
        url = candidate;
        pendingUrl = "";
        BridgePrefs.setTunnelUrl(c, candidate);
        BridgePrefs.setTunnelUrlAt(c, System.currentTimeMillis());
        BridgePrefs.setLastError(c, "");
        BridgeLog.i(BridgeLog.TUNNEL, "隧道地址 " + candidate + "（已注册即启用）");
        TunnelBeacon.announce(c, candidate);
        if (upSince == 0L) upSince = System.currentTimeMillis();
        transit(TunnelState.UP, "隧道已注册，地址可用");
    }

    private void onRateLimited() {
        Context c = app;
        if (c == null) return;
        // 已经连上还出现 429 字样，属于误抓（比如某行日志里带了状态码）
        if (state == TunnelState.UP) return;

        long now = System.currentTimeMillis();
        RetryPolicy.RateLimited r = RetryPolicy.onRateLimited(
            now, BridgePrefs.getTunnelFails(c), BridgePrefs.getTunnelFailAt(c));
        BridgePrefs.setTunnelFails(c, r.count);
        BridgePrefs.setTunnelFailAt(c, r.windowStart);

        if (r.giveUp) {
            BridgePrefs.setBackoffUntil(c, Long.MAX_VALUE);
            BridgePrefs.setLastError(c, "429 已满 " + r.count + " 次（5 分钟内），停止自动重试；"
                + "出口 IP 配额耗尽，通常几小时后恢复，可长按手动重开");
            BridgeLog.w(BridgeLog.TUNNEL, "429 满 " + r.count + " 次，停止自动重试");
            transit(TunnelState.GIVEN_UP, "429 满额");
        } else {
            BridgePrefs.setBackoffUntil(c, now + r.delayMs);
            BridgePrefs.setLastError(c, "429 限流第 " + r.count + "/" + RetryPolicy.RATE_LIMIT + " 次，"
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
        connectDeadlineAt = 0;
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
        power.release();
        BridgeLog.w(BridgeLog.TUNNEL, "隧道进程退出 code=" + code);
        if (c != null) BridgePrefs.setLastError(c, "隧道断开（code=" + code + "），准备重连");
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
        TunnelProcess.sweepOrphans();

        File cf = TunnelProcess.binary(c);
        if (cf == null) {
            transit(TunnelState.IDLE, "cloudflared 不可用");
            BridgePrefs.setLastError(c, "cloudflared 释放失败，无法启动隧道");
            return;
        }
        TunnelProcess.ensureResolv(c);

        int port = BridgePrefs.getPort(c);
        List<String> cmd = new ArrayList<>();
        cmd.add(cf.getAbsolutePath());
        cmd.add("--no-autoupdate");
        // 不传 --edge-ip-version / --protocol：cloudflared 默认双栈 + 协议自动选择，
        // 强制 IPv4 会让纯 IPv6/双栈异常网络卡在申请阶段，强制 QUIC 会在 UDP 受限时连不上。
        cmd.add("tunnel");
        cmd.add("--url");
        cmd.add("http://127.0.0.1:" + port);

        try {
            int gen = host.spawn(cmd);
            url = "";
            pendingUrl = "";
            registered = false;
            connectDeadlineAt = System.currentTimeMillis() + REGISTER_TIMEOUT_MS;
            activeConns.clear();
            rateLimitedGen = -1;
            lastRegisteredAt = 0L;
            healthFails = 0;
            transit(TunnelState.SPAWNING, "启动 cloudflared gen=" + gen);
            BridgeLog.i(BridgeLog.TUNNEL, "隧道启动 gen=" + gen + " → 127.0.0.1:" + port);
        } catch (Throwable t) {
            BridgeLog.e(BridgeLog.TUNNEL, "启动 cloudflared 失败", t);
            BridgePrefs.setLastError(c, "启动失败：" + t);
            scheduleRestart("启动失败");
        }
    }

    /** APK 内置的 Termux 源 cloudflared，首次使用时释放到私有目录。 */

    private boolean inBackoff() {
        Context c = app;
        if (c == null) return false;
        return System.currentTimeMillis() < BridgePrefs.getBackoffUntil(c);
    }

    private void transit(TunnelState to, String why) {
        TunnelState from = state;
        if (from == to) return;
        state = to;
        BridgeLog.i(BridgeLog.TUNNEL, "隧道 " + from + " → " + to + " · " + why);
    }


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
