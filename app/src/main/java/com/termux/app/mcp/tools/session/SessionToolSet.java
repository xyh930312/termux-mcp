package com.termux.app.mcp.tools.session;
import com.termux.app.mcp.core.Specs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** SessionToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class SessionToolSet extends ToolSet {
    public SessionToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.session_create, a -> sessionCreate()));
        reg.register(make(Specs.session_list, a -> sessionList()));
        reg.register(make(Specs.session_write, this::sessionWrite));
        reg.register(make(Specs.session_read, this::sessionRead));
        reg.register(make(Specs.session_kill, this::sessionKill));
        reg.register(make(Specs.session_resize, this::sessionResize));
    }

    public String sessionCreate() throws McpToolSpec.McpError {
        try {
            ShellSessions.Session s = ShellSessions.get().createSession();
            return Json.obj("session_id", s.id, "cwd", TermuxEnv.pretty(TermuxEnv.HOME));
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "开会话失败: " + e);
        }
    }
    public String sessionList() {
        // 会话自然退出时没人清 ctx.lastOutput，一条就常驻 256K 字符
        try {
            ctx.lastOutput.keySet().retainAll(ShellSessions.get().ids());
        } catch (Throwable ignored) {
        }
        List<Object> items = new ArrayList<>();
        for (String[] row : ShellSessions.get().listSessions()) {
            items.add(new Json.Raw(Json.obj(
                "session_id", row[0],
                "alive", Boolean.parseBoolean(row[1]),
                "last_used_ms_ago", System.currentTimeMillis() - Long.parseLong(row[2]))));
        }
        return Json.obj("sessions", new Json.Raw(items.toString()),
            "count", items.size());
    }
    public String sessionWrite(Map<String, Object> args) throws McpToolSpec.McpError {
        ShellSessions.Session s = requireSession(args);
        String cmd = Json.str(args, "command", "");
        if (cmd.isEmpty()) throw new McpToolSpec.McpError(-32602, "command 不能为空");
        ctx.checkDangerous(cmd);
        long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", ctx.defaultTimeoutMs));
        try {
            ShellSessions.Result r = s.run(cmd, timeout);
            ctx.lastOutput.put(s.id, r.output);
            return Json.obj("session_id", s.id, "exit_code", r.exitCode,
                "output", r.output, "truncated", r.truncated);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "会话执行失败: " + e);
        }
    }
    public String sessionRead(Map<String, Object> args) throws McpToolSpec.McpError {
        ShellSessions.Session s = requireSession(args);
        return Json.obj("session_id", s.id, "alive", s.alive(),
            "output", ctx.lastOutput.getOrDefault(s.id, ""));
    }
    public String sessionKill(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "session_id", "");
        boolean ok = ShellSessions.get().killSession(id);
        if (!ok) throw new McpToolSpec.McpError(-32602, "没有这个会话: " + id);
        ctx.lastOutput.remove(id);
        return Json.obj("killed", id);
    }
    public String sessionResize(Map<String, Object> args) throws McpToolSpec.McpError {
        ShellSessions.Session s = requireSession(args);
        return Json.obj("session_id", s.id, "resized", false,
            "note", "会话不是 PTY，忽略行列参数");
    }

    private ShellSessions.Session requireSession(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "session_id", "");
        ShellSessions.Session sess = ShellSessions.get().session(id);
        if (sess == null) throw new McpToolSpec.McpError(-32602, "没有这个会话: " + id);
        return sess;
    }
}
