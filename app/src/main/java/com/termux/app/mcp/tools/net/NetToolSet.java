package com.termux.app.mcp.tools.net;
import com.termux.app.mcp.tools.session.ShellResult;
import com.termux.app.mcp.tools.net.NetSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.tools.session.ShellSessions;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** NetToolSet：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class NetToolSet extends ToolSet {
    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public NetToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(NetSpecs.net_probe, this::netProbe));
        reg.register(make(NetSpecs.port_check, this::portCheck));
        reg.register(make(NetSpecs.archive, this::archive));
        reg.register(make(NetSpecs.http_download, this::httpDownload));
    }

    public String netProbe(Map<String, Object> args) throws McpToolSpec.McpError {
        List<String> urls = ctx.strList(args, "urls");
        String one = Json.str(args, "url", "");
        if (!one.isEmpty()) urls.add(0, one);
        if (urls.isEmpty()) throw new McpToolSpec.McpError(-32602, "urls 或 url 至少给一个");
        final long timeout = Json.num(args, "timeout_ms", 8000);
        final String[] results = new String[urls.size()];
        java.util.concurrent.ExecutorService pool =
            java.util.concurrent.Executors.newFixedThreadPool(Math.min(6, urls.size()));
        List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) {
            final int idx = i;
            final String u = urls.get(i);
            fs.add(pool.submit(() -> results[idx] = ctx.probeOne(u, timeout)));
        }
        for (java.util.concurrent.Future<?> f : fs) {
            try {
                f.get();
            } catch (Exception ignored) {
            }
        }
        pool.shutdown();
        List<Object> items = new ArrayList<>();
        for (String r : results) if (r != null) items.add(new Json.Raw(r));
        return Json.obj("count", items.size(), "results", new Json.Raw(items.toString()));
    }
    public String portCheck(Map<String, Object> args) throws McpToolSpec.McpError {
        List<String> ports = ctx.strList(args, "ports");
        long one = Json.num(args, "port", 0);
        if (one > 0) ports.add(String.valueOf(one));
        if (ports.isEmpty()) throw new McpToolSpec.McpError(-32602, "ports 或 port 至少给一个");
        String host = Json.str(args, "host", "127.0.0.1");
        int timeout = (int) Math.min(Math.max(100, Json.num(args, "timeout_ms", 900)), 10000);
        List<Object> items = new ArrayList<>();
        for (String p : ports) {
            int port;
            try {
                port = Integer.parseInt(p.trim());
            } catch (Exception e) {
                continue;
            }
            long t0 = System.currentTimeMillis();
            boolean open = false;
            String err = "";
            try (java.net.Socket s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress(host, port), timeout);
                open = true;
            } catch (Throwable e) {
                err = e.getClass().getSimpleName();
            }
            items.add(new Json.Raw(Json.obj("host", host, "port", port, "open", open,
                "ms", System.currentTimeMillis() - t0, "error", err)));
        }
        return Json.obj("host", host, "count", items.size(),
            "results", new Json.Raw(items.toString()));
    }
    public String archive(Map<String, Object> args) throws McpToolSpec.McpError {
        String action = Json.str(args, "action", "compress");
        File src = ctx.requireFile(args, "path");
        if ("extract".equals(action)) {
            if (!src.isFile()) {
                throw new McpToolSpec.McpError(-32001, "不是压缩包: " + TermuxEnv.pretty(src.getPath()));
            }
            File to = ctx.requireFile(args, "to");
            if (!to.isDirectory() && !to.mkdirs()) {
                throw new McpToolSpec.McpError(-32001, "建不了目标目录: " + TermuxEnv.pretty(to.getPath()));
            }
            String lower = src.getName().toLowerCase();
            String cmd;
            if (lower.endsWith(".zip")) {
                cmd = "unzip -o " + ctx.shellArg(src.getPath()) + " -d " + ctx.shellArg(to.getPath());
            } else if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) {
                cmd = "tar -xzf " + ctx.shellArg(src.getPath()) + " -C " + ctx.shellArg(to.getPath());
            } else if (lower.endsWith(".tar")) {
                cmd = "tar -xf " + ctx.shellArg(src.getPath()) + " -C " + ctx.shellArg(to.getPath());
            } else {
                throw new McpToolSpec.McpError(-32602, "只支持 .tar / .tar.gz / .tgz / .zip");
            }
            long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", 180000));
            try {
                ShellResult r = deps.sessions().exec(cmd + " 2>&1", timeout);
                if (r.exitCode != 0) {
                    throw new McpToolSpec.McpError(-32001, "解包失败(exit " + r.exitCode + "): " + ctx.tail(r.output, 500));
                }
                return Json.obj("action", "extract", "from", TermuxEnv.pretty(src.getPath()),
                    "to", TermuxEnv.pretty(to.getPath()), "log", ctx.tail(r.output, 300));
            } catch (McpToolSpec.McpError e) {
                throw e;
            } catch (Exception e) {
                throw new McpToolSpec.McpError(-32001, "解包失败: " + e);
            }
        }

        if (!src.exists()) {
            throw new McpToolSpec.McpError(-32001, "源不存在: " + TermuxEnv.pretty(src.getPath()), "not_found");
        }
        File out = ctx.requireFile(args, "out");
        File parent = out.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new McpToolSpec.McpError(-32001, "建不了输出目录: " + TermuxEnv.pretty(parent.getPath()));
        }
        String lower = out.getName().toLowerCase();
        try {
            if (lower.endsWith(".zip")) {
                ctx.zipTree(src, out, ctx.roots);
            } else if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar")) {
                String flag = lower.endsWith(".tar") ? "-cf" : "-czf";
                File base = src.getAbsoluteFile().getParentFile();
                String cmd = "tar " + flag + " " + ctx.shellArg(out.getPath())
                    + " -C " + ctx.shellArg(base.getPath()) + " " + ctx.shellArg(src.getName());
                long timeout = ctx.clampTimeout(Json.num(args, "timeout_ms", 180000));
                ShellResult r = deps.sessions().exec(cmd + " 2>&1", timeout);
                if (r.exitCode != 0) {
                    throw new McpToolSpec.McpError(-32001, "打包失败(exit " + r.exitCode + "): " + ctx.tail(r.output, 400));
                }
            } else {
                throw new McpToolSpec.McpError(-32602, "输出名要以 .tar / .tar.gz / .tgz / .zip 结尾");
            }
        } catch (McpToolSpec.McpError e) {
            throw e;
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "打包失败: " + e);
        }
        return Json.obj("action", "compress", "from", TermuxEnv.pretty(src.getPath()),
            "out", TermuxEnv.pretty(out.getPath()), "bytes", out.length());
    }
    public String httpDownload(Map<String, Object> args) throws McpToolSpec.McpError {
        String url = Json.str(args, "url", "");
        if (url.isEmpty()) throw new McpToolSpec.McpError(-32602, "url 不能为空");
        File to = ctx.requireFile(args, "path");
        String wantSha = Json.str(args, "sha256", "").trim().toLowerCase();
        long timeout = Math.max(5000, Json.num(args, "timeout_ms", 60000));
        int retries = (int) Math.max(0, Math.min(5, Json.num(args, "retries", 2)));
        File parent = to.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new McpToolSpec.McpError(-32001, "建不了目录: " + TermuxEnv.pretty(parent.getPath()));
        }
        Throwable last = null;
        for (int i = 0; i <= retries; i++) {
            File tmp = new File(to.getPath() + ".part");
            java.net.HttpURLConnection c = null;
            try {
                long t0 = System.currentTimeMillis();
                c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout((int) Math.min(timeout, 60000));
                c.setReadTimeout((int) Math.min(timeout, 60000));
                c.setRequestProperty("User-Agent", "termux-mcp");
                int code = c.getResponseCode();
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                long total = c.getContentLengthLong();
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                long got = 0;
                try (java.io.InputStream in = c.getInputStream();
                     FileOutputStream fo = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fo.write(buf, 0, n);
                        md.update(buf, 0, n);
                        got += n;
                    }
                }
                String sha = ctx.hex(md.digest());
                if (!wantSha.isEmpty() && !wantSha.equals(sha)) {
                    throw new java.io.IOException("sha256 不匹配，实际 " + sha);
                }
                if (to.exists() && !to.delete()) throw new java.io.IOException("旧文件删不掉");
                if (!tmp.renameTo(to)) throw new java.io.IOException("重命名失败");
                BridgeLog.detail((got / 1024) + "KB · " + url);
                return Json.obj("url", url, "path", TermuxEnv.pretty(to.getPath()),
                    "bytes", got, "total", total, "ms", System.currentTimeMillis() - t0,
                    "sha256", sha, "retries", i);
            } catch (Throwable e) {
                last = e;
                if (tmp.exists()) tmp.delete();
                try {
                    Thread.sleep(400L * (i + 1));
                } catch (InterruptedException ignored) {
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new McpToolSpec.McpError(-32001, "下载失败: " + last);
    }
}
