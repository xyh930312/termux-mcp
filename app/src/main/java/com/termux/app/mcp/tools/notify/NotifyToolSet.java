package com.termux.app.mcp.tools.notify;
import com.termux.app.mcp.tools.notify.NotifySpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;


/**
 * 通知与媒体（2 个）：都依赖同一份「通知使用权」。
 *
 * <p>实现在 {@link NotifyService}（同时是系统的 NotificationListenerService）。</p>
 */
public final class NotifyToolSet extends ToolSet {

    public NotifyToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(NotifySpecs.notify, a -> Json.obj("result",
            NotifyService.notifyAction(ctx.context, Json.str(a, "action", "list"),
                (int) Json.num(a, "id", 1),
                Json.str(a, "title", ""), Json.str(a, "body", "")))));

        reg.register(make(NotifySpecs.media, a -> Json.obj("result",
            MediaControl.control(ctx.context, Json.str(a, "action", "state")))));
    }

}