package com.termux.app.mcp.server;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 工具调用统计：每次运行的调用次数、失败次数、累计耗时、工具清单数。
 *
 * <p>由 {@link TermuxToolHost} 持有一个实例，统计数据是实例状态而非裸的全局静态变量。
 * 进程级共享通过 {@link #get()} 单例访问器提供（兼容 UI / server 门面层的读取）。</p>
 */
public final class ToolStats {

    private static final ToolStats INSTANCE = new ToolStats();
    public static ToolStats get() { return INSTANCE; }

    /** 最近一次 listTools() 的数量。 */
    public volatile int lastCount = 0;

    private final Map<String, Integer> calls = new ConcurrentHashMap<>();
    private final Map<String, Long> costs = new ConcurrentHashMap<>();
    private final Map<String, Integer> fails = new ConcurrentHashMap<>();
    private final AtomicInteger errors = new AtomicInteger();

    public void record(String name, long ms) {
        calls.merge(name, 1, Integer::sum);
        costs.merge(name, ms, Long::sum);
    }

    public void recordFail(String name) {
        fails.merge(name, 1, Integer::sum);
        errors.incrementAndGet();
    }

    public int callsOf(String name) {
        Integer v = calls.get(name);
        return v == null ? 0 : v;
    }

    public int errorsOf(String name) {
        Integer v = fails.get(name);
        return v == null ? 0 : v;
    }

    public long avgOf(String name) {
        Integer n = calls.get(name);
        Long ms = costs.get(name);
        if (n == null || n == 0 || ms == null) return 0;
        return ms / n;
    }

    public Map<String, Integer> callsSnapshot() { return new HashMap<>(calls); }
    public Map<String, Integer> failsSnapshot() { return new HashMap<>(fails); }

    public int totalCalls() {
        int sum = 0;
        for (Integer v : calls.values()) sum += v == null ? 0 : v;
        return sum;
    }

    public int totalErrors() { return errors.get(); }

    public long totalAvg() {
        long ms = 0;
        int n = 0;
        for (Map.Entry<String, Long> e : costs.entrySet()) {
            ms += e.getValue();
            n += callsOf(e.getKey());
        }
        return n == 0 ? 0 : ms / n;
    }

    public void clear() {
        calls.clear();
        costs.clear();
        fails.clear();
        errors.set(0);
    }
}
