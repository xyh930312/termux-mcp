package com.termux.app.mcp.tools.dev;
import com.termux.app.mcp.tools.dev.DevSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;


/**
 * 设备自身能力（6 个）：状态、开关、传感器、剪贴板、定位、前台应用。
 *
 * <p>实现全在 {@link DeviceState}，这里只做参数解析与路由。除剪贴板读、亮度写、
 * 前台应用三项受系统限制外，其余不需要运行时授权。</p>
 */
public final class DevToolSet extends ToolSet {

    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public DevToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(DevSpecs.dev_state, a -> Json.obj("result",
            deps.device().state(ctx.context, Json.str(a, "action", "all")))));

        reg.register(make(DevSpecs.dev_set, a -> Json.obj("result",
            deps.device().set(ctx.context, Json.str(a, "action", ""),
                (int) Json.num(a, "value", 50), (int) Json.num(a, "ms", 0),
                Json.str(a, "stream", ""), Json.str(a, "key", ""),
                (int) Json.num(a, "key_value", 0)))));

        reg.register(make(DevSpecs.sensor, a -> {
            String act = Json.str(a, "action", "list");
            if ("read".equals(act)) {
                return Json.obj("result", deps.device().sensorRead(ctx.context,
                    Json.str(a, "name", ""), (int) Json.num(a, "type", 0),
                    (int) Json.num(a, "ms", 1000)));
            }
            return Json.obj("result", deps.device().sensorList(ctx.context));
        }));

        reg.register(make(DevSpecs.clip, a -> Json.obj("result",
            deps.device().clip(ctx.context, Json.str(a, "action", "get"), Json.str(a, "text", "")))));

        reg.register(make(DevSpecs.location, a -> {
            String act = Json.str(a, "action", "last");
            boolean sat = "gnss".equals(act) || "sat".equals(act) || "satellites".equals(act);
            return Json.obj("result", deps.device().location(ctx.context, act,
                Json.str(a, "provider", ""), (int) Json.num(a, "ms", sat ? 3000 : 12000)));
        }));

        reg.register(make(DevSpecs.app_fg, a -> Json.obj("result",
            deps.device().foreground(ctx.context))));
    }

}