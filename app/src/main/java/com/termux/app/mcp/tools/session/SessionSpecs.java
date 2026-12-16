package com.termux.app.mcp.tools.session;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：SessionSpecs。 */
public final class SessionSpecs {
    private SessionSpecs() {}

    public static final McpToolSpec session_create = new McpToolSpec("session_create",
            "开一个常驻 shell 会话，里面的 cd/export 会一直生效。返回 session_id。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec session_list = new McpToolSpec("session_list",
            "列出所有会话：id、是否存活、最后使用时间。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec session_write = new McpToolSpec("session_write",
            "往会话里发一条命令，等它跑完并返回这次输出。用：多步操作要继承 cwd/环境变量。不用：一次性命令用 termux_exec；会话不存在先 session_create。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")),
                    "command", new Json.Raw(Json.obj("type", "string")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("session_id", "command"))));

    public static final McpToolSpec session_read = new McpToolSpec("session_read",
            "读会话上一次命令的输出（不重新执行）。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("session_id"))));

    public static final McpToolSpec session_kill = new McpToolSpec("session_kill",
            "结束并删除一个会话。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("session_id"))));

    public static final McpToolSpec session_resize = new McpToolSpec("session_resize",
            "兼容老客户端的空操作：会话不是 PTY，没有尺寸可调。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")),
                    "rows", new Json.Raw(Json.obj("type", "integer")),
                    "cols", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("session_id"))));
}
