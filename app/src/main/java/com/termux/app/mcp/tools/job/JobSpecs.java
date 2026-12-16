package com.termux.app.mcp.tools.job;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：JobSpecs。 */
public final class JobSpecs {
    private JobSpecs() {}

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
}
