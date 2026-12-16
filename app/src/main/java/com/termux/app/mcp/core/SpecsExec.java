package com.termux.app.mcp.core;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明分组：SpecsExec。 */
public final class SpecsExec {
    private SpecsExec() {}

    public static final McpToolSpec termux_exec = new McpToolSpec("termux_exec",
            "执行一条命令并返回合并输出（stdout+stderr）。用：一次性命令、要立刻看结果。不用：要保持 cwd 或环境变量请用 session_*；预计超过 60 秒用 exec_bg。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "command", new Json.Raw(Json.obj("type", "string", "description", "要执行的命令")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("command"))));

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

    public static final McpToolSpec exec_bg = new McpToolSpec("exec_bg",
            "后台执行一条命令，立刻返回 job_id。用：超过 60 秒的活（pkg upgrade、编译、长脚本）。不用：短命令用 termux_exec，省一次 job_log 往返；要交互用 session_*。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "command", new Json.Raw(Json.obj("type", "string")),
                    "name", new Json.Raw(Json.obj("type", "string", "description", "便于识别的名字")))),
                "required", new Json.Raw(Json.arr("command"))));

    public static final McpToolSpec job_list = new McpToolSpec("job_list",
            "列出后台任务：id、名字、状态、退出码、跑多久、产出多少字节。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec job_log = new McpToolSpec("job_log",
            "增量取后台任务输出。offset 用上次返回的 next_offset，避免重复读。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "job_id", new Json.Raw(Json.obj("type", "string")),
                    "offset", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "max_bytes", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("job_id"))));

    public static final McpToolSpec job_kill = new McpToolSpec("job_kill",
            "结束一个后台任务（先 TERM，200ms 后还在就 KILL）。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "job_id", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("job_id"))));

    public static final McpToolSpec pkg_search = new McpToolSpec("pkg_search",
            "在 Termux 仓库里搜包（pkg search），每行是 包名/源、版本、架构；不含包简介。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "query", new Json.Raw(Json.obj("type", "string")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("query"))));

    public static final McpToolSpec pkg_install = new McpToolSpec("pkg_install",
            "装包（pkg install -y），走后台任务，返回 job_id 用 job_log 看进度。不用：只查有没有用 pkg_search；升级已装的用 pkg_upgrade。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "packages", new Json.Raw(Json.obj("type", "array",
                    "items", new Json.Raw(Json.obj("type", "string")))))),
                "required", new Json.Raw(Json.arr("packages"))));

    public static final McpToolSpec pkg_remove = new McpToolSpec("pkg_remove",
            "卸包（pkg uninstall -y），后台任务。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "packages", new Json.Raw(Json.obj("type", "array",
                    "items", new Json.Raw(Json.obj("type", "string")))))),
                "required", new Json.Raw(Json.arr("packages"))));

    public static final McpToolSpec pkg_upgrade = new McpToolSpec("pkg_upgrade",
            "升级已装的包（pkg upgrade -y）；update_only=true 只刷新索引。后台任务。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "update_only", new Json.Raw(Json.obj("type", "boolean"))))));
}
