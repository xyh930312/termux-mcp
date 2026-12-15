package com.termux.app.mcp;

import android.content.Context;

import java.util.List;

/**
 * 工具装配：把所有 ToolSet 注册到 Registry。
 *
 * <p>全部 119 个工具都由 Registry 提供，TermuxToolHost 只剩「停用检查 + 查表 + 分发」。
 * 老 switch 已删除；新增工具只需写一个 ToolSet 并在 build() 里挂上。</p>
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
        new UsbTools(ctx).register(reg);
        new AdbTools(ctx).register(reg);
        new WebTools(ctx).register(reg);
        new BleTools(ctx).register(reg);
        new SessionTools(ctx).register(reg);
        new ExecTools(ctx).register(reg);
        new JobTools(ctx).register(reg);
        new PkgTools(ctx).register(reg);
        new NetTools(ctx).register(reg);
        new SysTools(ctx).register(reg);
        new DevTools(ctx).register(reg);
        new NotifyTools(ctx).register(reg);
        return reg;
    }
}
