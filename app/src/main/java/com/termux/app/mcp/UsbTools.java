package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * USB 主机侧工具（9 个）：OTG 当 Host 操作外接设备，原实现在 McpUsb。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 McpUsb 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class UsbTools {

    private final ToolContext ctx;

    public UsbTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.usb_list, a -> McpUsb.list(ctx.context)));
        reg.register(make(Specs.usb_open, a -> McpUsb.open(ctx.context,
                Json.num(a, "device_id", -1), (int) Json.num(a, "vid", 0),
                (int) Json.num(a, "pid", 0), (int) Json.num(a, "timeout_ms", 25000))));
        reg.register(make(Specs.usb_close, a -> McpUsb.close()));
        reg.register(make(Specs.usb_claim, a -> McpUsb.claim(Json.num(a, "interface_id", -1),
                Json.bool(a, "force", true))));
        reg.register(make(Specs.usb_release, a -> McpUsb.release(Json.num(a, "interface_id", -1))));
        reg.register(make(Specs.usb_control, a -> McpUsb.control(Json.num(a, "request_type", 0x80),
                Json.num(a, "request", 0), Json.num(a, "value", 0),
                Json.num(a, "index", 0), Json.str(a, "data_hex", ""),
                (int) Json.num(a, "length", 0), (int) Json.num(a, "timeout_ms", 1000))));
        reg.register(make(Specs.usb_bulk, a -> McpUsb.bulk((int) Json.num(a, "endpoint", -1),
                Json.str(a, "hex", ""), (int) Json.num(a, "length", 0),
                (int) Json.num(a, "timeout_ms", 1000), false)));
        reg.register(make(Specs.usb_interrupt, a -> McpUsb.bulk((int) Json.num(a, "endpoint", -1),
                Json.str(a, "hex", ""), (int) Json.num(a, "length", 0),
                (int) Json.num(a, "timeout_ms", 1000), true)));
        reg.register(make(Specs.usb_monitor, a -> McpUsb.monitor(Json.bool(a, "clear", false))));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}
