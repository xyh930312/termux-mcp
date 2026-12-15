package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * ADB over USB 工具（10 个）：手机当 USB Host 接管另一台安卓，原实现在 McpAdb。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 McpAdb 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class AdbTools {

    private final ToolContext ctx;

    public AdbTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.adb_connect, a -> McpAdb.connect(ctx.context,
                (int) Json.num(a, "device_id", -1), (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(Specs.adb_status, a -> McpAdb.status()));
        reg.register(make(Specs.adb_shell, a -> Json.obj("output",
                McpAdb.shell(Json.str(a, "command", ""), (int) Json.num(a, "timeout_ms", 30000)))));
        reg.register(make(Specs.adb_push, a -> McpAdb.push(Json.str(a, "local", ""),
                Json.str(a, "remote", ""), (int) Json.num(a, "mode", 0100644),
                (int) Json.num(a, "timeout_ms", 120000))));
        reg.register(make(Specs.adb_pull, a -> McpAdb.pull(Json.str(a, "remote", ""),
                Json.str(a, "local", ""), (int) Json.num(a, "timeout_ms", 120000))));
        reg.register(make(Specs.adb_ls, a -> McpAdb.ls(Json.str(a, "path", "/sdcard"),
                (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(Specs.adb_stat, a -> McpAdb.stat(Json.str(a, "path", ""),
                (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(Specs.adb_install, a -> McpAdb.install(Json.str(a, "apk", ""),
                Json.bool(a, "reinstall", true), (int) Json.num(a, "timeout_ms", 180000))));
        reg.register(make(Specs.adb_screencap, a -> McpAdb.screencap(Json.str(a, "local", ""),
                (int) Json.num(a, "timeout_ms", 60000))));
        reg.register(make(Specs.adb_close, a -> McpAdb.close()));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}
