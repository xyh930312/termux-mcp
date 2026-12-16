package com.termux.app.mcp.tools.notify;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：NotifySpecs。 */
public final class NotifySpecs {
    private NotifySpecs() {}

    public static final McpToolSpec notify = new McpToolSpec("notify",
            "通知。action=list 读当前通知栏（包名/标题/正文/多久前，需通知使用权）；action=send 发一条（id/title/body）；action=cancel 撤回指定 id。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("list", "send", "cancel")))),
                "id", new Json.Raw(Json.obj("type", "integer", "description", "通知 id，send/cancel 用，默认 1")),
                "title", new Json.Raw(Json.obj("type", "string", "description", "标题")),
                "body", new Json.Raw(Json.obj("type", "string", "description", "正文"))))));

    public static final McpToolSpec media = new McpToolSpec("media",
            "媒体控制。action=play/pause/next/prev/stop/state，作用于当前活跃播放器（网易云、B站等）。需要通知使用权，否则无法读媒体会话。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("state", "play", "pause", "next", "prev", "stop"))))))));
}
