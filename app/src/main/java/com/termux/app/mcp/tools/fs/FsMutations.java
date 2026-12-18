package com.termux.app.mcp.tools.fs;
import java.io.IOException;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

final class FsMutations {
    private static final int MAX_FILE = ToolContext.MAX_FILE;
    private final ToolContext ctx;
    FsMutations(ToolContext ctx) { this.ctx = ctx; }

    public String fsDelete(Map<String, Object> args) throws McpToolSpec.McpError {
        File f = ctx.requireFile(args, "path");
        boolean recursive = Json.bool(args, "recursive", false);
        if (!f.exists() && !Files.isSymbolicLink(f.toPath())) {
            throw new McpToolSpec.McpError(-32001, "路径不存在: " + TermuxEnv.pretty(f.getPath()), "not_found");
        }
        boolean ok;
        if (Files.isSymbolicLink(f.toPath())) {
            ok = f.delete();
        } else if (f.isDirectory()) {
            if (!recursive) {
                String[] kids = f.list();
                if (kids != null && kids.length > 0) {
                    throw new McpToolSpec.McpError(-32602,
                        "目录非空，递归删除请传 recursive=true: " + TermuxEnv.pretty(f.getPath()));
                }
            }
            ok = recursive ? ctx.deleteTree(f) : f.delete();
        } else {
            ok = f.delete();
        }
        if (!ok) throw new McpToolSpec.McpError(-32001, "删除失败: " + TermuxEnv.pretty(f.getPath()));
        return Json.obj("deleted", TermuxEnv.pretty(f.getPath()), "recursive", recursive);
    }

    public String fsMove(Map<String, Object> args) throws McpToolSpec.McpError {
        File from = ctx.requireFile(args, "from");
        File to = ctx.requireFile(args, "to");
        boolean overwrite = Json.bool(args, "overwrite", false);
        if (!from.exists() && !Files.isSymbolicLink(from.toPath())) {
            throw new McpToolSpec.McpError(-32001, "源不存在: " + TermuxEnv.pretty(from.getPath()), "not_found");
        }
        if (to.exists() && !overwrite) {
            throw new McpToolSpec.McpError(-32602,
                "目标已存在，覆盖请传 overwrite=true: " + TermuxEnv.pretty(to.getPath()));
        }
        // 白名单只判"在范围内"，不判"是不是根节点"：to=/sdcard + overwrite 会把整个存储卡 deleteTree 掉
        if (overwrite && to.exists()) {
            String cp = ctx.canonical(to.getPath());
            for (String r : ctx.roots) {
                if (cp.equals(ctx.canonical(r))) {
                    throw new McpToolSpec.McpError(-32602,
                        "不能用覆盖方式指向白名单根目录（会递归删除整棵树）: " + TermuxEnv.pretty(to.getPath()));
                }
            }
        }
        try {
            if (overwrite && to.exists() && !Files.isSymbolicLink(to.toPath())) ctx.deleteTree(to);
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "移动失败: " + e);
        }
        return Json.obj("from", TermuxEnv.pretty(from.getPath()), "to", TermuxEnv.pretty(to.getPath()));
    }

    public String fsMkdir(Map<String, Object> args) throws McpToolSpec.McpError {
        File dir = ctx.requireFile(args, "path");
        boolean parents = Json.bool(args, "parents", true);
        if (dir.isDirectory()) return Json.obj("path", TermuxEnv.pretty(dir.getPath()), "created", false);
        boolean ok = parents ? dir.mkdirs() : dir.mkdir();
        if (!ok) throw new McpToolSpec.McpError(-32001, "建目录失败: " + TermuxEnv.pretty(dir.getPath()));
        return Json.obj("path", TermuxEnv.pretty(dir.getPath()), "created", true);
    }


    public String fsCopy(Map<String, Object> args) throws McpToolSpec.McpError {
        File from = ctx.requireFile(args, "from");
        File to = ctx.requireFile(args, "to");
        boolean overwrite = Json.bool(args, "overwrite", false);
        if (!from.exists() && !Files.isSymbolicLink(from.toPath())) {
            throw new McpToolSpec.McpError(-32001, "源不存在: " + TermuxEnv.pretty(from.getPath()), "not_found");
        }
        if (to.exists() && !overwrite) {
            throw new McpToolSpec.McpError(-32602,
                "目标已存在，覆盖请传 overwrite=true: " + TermuxEnv.pretty(to.getPath()));
        }
        // 目标位于源内部时，walkFileTree 会边遍历边写，无限套娃直到写满盘
        try {
            String srcPath = ctx.canonical(from.getPath());
            String dstPath = ctx.canonical(to.getPath());
            if (dstPath.equals(srcPath) || dstPath.startsWith(srcPath + "/")) {
                throw new McpToolSpec.McpError(-32602,
                    "目标不能是源自身或其子目录: " + TermuxEnv.pretty(to.getPath()));
            }
        } catch (McpToolSpec.McpError e) {
            throw e;
        } catch (Throwable ignored) {
        }
        try {
            boolean dir = from.isDirectory() && !Files.isSymbolicLink(from.toPath());
            if (dir) {
                ctx.copyTree(from.toPath(), to.toPath(), overwrite);
            } else {
                File parent = to.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("建不了父目录: " + parent);
                }
                Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "复制失败: " + e);
        }
        return Json.obj("from", TermuxEnv.pretty(from.getPath()),
            "to", TermuxEnv.pretty(to.getPath()),
            "bytes", to.isFile() ? to.length() : -1);
    }
}
