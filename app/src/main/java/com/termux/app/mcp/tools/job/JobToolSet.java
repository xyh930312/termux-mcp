package com.termux.app.mcp.tools.job;
import com.termux.app.mcp.tools.job.JobSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** JobToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class JobToolSet extends ToolSet {
    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public JobToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(JobSpecs.job_list, a -> deps.jobs().listJson()));
        reg.register(make(JobSpecs.job_log, this::jobLog));
        reg.register(make(JobSpecs.job_kill, this::jobKill));
    }

    public String jobLog(Map<String, Object> args) throws McpToolSpec.McpError {
        JobManager.Job job = requireJob(args);
        int offset = (int) Math.max(0, Json.num(args, "offset", 0));
        int max = (int) Math.min(Math.max(1, Json.num(args, "max_bytes", 65536)), 262144);
        return deps.jobs().logJson(job, offset, max);
    }
    public String jobKill(Map<String, Object> args) throws McpToolSpec.McpError {
        JobManager.Job job = requireJob(args);
        boolean ok = deps.jobs().kill(job);
        BridgeLog.detail("job=" + job.id + " · killed=" + ok);
        return Json.obj("job_id", job.id, "killed", ok,
            "exit", job.alive() ? null : job.exit);
    }

    private JobManager.Job requireJob(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "job_id", "");
        JobManager.Job job = deps.jobs().get(id);
        if (job == null) throw new McpToolSpec.McpError(-32602, "没有这个任务: " + id);
        return job;
    }
}
