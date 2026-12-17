package com.termux.app.mcp.tools.pkg;
import com.termux.app.mcp.tools.session.ShellResult;
import com.termux.app.mcp.tools.pkg.PkgSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.tools.job.JobManager;
import com.termux.app.mcp.tools.session.ShellSessions;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** PkgToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class PkgToolSet extends ToolSet {
    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public PkgToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(PkgSpecs.pkg_search, this::pkgSearch));
        reg.register(make(PkgSpecs.pkg_install, this::pkgInstall));
        reg.register(make(PkgSpecs.pkg_remove, this::pkgRemove));
        reg.register(make(PkgSpecs.pkg_upgrade, this::pkgUpgrade));
    }

    public String pkgSearch(Map<String, Object> args) throws McpToolSpec.McpError {
        String q = Json.str(args, "query", "").trim();
        if (q.isEmpty()) throw new McpToolSpec.McpError(-32602, "query 不能为空");
        long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", 45000));
        try {
            ShellResult r = deps.sessions().exec("pkg search -- " + ctx.shellArg(q) + " 2>&1", timeout);
            BridgeLog.detail("query=" + q + " · exit=" + r.exitCode);
            // pkg 会先刷镜像、打 apt 警告，只留 "包名/源 版本 架构" 这种行
            StringBuilder out = new StringBuilder();
            int hits = 0;
            for (String line : r.output.split("\n")) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                if (!t.matches("^[^ /]+/[^ ]+\\s+\\S+(\\s+\\S+)?.*")) continue;
                if (out.length() > 0) out.append('\n');
                out.append(t);
                hits++;
                if (hits >= 60) break;
            }
            if (hits == 0) {
                String raw = r.output.trim();
                return raw.isEmpty() ? "(没有匹配 " + q + " 的包)" : ("(没解析出包，原始输出)\n" + ctx.tail(raw, 800));
            }
            return out.toString();
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "搜索失败: " + e);
        }
    }
    public String pkgInstall(Map<String, Object> args) throws McpToolSpec.McpError {
        List<String> pkgs = ctx.strList(args, "packages");
        if (pkgs.isEmpty()) throw new McpToolSpec.McpError(-32602, "packages 不能为空");
        StringBuilder cmd = new StringBuilder("pkg install -y");
        for (String s : pkgs) cmd.append(' ').append(ctx.shellArg(s));
        return startPkgJob(cmd.toString(), "install " + String.join(" ", pkgs));
    }
    public String pkgRemove(Map<String, Object> args) throws McpToolSpec.McpError {
        List<String> pkgs = ctx.strList(args, "packages");
        if (pkgs.isEmpty()) throw new McpToolSpec.McpError(-32602, "packages 不能为空");
        StringBuilder cmd = new StringBuilder("pkg uninstall -y");
        for (String s : pkgs) cmd.append(' ').append(ctx.shellArg(s));
        return startPkgJob(cmd.toString(), "remove " + String.join(" ", pkgs));
    }
    public String pkgUpgrade(Map<String, Object> args) throws McpToolSpec.McpError {
        boolean updateOnly = Json.bool(args, "update_only", false);
        String cmd = updateOnly ? "pkg update -y" : "pkg upgrade -y";
        return startPkgJob(cmd, updateOnly ? "pkg update" : "pkg upgrade");
    }

    private String startPkgJob(String cmd, String label) throws McpToolSpec.McpError {
        try {
            String full = "export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none; "
                + "APT_OPTS='-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold'; "
                + cmd + " $APT_OPTS 2>&1";
            JobManager.Job job = deps.jobs().start(full, label);
            BridgeLog.detail("job=" + job.id + " · " + label);
            return Json.obj("job_id", job.id, "state", "running", "task", label,
                "tip", "可能要几分钟，用 job_log 带 next_offset 增量看进度");
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "启动失败: " + e);
        }
    }
}
