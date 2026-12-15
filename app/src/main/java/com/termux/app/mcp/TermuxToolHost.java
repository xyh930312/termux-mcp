package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具宿主：清单（含停用过滤）、分发（统计 / 失败计数 / 耗时）、roots 默认值。
 *
 * <p>工具实现已全部迁到 {@link ToolRegistry}（由 AllTools 构建）。危险命令拦截、
 * 路径越界、会话与文件参数读取等能力统一在 {@link ToolContext}，本类不再持有
 * 任何工具实现，也不再做安全判断。</p>
 */
public final class TermuxToolHost implements McpToolSpec.Host {

    private final Context context;

    /** 最近一次 listTools() 的数量，服务页的 TOOLS 读数直接读它。 */
    public static volatile int LAST_COUNT = 0;

    // 每个工具自己的调用次数与累计耗时，工具页那三块统计和详情页都读这里
    private static final java.util.Map<String, Integer> CALLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Long> COSTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Integer> FAILS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger ERRORS = new java.util.concurrent.atomic.AtomicInteger();

    public static int callsOf(String name) {
        Integer v = CALLS.get(name);
        return v == null ? 0 : v;
    }

    /** 单个工具的失败次数（与 callsOf 同源，详情页成功率用）。 */
    public static int errorsOf(String name) {
        Integer v = FAILS.get(name);
        return v == null ? 0 : v;
    }

    public static long avgOf(String name) {
        Integer n = CALLS.get(name);
        Long ms = COSTS.get(name);
        if (n == null || n == 0 || ms == null) return 0;
        return ms / n;
    }

    /** 各工具调用次数快照，供统计页排行用（不依赖是否拿到了工具清单）。 */
    public static java.util.Map<String, Integer> callsSnapshot() {
        return new java.util.HashMap<String, Integer>(CALLS);
    }

    /** 各工具失败次数快照：错误分布与 CALLS/SUCCESS 同源，不再从日志环里数。 */
    public static java.util.Map<String, Integer> failsSnapshot() {
        return new java.util.HashMap<String, Integer>(FAILS);
    }

    public static int totalCalls() {
        int sum = 0;
        for (Integer v : CALLS.values()) sum += v == null ? 0 : v;
        return sum;
    }

    /** 累计失败的工具调用数（与 totalCalls 同源，不受日志环形缓冲影响）。 */
    public static int totalErrors() {
        return ERRORS.get();
    }

    /**
     * 清空"本次运行"的计数。{@link StatsStore} 里跨重启的历史累计不动——
     * 日志页的「清空」要能真的把眼前这些数清掉，否则按了没反应像坏了。
     */
    public static void clearStats() {
        CALLS.clear();
        COSTS.clear();
        FAILS.clear();
        ERRORS.set(0);
    }

    public static long totalAvg() {
        long ms = 0;
        int n = 0;
        for (java.util.Map.Entry<String, Long> e : COSTS.entrySet()) {
            ms += e.getValue();
            n += callsOf(e.getKey());
        }
        return n == 0 ? 0 : ms / n;
    }

    private static void recordStat(String name, long ms) {
        CALLS.merge(name, 1, Integer::sum);
        COSTS.merge(name, ms, Long::sum);
    }

    public TermuxToolHost(Context context, long defaultTimeoutMs, long maxTimeoutMs,
                          boolean allowDangerous, List<String> roots) {
        this.context = context;
        McpBle.init(context);
        this.registry = AllTools.build(context, defaultTimeoutMs, maxTimeoutMs, allowDangerous, roots);
    }

    private final ToolRegistry registry;

    // ------------------------------------------------------------ 清单

    @Override
    public List<McpToolSpec> listTools() {
        List<McpToolSpec> t = new ArrayList<>(registry.list());
        if (context != null) {
            java.util.Set<String> off = McpPrefs.getDisabledTools(context);
            if (!off.isEmpty()) {
                List<McpToolSpec> kept = new ArrayList<>();
                for (McpToolSpec one : t) {
                    if (!off.contains(one.name)) kept.add(one);
                }
                t = kept;
            }
        }
        LAST_COUNT = t.size();
        return t;
    }

    @Override
    public String[] recentCalls() {
        return com.termux.shared.mcp.HttpMcpServer.RecentCalls.snapshot();
    }

    // ------------------------------------------------------------ 分发

    @Override
    public String callTool(String name, Map<String, Object> args) throws McpToolSpec.McpError {
        long t0 = System.currentTimeMillis();
        try {
            String out = callToolInner(name, args);
            long cost = System.currentTimeMillis() - t0;
            recordStat(name, cost);
            if (name.startsWith("fs_") && args != null) {
                String path = Json.str(args, "path", Json.str(args, "from", ""));
                BridgeLog.detail("path=" + path);
            }
            return out;
        } catch (McpToolSpec.McpError e) {
            recordStat(name, System.currentTimeMillis() - t0);
            ERRORS.incrementAndGet();
            FAILS.merge(name, 1, Integer::sum);
            BridgeLog.detailFail(e.getMessage());
            throw e;
        }
    }

    private String callToolInner(String name, Map<String, Object> args) throws McpToolSpec.McpError {
        if (context != null && McpPrefs.getDisabledTools(context).contains(name)) {
            throw new McpToolSpec.McpError(-32602, "工具已停用: " + name, "disabled");
        }
        Tool tool = registry.get(name);
        if (tool != null) return tool.call(args);
        throw new McpToolSpec.McpError(-32601, "未知工具: " + name, "unknown_tool");
    }

    /** 三处构造 host 的地方都该用这一份，否则工具清单和实际可访问范围又会不一致。 */
    public static java.util.List<String> defaultRoots() {
        java.util.List<String> r = new java.util.ArrayList<String>();
        r.add(TermuxEnv.HOME);
        r.add(TermuxEnv.PREFIX);
        r.add("/data/data/com.termux");
        r.add("/sdcard");
        r.add("/storage/emulated/0");
        r.add("/data/local/tmp");
        return r;
    }
}