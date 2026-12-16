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

final class FsReadWrite {
    private static final int MAX_FILE = ToolContext.MAX_FILE;
    private final ToolContext ctx;
    FsReadWrite(ToolContext ctx) { this.ctx = ctx; }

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

}
