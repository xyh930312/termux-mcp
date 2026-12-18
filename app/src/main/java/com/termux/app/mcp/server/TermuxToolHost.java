package com.termux.app.mcp.server;

import com.termux.app.mcp.core.Tool;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolStats;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.tools.AllTools;
import com.termux.app.mcp.tools.ToolDependencies;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工具宿主：清单（含停用过滤）、分发（统计 / 失败计数 / 耗时）、roots 默认值。
 *
 * <p>工具实现已全部迁到 {@link ToolRegistry}（由 AllTools 构建）。危险命令拦截、
 * 路径越界、会话与文件参数读取等能力统一在 {@link com.termux.app.mcp.core.ToolContext}，
 * 本类不再持有任何工具实现，也不再做安全判断。</p>
 *
 * <p>依赖由 {@link ToolDependencies} 通过构造参数注入，内部不再访问全局依赖容器，
 * 构造过程也不做 BLE 等硬件初始化副作用。</p>
 */
public final class TermuxToolHost implements McpToolSpec.Host {

    private final Context context;
    private final ToolStats stats;
    private final ToolRegistry registry;

    public TermuxToolHost(Context context, long defaultTimeoutMs, long maxTimeoutMs,
                          boolean allowDangerous, List<String> roots, ToolDependencies deps) {
        if (deps == null) throw new IllegalArgumentException("deps == null");
        this.context = context;
        this.stats = deps.stats();
        this.registry = AllTools.build(context, defaultTimeoutMs, maxTimeoutMs,
            allowDangerous, roots, deps);
    }

    // ------------------------------------------------------------ 清单

    @Override
    public List<McpToolSpec> listTools() {
        List<McpToolSpec> t = new ArrayList<>(registry.list());
        if (context != null) {
            Set<String> off = BridgePrefs.getDisabledTools(context);
            if (!off.isEmpty()) {
                List<McpToolSpec> kept = new ArrayList<>();
                for (McpToolSpec one : t) {
                    if (!off.contains(one.name)) kept.add(one);
                }
                t = kept;
            }
        }
        stats.lastCount = t.size();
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
            stats.record(name, cost);
            Tool tool = registry.get(name);
            if (tool != null && tool.logArgs() && args != null) {
                String path = Json.str(args, "path",
                    Json.str(args, "from", Json.str(args, "src", "")));
                BridgeLog.detail("path=" + path);
            }
            return out;
        } catch (McpToolSpec.McpError e) {
            stats.record(name, System.currentTimeMillis() - t0);
            stats.recordFail(name);
            BridgeLog.detailFail(e.getMessage());
            throw e;
        }
    }

    private String callToolInner(String name, Map<String, Object> args) throws McpToolSpec.McpError {
        if (context != null && BridgePrefs.getDisabledTools(context).contains(name)) {
            throw new McpToolSpec.McpError(-32602, "工具已停用: " + name, "disabled");
        }
        Tool tool = registry.get(name);
        if (tool != null) return tool.call(args);
        throw new McpToolSpec.McpError(-32601, "未知工具: " + name, "unknown_tool");
    }

    /** 三处构造 host 的地方都该用这一份，否则工具清单和实际可访问范围又会不一致。 */
    public static List<String> defaultRoots() {
        List<String> r = new ArrayList<>();
        r.add(TermuxEnv.HOME);
        r.add(TermuxEnv.PREFIX);
        r.add("/data/data/com.termux");
        r.add("/sdcard");
        r.add("/storage/emulated/0");
        r.add("/data/local/tmp");
        return r;
    }
}