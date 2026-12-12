package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** ExecTools：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class ExecTools {

    private final ToolContext ctx;
    public ExecTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.termux_exec, this::exec));
        reg.register(make(Specs.exec_bg, this::execBg));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }
    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }

    public String exec(Map<String, Object> args) throws McpToolSpec.McpError {
        String cmd = Json.str(args, "command", "");
        if (cmd.isEmpty()) throw new McpToolSpec.McpError(-32602, "command 不能为空");
        ctx.checkDangerous(cmd);
        long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", ctx.defaultTimeoutMs));
        long t0 = System.currentTimeMillis();
        try {
            McpShell.Result r = McpShell.exec(cmd, timeout);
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
            McpJobs.Job job = McpJobs.start(cmd, name);
            BridgeLog.detail("job=" + job.id + " · " + cmd);
            return Json.obj("job_id", job.id, "state", "running", "cmd", cmd,
                "tip", "job_log 用 next_offset 增量取输出；job_list 看状态；job_kill 结束");
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "启动失败: " + e);
        }
    }
}
