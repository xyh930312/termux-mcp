package com.termux.app.mcp;

import android.content.Context;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 工具共享上下文：持有 Host 传入的依赖（字段）与被多组工具复用的方法。
 *
 * <p>由代码生成器从 TermuxToolHost.java 逐字提取，行为与原实现等价。
 * 字段与方法名保持原样，确保搬迁后的工具方法无需改动即可调用。</p>
 */
public final class ToolContext {

    public static final int MAX_FILE = 4 * 1024 * 1024;

    public final Context context;
    public final long defaultTimeoutMs;
    public final long maxTimeoutMs;
    public final boolean allowDangerous;
    public final List<String> roots;
    /** session_* 组共用的上次输出缓存。 */
    public final java.util.Map<String, String> lastOutput = new java.util.concurrent.ConcurrentHashMap<>();

    public ToolContext(Context context, long defaultTimeoutMs, long maxTimeoutMs,
                       boolean allowDangerous, List<String> roots) {
        this.context = context;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.maxTimeoutMs = maxTimeoutMs;
        this.allowDangerous = allowDangerous;
        this.roots = roots;
    }

    public static final Pattern SPLIT_CMDS =
        Pattern.compile("\\s*(?:;|&&|\\|\\||\\n)\\s*");

    public static int accentArg(Map<String, Object> args) {
        Object v = args == null ? null : args.get("accent");
        if (v == null) return 0;
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            if (n <= 0) return 0;
            return n <= 0xFFFFFFL ? (int) (n | 0xFF000000L) : (int) n;
        }
        String s = String.valueOf(v).trim();
        if (s.matches("[0-9]{7,9}")) {
            try {
                return (int) (Long.parseLong(s) | 0xFF000000L);
            } catch (Throwable ignored) {
            }
        }
        return McpWeb.parseColor(s);
    }

    public static String[] permList(String values) {
        if (values == null || values.trim().isEmpty()) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String raw : values.split("[,，\\s]+")) {
            String v = raw.trim().toLowerCase();
            if (v.isEmpty()) continue;
            if (v.equals("camera")) out.add(android.Manifest.permission.CAMERA);
            else if (v.equals("audio") || v.equals("mic") || v.equals("microphone"))
                out.add(android.Manifest.permission.RECORD_AUDIO);
            else if (v.equals("location") || v.equals("gps")) {
                out.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
                out.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
            }
        }
        return out.toArray(new String[0]);
    }

    public long clampTimeout(long v) {
        if (v <= 0) return defaultTimeoutMs;
        return Math.min(v, maxTimeoutMs);
    }

    public void checkDangerous(String cmd) throws McpToolSpec.McpError {
        if (allowDangerous) return;
        String low = cmd == null ? "" : cmd.toLowerCase(java.util.Locale.ROOT);
        for (String seg : SPLIT_CMDS.split(low)) {
            String s = seg.trim();
            if (s.isEmpty()) continue;
            String[] tok = s.split("\\s+");

            for (String t : tok) {
                if (t.equals("mkfs") || t.startsWith("mkfs.") || t.equals("fdisk")
                    || t.equals("reboot") || t.equals("shutdown") || t.equals("halt")
                    || t.equals("poweroff") || t.equals("wipe")) {
                    throw blocked("会破坏分区或直接关机/重启（" + t + "）");
                }
            }
            if (s.contains("dd ") && (s.contains("of=/dev/") || s.contains("of=/proc/"))) {
                throw blocked("dd 直接写裸设备");
            }
            if (s.contains(":(){") || s.contains(":(){:|:&};:")) {
                throw blocked("fork 炸弹");
            }

            int rmAt = -1;
            for (int i = 0; i < tok.length; i++) {
                if (tok[i].equals("rm") || tok[i].endsWith("/rm")) {
                    rmAt = i;
                    break;
                }
            }
            if (rmAt >= 0) {
                boolean rec = false;
                boolean force = false;
                for (int i = rmAt + 1; i < tok.length; i++) {
                    String t = tok[i];
                    if (t.equals("--recursive")) {
                        rec = true;
                    } else if (t.equals("--force")) {
                        force = true;
                    } else if (t.startsWith("-")) {
                        if (t.contains("r")) rec = true;
                        if (t.contains("f")) force = true;
                    } else if (rec || force) {
                        if (t.equals("/") || t.equals("/*") || t.equals("~") || t.equals("~/")
                            || t.equals("$home") || t.equals("$home/") || t.equals("${home}")
                            || t.equals("/data") || t.equals("/system") || t.equals("/sdcard")
                            || t.equals("/storage")) {
                            throw blocked("递归删除指向 " + t);
                        }
                    }
                }
            }

            if (tok[0].equals("mv") && tok.length > 1
                && (tok[1].equals("/") || tok[1].equals("~"))) {
                throw blocked("mv 搬动根目录/家目录");
            }
            if (tok[0].equals("find") && s.contains(" -delete")
                && (s.startsWith("find / ") || s.contains("find / -"))) {
                throw blocked("find / -delete 扫根目录");
            }
            if (tok[0].equals("chmod") && s.contains("777")
                && (s.endsWith(" /") || s.endsWith(" /*"))) {
                throw blocked("chmod 777 根目录");
            }
        }
    }

    public McpToolSpec.McpError blocked(String what) {
        return new McpToolSpec.McpError(-32001, "已拦截高危操作：" + what
            + "。这是防手滑，不是安全边界；确要执行请在设置里打开「允许高危命令」。", "blocked");
    }

    public McpShell.Session requireSession(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "session_id", "");
        McpShell.Session s = McpShell.session(id);
        if (s == null) throw new McpToolSpec.McpError(-32602, "没有这个会话: " + id);
        return s;
    }

    public File requireFile(Map<String, Object> args, String key) throws McpToolSpec.McpError {
        String path = Json.str(args, key, "");
        if (path.isEmpty()) throw new McpToolSpec.McpError(-32602, key + " 不能为空");
        if (path.equals("~")) path = TermuxEnv.HOME;
        else if (path.startsWith("~/")) path = TermuxEnv.HOME + path.substring(1);
        else if (!path.startsWith("/")) path = TermuxEnv.HOME + "/" + path;
        File f = new File(path);
        checkRoot(f);
        return f;
    }

    public void checkRoot(File f) throws McpToolSpec.McpError {
        if (roots == null || roots.isEmpty()) return;
        String real = canonical(f.getPath());
        for (String r : roots) {
            String rr = canonical(r);
            if (real.equals(rr) || real.startsWith(rr.endsWith("/") ? rr : rr + "/")) return;
        }
        throw new McpToolSpec.McpError(-32001, "路径越界: " + TermuxEnv.pretty(f.getPath())
            + "\n允许的范围: " + android.text.TextUtils.join("、", roots), "out_of_root");
    }

    public static String canonical(String p) {
        try {
            return new File(p).getCanonicalPath();
        } catch (Throwable e) {
            return new File(p).getAbsolutePath();
        }
    }

    public static String decodeUtf8(byte[] buf) {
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

    public static String typeOf(File f) {
        if (Files.isSymbolicLink(f.toPath())) return "link";
        if (f.isDirectory()) return "dir";
        if (f.isFile()) return "file";
        return "other";
    }

    public static long lstatSize(File f) {
        try {
            Object v = Files.getAttribute(f.toPath(), "unix:size", java.nio.file.LinkOption.NOFOLLOW_LINKS);
            return ((Number) v).longValue();
        } catch (Throwable e) {
            return f.length();
        }
    }

    public static boolean deleteTree(File f) {
        if (Files.isSymbolicLink(f.toPath())) return f.delete();
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        return f.delete();
    }

    public static String shellArg(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    public static List<String> strList(Map<String, Object> args, String key) {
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

    public static String probeOne(String url, long timeoutMs) {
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

    public static void zipTree(File src, File out) throws Exception {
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
                        String rel = base.relativize(file).toString().replace(File.separatorChar, '/');
                        zos.putNextEntry(new java.util.zip.ZipEntry(rel));
                        Files.copy(file, zos);
                        zos.closeEntry();
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
        }
    }

    public static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public static String tail(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(t.length() - max);
    }

    public static java.util.List<String> defaultRoots() {
        java.util.List<String> r = new java.util.ArrayList<String>();
        r.add(TermuxEnv.HOME);
        r.add(TermuxEnv.PREFIX);
        r.add("/data/data/com.termux");
        r.add("/sdcard");
        r.add("/storage/emulated/0");
        r.add("/data/local/tmp");
        return r;
    }

    public static void copyTree(final java.nio.file.Path src, final java.nio.file.Path dst,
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

    public McpJobs.Job requireJob(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "job_id", "");
        McpJobs.Job job = McpJobs.get(id);
        if (job == null) throw new McpToolSpec.McpError(-32602, "没有这个任务: " + id);
        return job;
    }

    public String startPkgJob(String cmd, String label) throws McpToolSpec.McpError {
        try {
            String full = "export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none; "
                + "APT_OPTS='-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold'; "
                + cmd + " $APT_OPTS 2>&1";
            McpJobs.Job job = McpJobs.start(full, label);
            BridgeLog.detail("job=" + job.id + " · " + label);
            return Json.obj("job_id", job.id, "state", "running", "task", label,
                "tip", "可能要几分钟，用 job_log 带 next_offset 增量看进度");
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "启动失败: " + e);
        }
    }
}
