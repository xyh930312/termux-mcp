package com.termux.app.mcp.tools.adb;
import com.termux.app.mcp.core.Specs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;


/**
 * ADB over USB 工具（10 个）：手机当 USB Host 接管另一台安卓，原实现在 AdbClient。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 AdbClient 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class AdbToolSet extends ToolSet {

    public AdbToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.adb_connect, a -> AdbClient.get().connect(ctx.context,
                (int) Json.num(a, "device_id", -1), (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(Specs.adb_status, a -> AdbClient.get().status()));
        reg.register(make(Specs.adb_shell, a -> Json.obj("output",
                AdbClient.get().shell(Json.str(a, "command", ""), (int) Json.num(a, "timeout_ms", 30000)))));
        reg.register(make(Specs.adb_push, a -> AdbClient.get().push(Json.str(a, "local", ""),
                Json.str(a, "remote", ""), (int) Json.num(a, "mode", 0100644),
                (int) Json.num(a, "timeout_ms", 120000))));
        reg.register(make(Specs.adb_pull, a -> AdbClient.get().pull(Json.str(a, "remote", ""),
                Json.str(a, "local", ""), (int) Json.num(a, "timeout_ms", 120000))));
        reg.register(make(Specs.adb_ls, a -> AdbClient.get().ls(Json.str(a, "path", "/sdcard"),
                (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(Specs.adb_stat, a -> AdbClient.get().stat(Json.str(a, "path", ""),
                (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(Specs.adb_install, a -> AdbClient.get().install(Json.str(a, "apk", ""),
                Json.bool(a, "reinstall", true), (int) Json.num(a, "timeout_ms", 180000))));
        reg.register(make(Specs.adb_screencap, a -> AdbClient.get().screencap(Json.str(a, "local", ""),
                (int) Json.num(a, "timeout_ms", 60000))));
        reg.register(make(Specs.adb_close, a -> AdbClient.get().close()));
    }

}
