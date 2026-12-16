package com.termux.app.mcp.tools.dev.reader;
import android.content.Context;
import com.termux.shared.mcp.McpToolSpec;
import java.util.Locale;

/** 系统状态读取门面：电量/温度、CPU/内存、屏幕/网络/存储/音频分别由子读取器负责。 */
public final class SystemStateReader {
    private static final SystemStateReader INSTANCE = new SystemStateReader();
    public static SystemStateReader get() { return INSTANCE; }
    private final BatteryThermalReader batteryThermal = new BatteryThermalReader();
    private final CpuMemReader cpuMem = new CpuMemReader();
    private final DevicePanelReader panel = new DevicePanelReader();

    public String state(Context c, String action) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        String a = action == null ? "all" : action.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        if (a.equals("all") || a.equals("battery")) sb.append(batteryThermal.battery(c)).append('\n');
        if (a.equals("all") || a.equals("thermal")) sb.append(batteryThermal.thermal(c)).append('\n');
        if (a.equals("all") || a.equals("cpu")) sb.append(cpuMem.cpu()).append('\n');
        if (a.equals("all") || a.equals("screen")) sb.append(panel.screen(c)).append('\n');
        if (a.equals("all") || a.equals("net")) sb.append(panel.net(c)).append('\n');
        if (a.equals("all") || a.equals("mem")) sb.append(panel.mem()).append('\n');
        if (a.equals("all") || a.equals("storage")) sb.append(panel.storage()).append('\n');
        if (a.equals("all") || a.equals("audio")) sb.append(panel.audio(c));
        String out = sb.toString().trim();
        return out.isEmpty()
            ? "不认识的 action=" + action + "（battery/thermal/cpu/screen/net/mem/storage/audio/all）"
            : out.replaceAll("\\n{2,}", "\n").trim();
    }
}
