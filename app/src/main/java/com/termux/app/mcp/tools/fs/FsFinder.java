package com.termux.app.mcp.tools.fs;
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

final class FsFinder {
    private static final int MAX_FILE = ToolContext.MAX_FILE;
    private final ToolContext ctx;
    FsFinder(ToolContext ctx) { this.ctx = ctx; }

    public String fsFind(Map<String, Object> args) throws McpToolSpec.McpError {
        File root = ctx.requireFile(args, "path");
        if (!root.isDirectory()) {
            throw new McpToolSpec.McpError(-32001, "不是目录: " + TermuxEnv.pretty(root.getPath()), "not_found");
        }
        String pattern = Json.str(args, "pattern", "*");
        final java.nio.file.PathMatcher matcher;
        try {
            matcher = java.nio.file.FileSystems.getDefault().getPathMatcher("glob:" + pattern);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32602, "pattern 不合法: " + e);
        }
        // limit 必须 clamp：limit*5 在大值上会溢出成负数，那样第一次回调就 TERMINATE
        final int maxDepth = (int) Math.max(1, Math.min(Json.num(args, "max_depth", 6), 64));
        final String type = Json.str(args, "type", "any");
        final long minSize = Json.num(args, "min_size", 0);
        final long maxSize = Json.num(args, "max_size", 0);
        final long newerMin = Json.num(args, "newer_than_minutes", Json.num(args, "newer_minutes", 0));
        final long cutoff = newerMin > 0 ? System.currentTimeMillis() - newerMin * 60000L : 0;
        final int limit = (int) Math.max(1, Math.min(Json.num(args, "limit", 100), 1000));
        final List<File> found = new ArrayList<>();
        final boolean[] capped = {false};

        try {
            // FOLLOW_LINKS：/sdcard 本身是软链，不跟进的话整个存储卡只会返回它自己一条
            Files.walkFileTree(root.toPath(),
                java.util.EnumSet.of(java.nio.file.FileVisitOption.FOLLOW_LINKS), maxDepth,
                new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    private java.nio.file.FileVisitResult collect(java.nio.file.Path f,
                        java.nio.file.attribute.BasicFileAttributes a) {
                        // 不能信回调位置：maxDepth 到界时 FileTreeWalker 把目录当文件回 visitFile，
                        // 靠"是 visitFile 所以不是目录"会让边界层目录全被跳过（type=dir 恒空）
                        boolean dir = a != null && a.isDirectory();
                        java.nio.file.Path fn = f.getFileName();
                        if (fn == null) return java.nio.file.FileVisitResult.CONTINUE;
                        if (!matcher.matches(java.nio.file.Paths.get(fn.toString())))
                            return java.nio.file.FileVisitResult.CONTINUE;
                        if ("file".equals(type) && dir) return java.nio.file.FileVisitResult.CONTINUE;
                        if ("dir".equals(type) && !dir) return java.nio.file.FileVisitResult.CONTINUE;
                        if (!dir) {
                            if (minSize > 0 && a.size() < minSize) return java.nio.file.FileVisitResult.CONTINUE;
                            if (maxSize > 0 && a.size() > maxSize) return java.nio.file.FileVisitResult.CONTINUE;
                        }
                        if (cutoff > 0 && a.lastModifiedTime().toMillis() < cutoff)
                            return java.nio.file.FileVisitResult.CONTINUE;
                        // FOLLOW_LINKS 会跟进软链：链接目标可能指向白名单外，逐节点按规范路径校验，
                        // 否则 find 会泄露界外文件的名字/大小/mtime
                        if (!ToolContext.withinRoots(ctx.roots, ToolContext.canonical(f.toString())))
                            return java.nio.file.FileVisitResult.CONTINUE;
                        found.add(f.toFile());
                        if (found.size() >= limit * 5) {
                            capped[0] = true;
                            return java.nio.file.FileVisitResult.TERMINATE;
                        }
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFile(java.nio.file.Path f,
                        java.nio.file.attribute.BasicFileAttributes a) {
                        return collect(f, a);
                    }

                    @Override
                    public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path d,
                        java.nio.file.attribute.BasicFileAttributes a) {
                        // JDK 契约：visitFile 只对非目录回调，目录必须在这里收，否则 type=dir 恒为空
                        if (d.equals(root.toPath())) return java.nio.file.FileVisitResult.CONTINUE;
                        // 软链指向界外目录：连遍历都不要深入（性能 + 避免触碰界外子树）
                        if (!ToolContext.withinRoots(ctx.roots, ToolContext.canonical(d.toString())))
                            return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                        return collect(d, a);
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path f,
                        java.io.IOException e) {
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "遍历失败: " + e);
        }

        found.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        List<Object> items = new ArrayList<>();
        for (File f : found) {
            if (items.size() >= limit) break;
            items.add(new Json.Raw(Json.obj(
                "path", TermuxEnv.pretty(f.getPath()),
                "type", ctx.typeOf(f),
                "size", ctx.lstatSize(f),
                "mtime", f.lastModified())));
        }
        // capped=true 表示"到上限就停了"，matched 只是到停为止的数量，不是全量
        return Json.obj("root", TermuxEnv.pretty(root.getPath()), "pattern", pattern,
            "matched", found.size(), "capped", capped[0], "shown", items.size(),
            "entries", new Json.Raw(items.toString()));
    }

}
