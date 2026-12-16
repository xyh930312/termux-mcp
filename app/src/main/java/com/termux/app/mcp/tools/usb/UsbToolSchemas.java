package com.termux.app.mcp.tools.usb;
import com.termux.app.mcp.infra.log.BridgeLog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** USB 工具声明（兼容旧 register 入口）。 */
final class UsbToolSchemas {
    static void register(List<McpToolSpec> t) {
        t.add(new McpToolSpec("usb_list",
            "列出 USB 主机侧的所有外接设备：VID/PID、类、接口、端点（地址/方向/类型）、是否已授权。"
                + "不用：手机当从设备（模拟 U 盘给电脑）做不到，需要 root。",
            McpToolSpec.NO_ARGS));

        t.add(new McpToolSpec("usb_open",
            "按 device_id 或 vid/pid 打开设备；没有权限会自动弹系统授权框并等待。"
                + "返回 opened=true 才能继续 control/bulk。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "device_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "vid", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "pid", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1000)))),
                "required", new Json.Raw(Json.arr()))));

        t.add(new McpToolSpec("usb_close",
            "关闭当前 USB 设备并释放所有已 claim 的接口。",
            McpToolSpec.NO_ARGS));

        t.add(new McpToolSpec("usb_claim",
            "claim 一个接口（bulk/control 前需要）。force=true 表示强制抢占。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "interface_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "force", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("interface_id")))));

        t.add(new McpToolSpec("usb_release",
            "释放一个已 claim 的接口。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "interface_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)))),
                "required", new Json.Raw(Json.arr("interface_id")))));

        t.add(new McpToolSpec("usb_control",
            "控制传输（任何 USB 设备都能用）：request_type 如 0x80 是读、0x00 是写、0x21 是类写（CDC 常用）。"
                + "读时给 length，写时给 data_hex。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "request_type", new Json.Raw(Json.obj("type", "integer")),
                "request", new Json.Raw(Json.obj("type", "integer")),
                "value", new Json.Raw(Json.obj("type", "integer")),
                "index", new Json.Raw(Json.obj("type", "integer")),
                "data_hex", new Json.Raw(Json.obj("type", "string")),
                "length", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 100)))),
                "required", new Json.Raw(Json.arr("request_type", "request", "value", "index")))));

        t.add(new McpToolSpec("usb_bulk",
            "批量端点收发：给 hex 表示写（端点方向须 out），不给 hex 表示读 length 字节（方向须 in），返回 data_hex。"
                + "CDC 串口要先 usb_control 发 SET_CONTROL_LINE_STATE(0x22)。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "endpoint", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "hex", new Json.Raw(Json.obj("type", "string")),
                "length", new Json.Raw(Json.obj("type", "integer", "minimum", 1)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 50)))),
                "required", new Json.Raw(Json.arr("endpoint")))));

        t.add(new McpToolSpec("usb_interrupt",
            "中断端点收发，参数同 usb_bulk（HID、部分传感器走中断端点）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "endpoint", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "hex", new Json.Raw(Json.obj("type", "string")),
                "length", new Json.Raw(Json.obj("type", "integer", "minimum", 1)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 50)))),
                "required", new Json.Raw(Json.arr("endpoint")))));

        t.add(new McpToolSpec("usb_monitor",
            "USB 热插拔事件（插入/拔出/打开），最近 30 条；clear=true 读完即清空。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "clear", new Json.Raw(Json.obj("type", "boolean")))))));
    }

    // ------------------------------------------------------------ hex

}
