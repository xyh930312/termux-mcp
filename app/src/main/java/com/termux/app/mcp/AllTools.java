package com.termux.app.mcp;

import android.content.Context;

import java.util.List;

/**
 * 工具装配：把所有 ToolSet 注册到 Registry。
 *
 * <p>渐进迁移策略（Strangler Fig）：
 * 已迁移的工具（fs/session/exec/job/pkg/net/sys）由 Registry 提供；
 * 未迁移的工具（usb/adb/ble/web 等内联 case）仍由 TermuxToolHost.callToolInner 兜底。
 * Host.callTool 先查 Registry，找不到再退回老 switch。每迁移一组，就把该组从 switch 移除。</p>
 */
public final class AllTools {

    private AllTools() {}

    public static ToolRegistry build(Context context,
                                     long defaultTimeoutMs, long maxTimeoutMs,
                                     boolean allowDangerous, List<String> roots) {
        ToolContext ctx = new ToolContext(context, defaultTimeoutMs, maxTimeoutMs,
                                          allowDangerous, roots);
        ToolRegistry reg = new ToolRegistry();
        new FsTools(ctx).register(reg);
        new SessionTools(ctx).register(reg);
        new ExecTools(ctx).register(reg);
        new JobTools(ctx).register(reg);
        new PkgTools(ctx).register(reg);
        new NetTools(ctx).register(reg);
        new SysTools(ctx).register(reg);
        return reg;
    }
}
