package com.termux.app.mcp.core;

import android.text.TextUtils;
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
        if (within(roots, canonical(f.getPath()))) return;
        throw new McpToolSpec.McpError(-32001, "路径越界: " + TermuxEnv.pretty(f.getPath())
            + "\n允许的范围: " + TextUtils.join("、", roots), "out_of_root");
    }

    /**
     * 判断规范路径是否落在白名单内。供遍历类工具（fs_find 跟随软链时）逐节点校验，
     * 与 checkRoot 共用同一份判断，避免两处口径不一致。
     */
    static boolean within(List<String> roots, String realPath) {
        if (roots == null || roots.isEmpty()) return true;
        if (realPath == null) return false;
        for (String r : roots) {
            String rr = canonical(r);
            if (realPath.equals(rr) || realPath.startsWith(rr.endsWith("/") ? rr : rr + "/")) return true;
        }
        return false;
    }

    static String canonical(String p) {
        try { return new File(p).getCanonicalPath(); }
        catch (Throwable e) { return new File(p).getAbsolutePath(); }
    }
}
