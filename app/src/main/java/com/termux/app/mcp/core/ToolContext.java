package com.termux.app.mcp.core;
import java.util.ArrayList;
import java.nio.file.Path;
import com.termux.shared.mcp.McpToolSpec;
import android.content.Context;
import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 工具共享上下文：依赖字段与兼容门面；危险命令、路径与文件辅助分别委托给
 * {@link DangerGuard}、{@link PathGuard}、{@link ToolFiles}。
 */
public final class ToolContext {

    public static final int MAX_FILE = 4 * 1024 * 1024;
    public final Context context;
    public final long defaultTimeoutMs;
    public final long maxTimeoutMs;
    public final boolean allowDangerous;
    public final List<String> roots;
    // 会话输出缓存由 ShellSessions 持有（经 putOutput/getOutput 等方法访问）：
    // 热替换 host（reloadHost）会重建 ToolContext，若把会话输出缓存在这里，
    // 会话还在、输出却读不到。状态必须跟着会话走，不跟着 ctx 走。

    public ToolContext(Context context, long defaultTimeoutMs, long maxTimeoutMs,
                       boolean allowDangerous, List<String> roots) {
        this.context = context;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.maxTimeoutMs = maxTimeoutMs;
        this.allowDangerous = allowDangerous;
        this.roots = roots;
    }

    public static String[] permList(String values) {
        if (values == null || values.trim().isEmpty()) return new String[0];
        List<String> out = new ArrayList<>();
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
        return v <= 0 ? defaultTimeoutMs : Math.min(v, maxTimeoutMs);
    }

    public void checkDangerous(String cmd) throws McpToolSpec.McpError {
        DangerGuard.checkDangerous(cmd, allowDangerous);
    }
    public McpToolSpec.McpError blocked(String what) { return DangerGuard.blocked(what); }
    public File requireFile(Map<String, Object> args, String key) throws McpToolSpec.McpError {
        return PathGuard.requireFile(roots, args, key);
    }
    public void checkRoot(File f) throws McpToolSpec.McpError { PathGuard.checkRoot(roots, f); }
    /** 遍历结果逐节点越界判断（如 fs_find 跟随软链），与 checkRoot 同一口径。 */
    public static boolean withinRoots(List<String> roots, String canonicalPath) { return PathGuard.within(roots, canonicalPath); }
    public static String canonical(String p) { return PathGuard.canonical(p); }
    public static String decodeUtf8(byte[] buf) { return ToolFiles.decodeUtf8(buf); }
    public static String typeOf(File f) { return ToolFiles.typeOf(f); }
    public static long lstatSize(File f) { return ToolFiles.lstatSize(f); }
    public static boolean deleteTree(File f) { return ToolFiles.deleteTree(f); }
    public static String shellArg(String s) { return ToolFiles.shellArg(s); }
    public static List<String> strList(Map<String, Object> args, String key) { return ToolFiles.strList(args, key); }
    public static String probeOne(String url, long timeoutMs) { return ToolFiles.probeOne(url, timeoutMs); }
    public static void zipTree(File src, File out, List<String> roots) throws Exception { ToolFiles.zipTree(src, out, roots); }
    public static String hex(byte[] d) { return ToolFiles.hex(d); }
    public static String tail(String s, int max) { return ToolFiles.tail(s, max); }
    public static List<String> defaultRoots() { return ToolFiles.defaultRoots(); }
    public static void copyTree(Path src, Path dst, boolean overwrite) throws Exception {
        ToolFiles.copyTree(src, dst, overwrite);
    }
}
