package com.termux.app.mcp.tools.dev;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：SysSpecs。 */
public final class SysSpecs {
    private SysSpecs() {}

    public static final McpToolSpec open_settings = new McpToolSpec("open_settings",
            "在手机上直接打开权限页：overlay=悬浮窗、app=本应用详情、battery=电池优化、storage=存储、notification_listener=通知使用权、usage=使用情况访问、write_settings=修改系统设置。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "target", new Json.Raw(Json.obj("type", "string",
                    "description", "overlay / app / battery / storage / notification_listener / usage / write_settings")))),
                "required", new Json.Raw(Json.arr("target"))));

    public static final McpToolSpec logcat = new McpToolSpec("logcat",
            "读日志：本应用（bridge+webview）和 Termux 进程两块，同 uid 一起返回。"
                + "Android 10+ 普通应用只拿得到自己 uid 的条目，全系统日志要 adb。"
                + "lines 行数(20~3000) / grep 关键字 / level V,D,I,W,E,F,A / self 只看本进程 / clear 先清缓冲。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "lines", new Json.Raw(Json.obj("type", "integer", "description", "取最近多少行，默认 300，上限 3000")),
                "grep", new Json.Raw(Json.obj("type", "string", "description", "关键字过滤，不区分大小写")),
                "level", new Json.Raw(Json.obj("type", "string", "description", "最低级别：V/D/I/W/E/F/A")),
                "self", new Json.Raw(Json.obj("type", "boolean", "description", "只看本进程，默认 false")),
                "clear", new Json.Raw(Json.obj("type", "boolean", "description", "读完清空缓冲区，默认 false"))))));

    public static final McpToolSpec sys_info = new McpToolSpec("sys_info",
            "设备概况：型号、Android 版本、SDK、ABI、核数、内存、/data 空间、开机时长，以及 overlay（悬浮窗权限）、notifications（通知权限）、prefix（Termux 前缀路径）。",
            McpToolSpec.NO_ARGS);

    // ---------------- USB / ADB：原先内联在 UsbSession.register / AdbClient.register ----------------
}
