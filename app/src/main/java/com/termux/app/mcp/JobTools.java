package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** JobTools：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class JobTools {

    private final ToolContext ctx;
    public JobTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.job_list, a -> McpJobs.listJson()));
        reg.register(make(Specs.job_log, this::jobLog));
        reg.register(make(Specs.job_kill, this::jobKill));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }
    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }

    public String jobLog(Map<String, Object> args) throws McpToolSpec.McpError {
        McpJobs.Job job = ctx.requireJob(args);
        int offset = (int) Math.max(0, Json.num(args, "offset", 0));
        int max = (int) Math.min(Math.max(1, Json.num(args, "max_bytes", 65536)), 262144);
        return McpJobs.logJson(job, offset, max);
    }
    public String jobKill(Map<String, Object> args) throws McpToolSpec.McpError {
        McpJobs.Job job = ctx.requireJob(args);
        boolean ok = McpJobs.kill(job);
        BridgeLog.detail("job=" + job.id + " · killed=" + ok);
        return Json.obj("job_id", job.id, "killed", ok,
            "exit", job.alive() ? null : job.exit);
    }
}
