package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.*;

/** PkgTools：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class PkgTools {

    private final ToolContext ctx;
    public PkgTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.pkg_search, this::pkgSearch));
        reg.register(make(Specs.pkg_install, this::pkgInstall));
        reg.register(make(Specs.pkg_remove, this::pkgRemove));
        reg.register(make(Specs.pkg_upgrade, this::pkgUpgrade));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }
    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }

    public String pkgSearch(Map<String, Object> args) throws McpToolSpec.McpError {
        String q = Json.str(args, "query", "").trim();
        if (q.isEmpty()) throw new McpToolSpec.McpError(-32602, "query 不能为空");
        long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", 45000));
        try {
            McpShell.Result r = McpShell.exec("pkg search -- " + ctx.shellArg(q) + " 2>&1", timeout);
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
        return ctx.startPkgJob(cmd.toString(), "install " + String.join(" ", pkgs));
    }
    public String pkgRemove(Map<String, Object> args) throws McpToolSpec.McpError {
        List<String> pkgs = ctx.strList(args, "packages");
        if (pkgs.isEmpty()) throw new McpToolSpec.McpError(-32602, "packages 不能为空");
        StringBuilder cmd = new StringBuilder("pkg uninstall -y");
        for (String s : pkgs) cmd.append(' ').append(ctx.shellArg(s));
        return ctx.startPkgJob(cmd.toString(), "remove " + String.join(" ", pkgs));
    }
    public String pkgUpgrade(Map<String, Object> args) throws McpToolSpec.McpError {
        boolean updateOnly = Json.bool(args, "update_only", false);
        String cmd = updateOnly ? "pkg update -y" : "pkg upgrade -y";
        return ctx.startPkgJob(cmd, updateOnly ? "pkg update" : "pkg upgrade");
    }
}
