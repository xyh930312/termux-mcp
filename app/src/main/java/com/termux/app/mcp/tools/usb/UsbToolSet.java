package com.termux.app.mcp.tools.usb;
import com.termux.app.mcp.tools.usb.UsbSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;


/**
 * USB 主机侧工具（9 个）：OTG 当 Host 操作外接设备，原实现在 UsbSession。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态由 ToolDependencies.usb() 持有的 UsbSession 实例管理，本类只做「声明 + 调用」。</p>
 */
public final class UsbToolSet extends ToolSet {

    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public UsbToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    public void register(ToolRegistry reg) {
        reg.register(make(UsbSpecs.usb_list, a -> deps.usb().list(ctx.context)));
        reg.register(make(UsbSpecs.usb_open, a -> deps.usb().open(ctx.context,
                Json.num(a, "device_id", -1), (int) Json.num(a, "vid", 0),
                (int) Json.num(a, "pid", 0), (int) Json.num(a, "timeout_ms", 25000))));
        reg.register(make(UsbSpecs.usb_close, a -> deps.usb().close()));
        reg.register(make(UsbSpecs.usb_claim, a -> deps.usb().claim(Json.num(a, "interface_id", -1),
                Json.bool(a, "force", true))));
        reg.register(make(UsbSpecs.usb_release, a -> deps.usb().release(Json.num(a, "interface_id", -1))));
        reg.register(make(UsbSpecs.usb_control, a -> deps.usb().control(Json.num(a, "request_type", 0x80),
                Json.num(a, "request", 0), Json.num(a, "value", 0),
                Json.num(a, "index", 0), Json.str(a, "data_hex", ""),
                (int) Json.num(a, "length", 0), (int) Json.num(a, "timeout_ms", 1000))));
        reg.register(make(UsbSpecs.usb_bulk, a -> deps.usb().bulk((int) Json.num(a, "endpoint", -1),
                Json.str(a, "hex", ""), (int) Json.num(a, "length", 0),
                (int) Json.num(a, "timeout_ms", 1000), false)));
        reg.register(make(UsbSpecs.usb_interrupt, a -> deps.usb().bulk((int) Json.num(a, "endpoint", -1),
                Json.str(a, "hex", ""), (int) Json.num(a, "length", 0),
                (int) Json.num(a, "timeout_ms", 1000), true)));
        reg.register(make(UsbSpecs.usb_monitor, a -> deps.usb().monitor(Json.bool(a, "clear", false))));
    }

}
