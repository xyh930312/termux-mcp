package com.termux.app.mcp.core;

import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.File;
import java.util.List;
import java.util.Map;

/** 工具路径解析与根目录越界校验。 */
final class PathGuard {
    private PathGuard() {}

    static File requireFile(List<String> roots, Map<String, Object> args, String key) throws McpToolSpec.McpError {
        String path = Json.str(args, key, "");
        if (path.isEmpty()) throw new McpToolSpec.McpError(-32602, key + " 不能为空");
        if (path.equals("~")) path = TermuxEnv.HOME;
        else if (path.startsWith("~/")) path = TermuxEnv.HOME + path.substring(1);
        else if (!path.startsWith("/")) path = TermuxEnv.HOME + "/" + path;
        File f = new File(path);
        checkRoot(roots, f);
        return f;
    }

    static void checkRoot(List<String> roots, File f) throws McpToolSpec.McpError {
        if (roots == null || roots.isEmpty()) return;
        String real = canonical(f.getPath());
        for (String r : roots) {
            String rr = canonical(r);
            if (real.equals(rr) || real.startsWith(rr.endsWith("/") ? rr : rr + "/")) return;
        }
        throw new McpToolSpec.McpError(-32001, "路径越界: " + TermuxEnv.pretty(f.getPath())
            + "\n允许的范围: " + android.text.TextUtils.join("、", roots), "out_of_root");
    }

    static String canonical(String p) {
        try { return new File(p).getCanonicalPath(); }
        catch (Throwable e) { return new File(p).getAbsolutePath(); }
    }
}
