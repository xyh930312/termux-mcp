package com.termux.app.mcp.tools.dev;
import com.termux.app.mcp.tools.dev.reader.LocationReader;
import com.termux.app.mcp.tools.dev.reader.SensorReader;
import com.termux.app.mcp.tools.dev.reader.SystemStateReader;
import android.content.Context;

import com.termux.shared.mcp.McpToolSpec;


/**
 * 设备自身能力：状态读取、音视频外设控制、传感器、剪贴板、定位、前台应用。
 *
 * <p>与 Ble/Usb 不同，这些全是 Android 框架调用，不依赖外部进程；除亮度、前台应用
 * 需要特殊授权外，其余只要 manifest 声明过的 normal 权限就能用。</p>
 */
/** 设备能力门面：保留原有 7 个入口，实现按职责下沉到各 Reader/Setter。 */
public final class DeviceState {

    private static final DeviceState INSTANCE = new DeviceState();

    /** 单例访问器：能力由实例承载，避免静态方法不可替换。 */
    public static DeviceState get() { return INSTANCE; }


    private DeviceState() {}

    public String state(Context c, String action) throws McpToolSpec.McpError {
        return SystemStateReader.get().state(c, action);
    }

    public String set(Context c, String action, int value, int ms, String stream,
                             String key, int keyValue) throws McpToolSpec.McpError {
        return DeviceSetter.get().set(c, action, value, ms, stream, key, keyValue);
    }

    public String sensorRead(Context c, String name, int type, int ms) throws McpToolSpec.McpError {
        return SensorReader.sensorRead(c, name, type, ms);
    }

    public String sensorList(Context c) throws McpToolSpec.McpError {
        return SensorReader.sensorList(c);
    }

    public String clip(Context c, String action, String text) throws McpToolSpec.McpError {
        return DeviceSetter.get().clip(c, action, text);
    }

    public String location(Context c, String action, String provider, int ms) throws McpToolSpec.McpError {
        return LocationReader.location(c, action, provider, ms);
    }

    public String foreground(Context c) throws McpToolSpec.McpError {
        return DeviceSetter.get().foreground(c);
    }
}
