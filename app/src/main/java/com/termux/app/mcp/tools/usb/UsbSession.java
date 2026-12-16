package com.termux.app.mcp.tools.usb;
import android.content.Context;
import android.hardware.usb.UsbManager;
import com.termux.shared.mcp.McpToolSpec;
import java.util.List;

/** USB 主机桥门面：设备枚举、热插拔、传输与工具声明分别委托子模块。 */
public final class UsbSession {
    private static final UsbSession INSTANCE = new UsbSession();
    public static UsbSession get() { return INSTANCE; }

    private final UsbHotplug hotplug = new UsbHotplug();
    private final UsbTransfer transfer = new UsbTransfer(hotplug);
    private Context app;
    private UsbManager um;

    private UsbSession() {}

    private synchronized void ensure(Context c) {
        if (c != null && app == null) app = c.getApplicationContext();
        if (app == null) return;
        if (um == null) um = (UsbManager) app.getSystemService(Context.USB_SERVICE);
        hotplug.ensure(app);
    }

    public String list(Context c) throws McpToolSpec.McpError {
        ensure(c);
        return UsbListing.list(um, app);
    }

    public String open(Context c, long deviceId, int vid, int pid, int timeoutMs)
        throws McpToolSpec.McpError {
        ensure(c);
        return transfer.open(um, app, deviceId, vid, pid, timeoutMs);
    }
    public String close() { return transfer.close(); }
    public String claim(long interfaceId, boolean force) throws McpToolSpec.McpError { return transfer.claim(interfaceId, force); }
    public String release(long interfaceId) throws McpToolSpec.McpError { return transfer.release(interfaceId); }
    public String control(long requestType, long request, long value, long index,
                          String dataHex, int length, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.control(requestType, request, value, index, dataHex, length, timeoutMs);
    }
    public String bulk(int endpoint, String hex, int length, int timeoutMs, boolean interrupt)
        throws McpToolSpec.McpError {
        return transfer.bulk(endpoint, hex, length, timeoutMs, interrupt);
    }
    public String monitor(boolean clear) { return hotplug.monitor(clear); }
    public void register(List<McpToolSpec> t) { UsbToolSchemas.register(t); }
}
