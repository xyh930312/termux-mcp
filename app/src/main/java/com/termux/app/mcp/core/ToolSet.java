package com.termux.app.mcp.core;

import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 工具集抽象基类：统一 make() 与参数解析入口。
 *
 * <p>每个领域工具集只需实现 {@link #register(ToolRegistry)}，把
 * {@code make(spec, this::method)} 的结果注册进注册表即可。make 负责把
 * 一个 spec + 处理函数包成 {@link Tool}，分组名沿用 {@link Tool#group()}
 * 的默认规则（取工具名下划线前缀），因此各工具集不再需要重复这段样板。</p>
 *
 * <p>参数解析统一走 {@code com.termux.shared.mcp.Json} 的 str/num/bool/list 系列，
 * ctx 里保存 Host 注入的运行时依赖（Context、超时、roots 等）。</p>
 */
public abstract class ToolSet {

    /** Host 注入的共享依赖。 */
    protected final ToolContext ctx;

    protected ToolSet(ToolContext ctx) {
        this.ctx = ctx;
    }

    /** 工具处理函数：接收参数 map，返回给模型的文本；失败抛 McpError。 */
    @FunctionalInterface
    protected interface Call {
        String run(Map<String, Object> args) throws McpToolSpec.McpError;
    }

    /**
     * 把一个 spec 与处理函数包装成可注册的工具。
     * 子类可覆写以注入横切逻辑（如 web 组的多窗口 select/checkpoint）。
     */
    protected Tool make(final McpToolSpec spec, final Call call) {
        return make(spec, call, false);
    }

    /** 允许工具集声明该工具需要在成功调用后记录路径参数。 */
    protected Tool make(final McpToolSpec spec, final Call call, final boolean logArgs) {
        return new Tool() {
            @Override public McpToolSpec spec() { return spec; }
            @Override public boolean logArgs() { return logArgs; }
            @Override public String call(Map<String, Object> args) throws McpToolSpec.McpError {
                return call.run(args);
            }
        };
    }

    /** 由子类实现：把本领域的工具注册进注册表。 */
    public abstract void register(ToolRegistry reg);
}
