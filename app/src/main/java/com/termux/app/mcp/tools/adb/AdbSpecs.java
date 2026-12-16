package com.termux.app.mcp.tools.adb;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：AdbSpecs。 */
public final class AdbSpecs {
    private AdbSpecs() {}

    public static final McpToolSpec adb_connect = new McpToolSpec("adb_connect",
            "把另一台开了 USB 调试的安卓设备接管成 ADB 从机（手机当 USB Host）。自动找 class=255/sub=66 的 ADB 接口、"
                + "申请 USB 权限、完成 CNXN 鉴权。对方需把 USB 模式从“仅充电”改成“传输文件”。首次连接手机上会弹授权，点允许即可。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "device_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000))))));

    public static final McpToolSpec adb_status = new McpToolSpec("adb_status",
            "当前 ADB 连接状态（是否已连、对方型号、接口 id）。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec adb_shell = new McpToolSpec("adb_shell",
            "在已连接的从机上执行 shell 命令，返回输出（uid=2000 shell 权限）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "command", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1000)))),
                "required", new Json.Raw(Json.arr("command"))));

    public static final McpToolSpec adb_push = new McpToolSpec("adb_push",
            "往从机推文件（sync SEND，支持二进制）。mode 是八进制权限字符串转成的整数，默认 644。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "local", new Json.Raw(Json.obj("type", "string")),
                "remote", new Json.Raw(Json.obj("type", "string")),
                "mode", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("local", "remote"))));

    public static final McpToolSpec adb_pull = new McpToolSpec("adb_pull",
            "从从机拉文件到本机（sync RECV，支持二进制）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "remote", new Json.Raw(Json.obj("type", "string")),
                "local", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("remote", "local"))));

    public static final McpToolSpec adb_ls = new McpToolSpec("adb_ls",
            "列从机目录（sync LIST），返回每项名称、大小、是否目录、修改时间。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "path", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 3000)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec adb_stat = new McpToolSpec("adb_stat",
            "查从机上某个路径的属性（sync STAT）：权限、大小、修改时间、是否目录。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "path", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 3000)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec adb_install = new McpToolSpec("adb_install",
            "把本机 APK 装到从机：先 push 到 /data/local/tmp 再 pm install -r -t，返回 Success/Failure。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "apk", new Json.Raw(Json.obj("type", "string")),
                "reinstall", new Json.Raw(Json.obj("type", "boolean")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 10000)))),
                "required", new Json.Raw(Json.arr("apk"))));

    public static final McpToolSpec adb_screencap = new McpToolSpec("adb_screencap",
            "截从机的屏幕：screencap -p 到临时文件再 pull 回来，落到本机路径。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "local", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("local"))));

    public static final McpToolSpec adb_close = new McpToolSpec("adb_close",
            "断开 ADB 连接并释放接口。",
            McpToolSpec.NO_ARGS);
    // ---------------- 设备自身能力：dev_state / dev_set / sensor / clip / location / app_fg ----------------
}
