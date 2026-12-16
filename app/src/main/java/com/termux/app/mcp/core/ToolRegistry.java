package com.termux.app.mcp.core;
import com.termux.shared.mcp.McpToolSpec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工具注册表：启动时把各 ToolSet 的工具注册进来，提供按名分发。
 *
 * <p>等价于原来 TermuxToolHost 里的 {@code listTools()} + {@code callToolInner()} switch。
 * 迁移完成后 Host 只需：
 * <pre>
 *   registry.list()             -> listTools()
 *   registry.get(name).call()   -> callTool()
 * </pre>
 * </p>
 *
 * <p>横切关注点（停用检查 / 统计 / 危险命令拦截 / 日志）统一由
 * TermuxToolHost.callTool() 与 ToolContext 处理，注册表本身只负责
 * “名字 → 实现”的映射，不带装饰器。</p>
 */
public final class ToolRegistry {

    private final Map<String, Tool> tools = new LinkedHashMap<>();

    /** 注册一个工具；同名后注册覆盖先注册（和原 switch 唯一 case 一致）。 */
    public ToolRegistry register(Tool tool) {
        tools.put(tool.spec().name, tool);
        return this;
    }

    public ToolRegistry registerAll(Iterable<? extends Tool> list) {
        for (Tool t : list) register(t);
        return this;
    }


    /** 列出所有工具声明，顺序与注册顺序一致。 */
    public List<McpToolSpec> list() {
        List<McpToolSpec> out = new ArrayList<>(tools.size());
        for (Tool t : tools.values()) out.add(t.spec());
        // 输出前统一瘦身：schema 要随每次 tools/list 发给客户端，常驻上下文
        return SpecSlim.slimAll(out);
    }

    /** 按 profile 过滤后的工具清单（core 模式隐藏重型分组）。 */
    public List<McpToolSpec> list(Set<String> enabledGroups) {
        if (enabledGroups == null) return list();
        List<McpToolSpec> out = new ArrayList<>();
        for (Tool t : tools.values()) {
            if (enabledGroups.contains(t.group())) out.add(t.spec());
        }
        return SpecSlim.slimAll(out);
    }

    public Tool get(String name) {
        return tools.get(name);
    }

    public boolean has(String name) {
        return tools.containsKey(name);
    }

    public int size() {
        return tools.size();
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(tools.keySet());
    }

}
