package com.termux.app.mcp.tools.usb;
import com.termux.app.mcp.core.Specs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;


/**
 * USB 主机侧工具（9 个）：OTG 当 Host 操作外接设备，原实现在 UsbSession。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 UsbSession 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class UsbToolSet extends ToolSet {

    public UsbToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.usb_list, a -> UsbSession.get().list(ctx.context)));
        reg.register(make(Specs.usb_open, a -> UsbSession.get().open(ctx.context,
                Json.num(a, "device_id", -1), (int) Json.num(a, "vid", 0),
                (int) Json.num(a, "pid", 0), (int) Json.num(a, "timeout_ms", 25000))));
        reg.register(make(Specs.usb_close, a -> UsbSession.get().close()));
        reg.register(make(Specs.usb_claim, a -> UsbSession.get().claim(Json.num(a, "interface_id", -1),
                Json.bool(a, "force", true))));
        reg.register(make(Specs.usb_release, a -> UsbSession.get().release(Json.num(a, "interface_id", -1))));
        reg.register(make(Specs.usb_control, a -> UsbSession.get().control(Json.num(a, "request_type", 0x80),
                Json.num(a, "request", 0), Json.num(a, "value", 0),
                Json.num(a, "index", 0), Json.str(a, "data_hex", ""),
                (int) Json.num(a, "length", 0), (int) Json.num(a, "timeout_ms", 1000))));
        reg.register(make(Specs.usb_bulk, a -> UsbSession.get().bulk((int) Json.num(a, "endpoint", -1),
                Json.str(a, "hex", ""), (int) Json.num(a, "length", 0),
                (int) Json.num(a, "timeout_ms", 1000), false)));
        reg.register(make(Specs.usb_interrupt, a -> UsbSession.get().bulk((int) Json.num(a, "endpoint", -1),
                Json.str(a, "hex", ""), (int) Json.num(a, "length", 0),
                (int) Json.num(a, "timeout_ms", 1000), true)));
        reg.register(make(Specs.usb_monitor, a -> UsbSession.get().monitor(Json.bool(a, "clear", false))));
    }

}
