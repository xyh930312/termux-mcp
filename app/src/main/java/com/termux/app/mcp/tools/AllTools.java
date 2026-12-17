package com.termux.app.mcp.tools;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.tools.adb.AdbToolSet;
import com.termux.app.mcp.tools.ble.BleToolSet;
import com.termux.app.mcp.tools.dev.DevToolSet;
import com.termux.app.mcp.tools.dev.SysToolSet;
import com.termux.app.mcp.tools.exec.ExecToolSet;
import com.termux.app.mcp.tools.fs.FsToolSet;
import com.termux.app.mcp.tools.job.JobToolSet;
import com.termux.app.mcp.tools.net.NetToolSet;
import com.termux.app.mcp.tools.notify.NotifyToolSet;
import com.termux.app.mcp.tools.pkg.PkgToolSet;
import com.termux.app.mcp.tools.session.SessionToolSet;
import com.termux.app.mcp.tools.usb.UsbToolSet;
import com.termux.app.mcp.tools.web.WebToolSet;
import android.content.Context;

import java.util.List;

/**
 * 工具装配：把所有 ToolSet 注册到 Registry。
 *
 * <p>全部 106 个工具都由 Registry 提供，TermuxToolHost 只剩「停用检查 + 查表 + 分发」。
 * 老 switch 已删除；新增工具只需写一个 ToolSet 并在 build() 里挂上。</p>
 */
public final class AllTools {

    private AllTools() {}

    public static ToolRegistry build(Context context,
                                     long defaultTimeoutMs, long maxTimeoutMs,
                                     boolean allowDangerous, List<String> roots) {
        return build(context, defaultTimeoutMs, maxTimeoutMs, allowDangerous, roots, new ToolDependencies());
    }

    public static ToolRegistry build(Context context,
                                     long defaultTimeoutMs, long maxTimeoutMs,
                                     boolean allowDangerous, List<String> roots,
                                     ToolDependencies deps) {
        ToolContext ctx = new ToolContext(context, defaultTimeoutMs, maxTimeoutMs,
                                          allowDangerous, roots);
        ToolRegistry reg = new ToolRegistry();
        new FsToolSet(ctx).register(reg);
        new UsbToolSet(ctx, deps).register(reg);
        new AdbToolSet(ctx, deps).register(reg);
        new WebToolSet(ctx, deps).register(reg);
        new BleToolSet(ctx, deps).register(reg);
        new SessionToolSet(ctx, deps).register(reg);
        new ExecToolSet(ctx, deps).register(reg);
        new JobToolSet(ctx, deps).register(reg);
        new PkgToolSet(ctx, deps).register(reg);
        new NetToolSet(ctx, deps).register(reg);
        new SysToolSet(ctx, deps).register(reg);
        new DevToolSet(ctx, deps).register(reg);
        new NotifyToolSet(ctx).register(reg);
        return reg;
    }
}
