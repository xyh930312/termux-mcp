package com.termux.app.mcp;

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

/** 文件类工具集（9 个）。方法体由代码生成器从 TermuxToolHost 逐字提取。 */
public final class FsTools {

    public static final String GROUP = "fs";
    private static final int MAX_FILE = ToolContext.MAX_FILE;

    private final ToolContext ctx;

    public FsTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.fs_read, this::fsRead));
        reg.register(make(Specs.fs_write, this::fsWrite));
        reg.register(make(Specs.fs_list, this::fsList));
        reg.register(make(Specs.fs_stat, this::fsStat));
        reg.register(make(Specs.fs_delete, this::fsDelete));
        reg.register(make(Specs.fs_move, this::fsMove));
        reg.register(make(Specs.fs_mkdir, this::fsMkdir));
        reg.register(make(Specs.fs_find, this::fsFind));
        reg.register(make(Specs.fs_copy, this::fsCopy));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> args) throws McpToolSpec.McpError {
                return call.run(args);
            }
            public String group() { return GROUP; }
        };
    }

    @FunctionalInterface
    interface Call { String run(Map<String,Object> args) throws McpToolSpec.McpError; }

    public String fsRead(Map<String, Object> args) throws McpToolSpec.McpError {
        File f = ctx.requireFile(args, "path");
        if (!f.exists()) throw new McpToolSpec.McpError(-32001, "文件不存在: " + TermuxEnv.pretty(f.getPath()), "not_found");
        if (!f.isFile()) throw new McpToolSpec.McpError(-32001, "不是普通文件: " + TermuxEnv.pretty(f.getPath()), "not_found");

        String mode = Json.str(args, "mode", "auto");
        long offset = Json.num(args, "offset", 0);
        long limit = Json.num(args, "limit", MAX_FILE);

        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = raf.length();
            long start = Math.min(Math.max(offset, 0), len);
            int want = (int) Math.min(Math.max(limit, 1), MAX_FILE);
            raf.seek(start);
            byte[] buf = new byte[(int) Math.min(want, len - start)];
            raf.readFully(buf);

            if ("base64".equals(mode)) {
                return Json.obj("path", TermuxEnv.pretty(f.getPath()), "mode", "base64",
                    "size", len, "offset", start, "content", Base64.getEncoder().encodeToString(buf));
            }
            // 按字节切片后整体解码会把跨边界的中文字符切成 U+FFFD，这里解码完把不完整尾巴裁掉
            String text = ctx.decodeUtf8(buf);
            boolean cutChar = text.endsWith("\uFFFD");
            while (text.endsWith("\uFFFD")) text = text.substring(0, text.length() - 1);
            boolean binary = "auto".equals(mode) && text.indexOf('\u0000') >= 0;
            if (binary) {
                return Json.obj("path", TermuxEnv.pretty(f.getPath()), "mode", "base64",
                    "size", len, "offset", start, "content", Base64.getEncoder().encodeToString(buf));
            }
            return Json.obj("path", TermuxEnv.pretty(f.getPath()), "mode", "text",
                "size", len, "offset", start, "cut_char", cutChar, "content", text);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "读失败: " + e);
        }
    }

    public String fsWrite(Map<String, Object> args) throws McpToolSpec.McpError {
        File f = ctx.requireFile(args, "path");
        String b64 = Json.str(args, "content_base64", "");
        String text = Json.str(args, "content", "");
        boolean append = Json.bool(args, "append", false);
        byte[] data;
        if (!b64.isEmpty()) {
            try {
                data = Base64.getDecoder().decode(b64);
            } catch (IllegalArgumentException e) {
                throw new McpToolSpec.McpError(-32602, "content_base64 不是合法 base64");
            }
        } else {
            data = text.getBytes(StandardCharsets.UTF_8);
        }
        File parent = f.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new McpToolSpec.McpError(-32001, "无法创建父目录: " + TermuxEnv.pretty(parent.getPath()));
        }
        try (FileOutputStream out = new FileOutputStream(f, append)) {
            out.write(data);
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "写失败: " + e);
        }
        return Json.obj("path", TermuxEnv.pretty(f.getPath()), "bytes", data.length,
            "mode", b64.isEmpty() ? "text" : "base64", "append", append);
    }

    public String fsList(Map<String, Object> args) throws McpToolSpec.McpError {
        File dir = ctx.requireFile(args, "path");
        if (!dir.exists()) {
            throw new McpToolSpec.McpError(-32001, "目录不存在: " + TermuxEnv.pretty(dir.getPath()), "not_found");
        }
        // 以前这里还要求 !isSymbolicLink，结果 /sdcard（指向 /storage/emulated/0）被判成"不是目录"。
        // 软链安全性由 checkRoot 按规范路径把关，不该在这一层拦。
        if (!dir.isDirectory()) {
            throw new McpToolSpec.McpError(-32001, "不是目录: " + TermuxEnv.pretty(dir.getPath()), "not_found");
        }
        if (!dir.canRead()) {
            throw new McpToolSpec.McpError(-32001, "没有读取权限: " + TermuxEnv.pretty(dir.getPath()), "permission_denied");
        }

        int limit = (int) Math.max(1, Json.num(args, "limit", 200));
        File[] children = dir.listFiles();
        if (children == null) children = new File[0];
        Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        List<Object> items = new ArrayList<>();
        int shown = 0;
        for (File c : children) {
            if (shown++ >= limit) break;
            items.add(new Json.Raw(Json.obj(
                "name", c.getName(),
                "type", ctx.typeOf(c),
                "size", ctx.lstatSize(c),
                "link", Files.isSymbolicLink(c.toPath()))));
        }
        return Json.obj("path", TermuxEnv.pretty(dir.getPath()),
            "count", children.length, "shown", items.size(),
            "entries", new Json.Raw(items.toString()));
    }

    public String fsStat(Map<String, Object> args) throws McpToolSpec.McpError {
        File f = ctx.requireFile(args, "path");
        if (!f.exists() && !Files.isSymbolicLink(f.toPath())) {
            throw new McpToolSpec.McpError(-32001, "路径不存在: " + TermuxEnv.pretty(f.getPath()), "not_found");
        }
        String perms = "";
        try {
            perms = Files.getAttribute(f.toPath(), "unix:mode",
                java.nio.file.LinkOption.NOFOLLOW_LINKS).toString();
            // 0777 会把 setuid/setgid/sticky 一起抹掉，suid 二进制会被显示成普通可执行
            perms = "0" + Integer.toOctalString(Integer.parseInt(perms) & 07777);
        } catch (Throwable ignored) {
        }
        return Json.obj("path", TermuxEnv.pretty(f.getPath()), "type", ctx.typeOf(f),
            "size", ctx.lstatSize(f), "mtime", f.lastModified(),
            "readable", f.canRead(), "writable", f.canWrite(), "executable", f.canExecute(),
            "mode", perms);
    }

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
        final long newerMin = Json.num(args, "newer_minutes", 0);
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
                    throw new java.io.IOException("建不了父目录: " + parent);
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
