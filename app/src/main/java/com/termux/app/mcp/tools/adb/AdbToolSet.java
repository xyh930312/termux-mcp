package com.termux.app.mcp.tools.adb;
import com.termux.app.mcp.tools.adb.AdbSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;


/**
 * ADB over USB 工具（10 个）：手机当 USB Host 接管另一台安卓，原实现在 AdbClient。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态由 ToolDependencies.adb() 持有的 AdbClient 实例管理，本类只做「声明 + 调用」。</p>
 */
public final class AdbToolSet extends ToolSet {

    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public AdbToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(AdbSpecs.adb_connect, a -> deps.adb().connect(ctx.context,
                (int) Json.num(a, "device_id", -1), (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(AdbSpecs.adb_status, a -> deps.adb().status()));
        reg.register(make(AdbSpecs.adb_shell, a -> Json.obj("output",
                deps.adb().shell(Json.str(a, "command", ""), (int) Json.num(a, "timeout_ms", 30000)))));
        reg.register(make(AdbSpecs.adb_push, a -> deps.adb().push(Json.str(a, "local", ""),
                Json.str(a, "remote", ""), (int) Json.num(a, "mode", 0100644),
                (int) Json.num(a, "timeout_ms", 120000))));
        reg.register(make(AdbSpecs.adb_pull, a -> deps.adb().pull(Json.str(a, "remote", ""),
                Json.str(a, "local", ""), (int) Json.num(a, "timeout_ms", 120000))));
        reg.register(make(AdbSpecs.adb_ls, a -> deps.adb().ls(Json.str(a, "path", "/sdcard"),
                (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(AdbSpecs.adb_stat, a -> deps.adb().stat(Json.str(a, "path", ""),
                (int) Json.num(a, "timeout_ms", 30000))));
        reg.register(make(AdbSpecs.adb_install, a -> deps.adb().install(Json.str(a, "apk", ""),
                Json.bool(a, "reinstall", true), (int) Json.num(a, "timeout_ms", 180000))));
        reg.register(make(AdbSpecs.adb_screencap, a -> deps.adb().screencap(Json.str(a, "local", ""),
                (int) Json.num(a, "timeout_ms", 60000))));
        reg.register(make(AdbSpecs.adb_close, a -> deps.adb().close()));
    }

}
