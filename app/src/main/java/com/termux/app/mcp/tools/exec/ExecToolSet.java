package com.termux.app.mcp.tools.exec;
import com.termux.app.mcp.tools.session.ShellResult;
import com.termux.app.mcp.tools.exec.ExecSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.tools.job.JobManager;
import com.termux.app.mcp.tools.session.ShellSessions;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** ExecToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class ExecToolSet extends ToolSet {
    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public ExecToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(ExecSpecs.termux_exec, this::exec));
        reg.register(make(ExecSpecs.exec_bg, this::execBg));
    }

    public String exec(Map<String, Object> args) throws McpToolSpec.McpError {
        String cmd = Json.str(args, "command", "");
        if (cmd.isEmpty()) throw new McpToolSpec.McpError(-32602, "command 不能为空");
        ctx.checkDangerous(cmd);
        long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", ctx.defaultTimeoutMs));
        long t0 = System.currentTimeMillis();
        try {
            ShellResult r = deps.sessions().exec(cmd, timeout);
            if (r.exitCode == 124) BridgeLog.detailFail("超时 " + timeout + "ms");
            else BridgeLog.exit(r.exitCode);
            BridgeLog.detail(cmd);
            StringBuilder sb = new StringBuilder();
            if (!r.output.isEmpty()) sb.append(r.output);
            if (!r.output.endsWith("\n") && r.output.length() > 0) sb.append('\n');
            sb.append("[exit ").append(r.exitCode).append(", ").append(timeout).append("ms 上限]");
            if (r.truncated) sb.append(" 输出已截断（上限 256K 字符，要看后面用 offset/limit 分段读）");
            return sb.toString();
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "执行失败: " + e);
        }
    }
    public String execBg(Map<String, Object> args) throws McpToolSpec.McpError {
        String cmd = Json.str(args, "command", "");
        if (cmd.isEmpty()) throw new McpToolSpec.McpError(-32602, "command 不能为空");
        ctx.checkDangerous(cmd);
        String name = Json.str(args, "name", "");
        try {
            JobManager.Job job = deps.jobs().start(cmd, name);
            BridgeLog.detail("job=" + job.id + " · " + cmd);
            return Json.obj("job_id", job.id, "state", "running", "cmd", cmd,
                "tip", "job_log 用 next_offset 增量取输出；job_list 看状态；job_kill 结束");
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "启动失败: " + e);
        }
    }
}
