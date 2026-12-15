package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 通知与媒体（2 个）：都依赖同一份「通知使用权」。
 *
 * <p>实现在 {@link McpNotify}（同时是系统的 NotificationListenerService）。</p>
 */
public final class NotifyTools {

    private final ToolContext ctx;

    public NotifyTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.notify, a -> Json.obj("result",
            McpNotify.notifyAction(ctx.context, Json.str(a, "action", "list"),
                (int) Json.num(a, "id", 1),
                Json.str(a, "title", ""), Json.str(a, "body", "")))));

        reg.register(make(Specs.media, a -> Json.obj("result",
            McpNotify.media(ctx.context, Json.str(a, "action", "state")))));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}