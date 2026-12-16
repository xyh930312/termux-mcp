package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 设备自身能力（6 个）：状态、开关、传感器、剪贴板、定位、前台应用。
 *
 * <p>实现全在 {@link McpDev}，这里只做参数解析与路由。除剪贴板读、亮度写、
 * 前台应用三项受系统限制外，其余不需要运行时授权。</p>
 */
public final class DevTools {

    private final ToolContext ctx;

    public DevTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.dev_state, a -> Json.obj("result",
            McpDev.state(ctx.context, Json.str(a, "action", "all")))));

        reg.register(make(Specs.dev_set, a -> Json.obj("result",
            McpDev.set(ctx.context, Json.str(a, "action", ""),
                (int) Json.num(a, "value", 50), (int) Json.num(a, "ms", 0),
                Json.str(a, "stream", ""), Json.str(a, "key", ""),
                (int) Json.num(a, "key_value", 0)))));

        reg.register(make(Specs.sensor, a -> {
            String act = Json.str(a, "action", "list");
            if ("read".equals(act)) {
                return Json.obj("result", McpDev.sensorRead(ctx.context,
                    Json.str(a, "name", ""), (int) Json.num(a, "type", 0),
                    (int) Json.num(a, "ms", 1000)));
            }
            return Json.obj("result", McpDev.sensorList(ctx.context));
        }));

        reg.register(make(Specs.clip, a -> Json.obj("result",
            McpDev.clip(ctx.context, Json.str(a, "action", "get"), Json.str(a, "text", "")))));

        reg.register(make(Specs.location, a -> {
            String act = Json.str(a, "action", "last");
            boolean sat = "gnss".equals(act) || "sat".equals(act) || "satellites".equals(act);
            return Json.obj("result", McpDev.location(ctx.context, act,
                Json.str(a, "provider", ""), (int) Json.num(a, "ms", sat ? 3000 : 12000)));
        }));

        reg.register(make(Specs.app_fg, a -> Json.obj("result",
            McpDev.foreground(ctx.context))));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}