package com.termux.app.mcp.tools.dev;
import android.content.Context;
import com.termux.shared.mcp.McpToolSpec;

/** 设备设置门面：系统控制、剪贴板、前台应用分别委托子模块。 */
public final class DeviceSetter {
    private static final DeviceSetter INSTANCE = new DeviceSetter();
    public static DeviceSetter get() { return INSTANCE; }
    private final SystemControls controls = new SystemControls();
    private final ClipboardTool clipboard = new ClipboardTool();
    private final ForegroundApp foregroundApp = new ForegroundApp();

    public String set(Context c, String action, int value, int ms, String stream) throws McpToolSpec.McpError {
        return controls.set(c, action, value, ms, stream);
    }
    public String set(Context c, String action, int value, int ms, String stream,
                      String key, int keyValue) throws McpToolSpec.McpError {
        return controls.set(c, action, value, ms, stream, key, keyValue);
    }
    public String clip(Context c, String action, String text) throws McpToolSpec.McpError {
        return clipboard.clip(c, action, text);
    }
    public String foreground(Context c) throws McpToolSpec.McpError {
        return foregroundApp.foreground(c);
    }
}
