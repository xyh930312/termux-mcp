package com.termux.app.mcp.tools.session;
import com.termux.app.mcp.tools.session.SessionSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** SessionToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class SessionToolSet extends ToolSet {
    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public SessionToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(SessionSpecs.session_create, a -> sessionCreate()));
        reg.register(make(SessionSpecs.session_list, a -> sessionList()));
        reg.register(make(SessionSpecs.session_write, this::sessionWrite));
        reg.register(make(SessionSpecs.session_read, this::sessionRead));
        reg.register(make(SessionSpecs.session_kill, this::sessionKill));
        reg.register(make(SessionSpecs.session_resize, this::sessionResize));
    }

    public String sessionCreate() throws McpToolSpec.McpError {
        try {
            ShellSession s = deps.sessions().createSession();
            return Json.obj("session_id", s.id, "cwd", TermuxEnv.pretty(TermuxEnv.HOME));
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "开会话失败: " + e);
        }
    }
    public String sessionList() {
        // 会话自然退出时没人清 ctx.lastOutput，一条就常驻 256K 字符
        try {
            ctx.lastOutput.keySet().retainAll(deps.sessions().ids());
        } catch (Throwable ignored) {
        }
        List<Object> items = new ArrayList<>();
        for (String[] row : deps.sessions().listSessions()) {
            items.add(new Json.Raw(Json.obj(
                "session_id", row[0],
                "alive", Boolean.parseBoolean(row[1]),
                "last_used_ms_ago", System.currentTimeMillis() - Long.parseLong(row[2]))));
        }
        return Json.obj("sessions", new Json.Raw(items.toString()),
            "count", items.size());
    }
    public String sessionWrite(Map<String, Object> args) throws McpToolSpec.McpError {
        ShellSession s = requireSession(args);
        String cmd = Json.str(args, "command", "");
        if (cmd.isEmpty()) throw new McpToolSpec.McpError(-32602, "command 不能为空");
        ctx.checkDangerous(cmd);
        long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", ctx.defaultTimeoutMs));
        try {
            ShellResult r = s.run(cmd, timeout);
            ctx.lastOutput.put(s.id, r.output);
            return Json.obj("session_id", s.id, "exit_code", r.exitCode,
                "output", r.output, "truncated", r.truncated);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "会话执行失败: " + e);
        }
    }
    public String sessionRead(Map<String, Object> args) throws McpToolSpec.McpError {
        ShellSession s = requireSession(args);
        return Json.obj("session_id", s.id, "alive", s.alive(),
            "output", ctx.lastOutput.getOrDefault(s.id, ""));
    }
    public String sessionKill(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "session_id", "");
        boolean ok = deps.sessions().killSession(id);
        if (!ok) throw new McpToolSpec.McpError(-32602, "没有这个会话: " + id);
        ctx.lastOutput.remove(id);
        return Json.obj("killed", id);
    }
    public String sessionResize(Map<String, Object> args) throws McpToolSpec.McpError {
        ShellSession s = requireSession(args);
        return Json.obj("session_id", s.id, "resized", false,
            "note", "会话不是 PTY，忽略行列参数");
    }

    private ShellSession requireSession(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "session_id", "");
        ShellSession sess = deps.sessions().session(id);
        if (sess == null) throw new McpToolSpec.McpError(-32602, "没有这个会话: " + id);
        return sess;
    }
}
