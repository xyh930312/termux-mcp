package com.termux.app.mcp.tools.session;
import java.util.Map;
import com.termux.app.mcp.infra.log.BridgeLog;
import java.io.IOException;
import java.util.List;
import java.util.Set;

/**
 * 命令执行层门面：一次性命令委托 {@link ShellExecutor}，常驻会话由
 * {@link SessionRegistry}/{@link ShellSession} 持有。
 */
public final class ShellSessions {
    public static final int MAX_OUTPUT = 256 * 1024;
    private final SessionRegistry registry = new SessionRegistry();
    private java.util.concurrent.ScheduledExecutorService idle;
    /** 会话上一次命令输出。归本类持有（与会话同生命周期），只经方法访问，不对外暴露可变 Map。 */
    private final Map<String, String> lastOutput =
        new java.util.concurrent.ConcurrentHashMap<>();

    public ShellSessions() {}

    public void putOutput(String id, String text) { lastOutput.put(id, text); }
    public String getOutput(String id) { return lastOutput.getOrDefault(id, ""); }
    public void removeOutput(String id) { lastOutput.remove(id); }
    /** 只保留仍在册的会话输出，回收自然退出会话的残留缓存。 */
    public void retainOutputs(Set<String> ids) { lastOutput.keySet().retainAll(ids); }

    public ShellResult exec(String command, long timeoutMs) throws IOException {
        return ShellExecutor.exec(command, timeoutMs);
    }

    public void startIdleSweeper(final long idleMs) {
        if (idle != null) return;
        idle = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mcp-idle");
            t.setDaemon(true);
            return t;
        });
        idle.scheduleWithFixedDelay(() -> {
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

    public List<String[]> recentEnded() { return registry.recentEnded(); }
    public Set<String> ids() { return registry.ids(); }
    public ShellSession createSession() throws IOException { return registry.create(); }
    public ShellSession session(String id) { return registry.get(id); }
    public List<String[]> listSessions() { return registry.list(); }
    public boolean killSession(String id) {
        boolean ok = registry.kill(id);
        if (ok) lastOutput.remove(id);
        return ok;
    }
    public void killAll() {
        registry.killAll();
        lastOutput.clear();
    }
}
