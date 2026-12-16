package com.termux.app.mcp.tools.dev;
import com.termux.app.mcp.core.Specs;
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

    public DevToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.dev_state, a -> Json.obj("result",
            DeviceState.get().state(ctx.context, Json.str(a, "action", "all")))));

        reg.register(make(Specs.dev_set, a -> Json.obj("result",
            DeviceState.get().set(ctx.context, Json.str(a, "action", ""),
                (int) Json.num(a, "value", 50), (int) Json.num(a, "ms", 0),
                Json.str(a, "stream", ""), Json.str(a, "key", ""),
                (int) Json.num(a, "key_value", 0)))));

        reg.register(make(Specs.sensor, a -> {
            String act = Json.str(a, "action", "list");
            if ("read".equals(act)) {
                return Json.obj("result", DeviceState.get().sensorRead(ctx.context,
                    Json.str(a, "name", ""), (int) Json.num(a, "type", 0),
                    (int) Json.num(a, "ms", 1000)));
            }
            return Json.obj("result", DeviceState.get().sensorList(ctx.context));
        }));

        reg.register(make(Specs.clip, a -> Json.obj("result",
            DeviceState.get().clip(ctx.context, Json.str(a, "action", "get"), Json.str(a, "text", "")))));

        reg.register(make(Specs.location, a -> {
            String act = Json.str(a, "action", "last");
            boolean sat = "gnss".equals(act) || "sat".equals(act) || "satellites".equals(act);
            return Json.obj("result", DeviceState.get().location(ctx.context, act,
                Json.str(a, "provider", ""), (int) Json.num(a, "ms", sat ? 3000 : 12000)));
        }));

        reg.register(make(Specs.app_fg, a -> Json.obj("result",
            DeviceState.get().foreground(ctx.context))));
    }

}