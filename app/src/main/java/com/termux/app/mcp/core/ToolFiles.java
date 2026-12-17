package com.termux.app.mcp.core;

import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.shared.mcp.Json;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 文件与网络辅助函数：解码、类型、删除、打包、探测等。 */
final class ToolFiles {
    private ToolFiles() {}

    static String decodeUtf8(byte[] buf) {
        try {
            java.nio.charset.CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE);
            java.nio.CharBuffer cb = java.nio.CharBuffer.allocate(buf.length + 16);
            dec.decode(java.nio.ByteBuffer.wrap(buf), cb, true);
            dec.flush(cb);
            cb.flip();
            return cb.toString();
        } catch (Throwable e) {
            return new String(buf, StandardCharsets.UTF_8);
        }
    }

    static String typeOf(File f) {
        if (Files.isSymbolicLink(f.toPath())) return "link";
        if (f.isDirectory()) return "dir";
        if (f.isFile()) return "file";
        return "other";
    }

    static long lstatSize(File f) {
        try {
            Object v = Files.getAttribute(f.toPath(), "unix:size", java.nio.file.LinkOption.NOFOLLOW_LINKS);
            return ((Number) v).longValue();
        } catch (Throwable e) {
            return f.length();
        }
    }

    static boolean deleteTree(File f) {
        if (Files.isSymbolicLink(f.toPath())) return f.delete();
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        return f.delete();
    }

    static String shellArg(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    static List<String> strList(Map<String, Object> args, String key) {
        List<String> out = new ArrayList<>();
        Object v = args == null ? null : args.get(key);
        if (v == null) return out;
        if (v instanceof List) {
            for (Object o : (List<?>) v) {
                if (o == null) continue;
                String x = String.valueOf(o).trim();
                if (!x.isEmpty()) out.add(x);
            }
        } else {
            for (String x : String.valueOf(v).split("[\\s,]+")) {
                if (!x.trim().isEmpty()) out.add(x.trim());
            }
        }
        return out;
    }

    static String probeOne(String url, long timeoutMs) {
        long t0 = System.currentTimeMillis();
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout((int) Math.min(timeoutMs, 60000));
            c.setReadTimeout((int) Math.min(timeoutMs, 60000));
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", "termux-mcp");
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            return Json.obj("url", url, "status", code, "ms", System.currentTimeMillis() - t0,
                "redirect", loc == null ? "" : loc, "ok", code >= 200 && code < 400);
        } catch (Throwable e) {
            return Json.obj("url", url, "status", 0, "ms", System.currentTimeMillis() - t0,
                "error", String.valueOf(e), "ok", false);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static void zipTree(File src, File out, java.util.List<String> roots) throws Exception {
        final java.nio.file.Path base = src.isDirectory()
            ? src.toPath() : src.toPath().getParent();
        try (java.util.zip.ZipOutputStream zos =
                 new java.util.zip.ZipOutputStream(new FileOutputStream(out))) {
            if (src.isFile()) {
                zos.putNextEntry(new java.util.zip.ZipEntry(src.getName()));
                try (FileInputStream in = new FileInputStream(src)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
                return;
            }
            Files.walkFileTree(src.toPath(),
                new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    @Override
                    public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                        java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                        String rel = base.relativize(dir).toString().replace(File.separatorChar, '/');
                        if (!rel.isEmpty()) zos.putNextEntry(new java.util.zip.ZipEntry(rel + "/"));
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                    @Override
                    public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file,
                        java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                        // Files.copy 会跟随软链读取目标内容：若目标在白名单外会把界外文件打进 zip
                        if (Files.isSymbolicLink(file)
                            && !ToolContext.withinRoots(roots, ToolContext.canonical(file.toString()))) {
                            return java.nio.file.FileVisitResult.CONTINUE;
                        }
                        String rel = base.relativize(file).toString().replace(File.separatorChar, '/');
                        zos.putNextEntry(new java.util.zip.ZipEntry(rel));
                        Files.copy(file, zos);
                        zos.closeEntry();
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
        }
    }

    static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static String tail(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(t.length() - max);
    }

    static List<String> defaultRoots() {
        List<String> r = new ArrayList<>();
        r.add(TermuxEnv.HOME);
        r.add(TermuxEnv.PREFIX);
        r.add("/data/data/com.termux");
        r.add("/sdcard");
        r.add("/storage/emulated/0");
        r.add("/data/local/tmp");
        return r;
    }

    static void copyTree(final java.nio.file.Path src, final java.nio.file.Path dst,
                         final boolean overwrite) throws Exception {
        Files.walkFileTree(src, new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            @Override
            public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                java.nio.file.Path target = dst.resolve(src.relativize(dir).toString());
                if (!Files.isDirectory(target)) Files.createDirectories(target);
                return java.nio.file.FileVisitResult.CONTINUE;
            }
            @Override
            public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file,
                java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                java.nio.file.Path target = dst.resolve(src.relativize(file).toString());
                Files.copy(file, target, overwrite
                    ? new java.nio.file.CopyOption[]{StandardCopyOption.REPLACE_EXISTING}
                    : new java.nio.file.CopyOption[]{});
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
    }
}
