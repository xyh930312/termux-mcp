package com.termux.app.mcp.tools.exec;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：ExecSpecs。 */
public final class ExecSpecs {
    private ExecSpecs() {}

    public static final McpToolSpec termux_exec = new McpToolSpec("termux_exec",
            "执行一条命令并返回合并输出（stdout+stderr）。用：一次性命令、要立刻看结果。不用：要保持 cwd 或环境变量请用 session_*；预计超过 60 秒用 exec_bg。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "command", new Json.Raw(Json.obj("type", "string", "description", "要执行的命令")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("command"))));

    public static final McpToolSpec exec_bg = new McpToolSpec("exec_bg",
            "后台执行一条命令，立刻返回 job_id。用：超过 60 秒的活（pkg upgrade、编译、长脚本）。不用：短命令用 termux_exec，省一次 job_log 往返；要交互用 session_*。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "command", new Json.Raw(Json.obj("type", "string")),
                    "name", new Json.Raw(Json.obj("type", "string", "description", "便于识别的名字")))),
                "required", new Json.Raw(Json.arr("command"))));
}
