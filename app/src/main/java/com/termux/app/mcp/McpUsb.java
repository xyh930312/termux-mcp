package com.termux.app.mcp;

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

/**
 * USB 主机桥：手机当 USB Host（OTG）操作外接设备。
 *
 * 只覆盖 host 侧——手机当从设备（模拟 U 盘/键盘给电脑）需要 root 改 gadget，做不到。
 * 权限：首次插某设备会弹系统框，用户的这次确认绕不过，授权后系统记住。
 */
public final class McpUsb {

    private static final String ACTION_PERM = "com.termux.mcp.USB_PERMISSION";
    private static final int EVENT_MAX = 30;

    private static Context app;
    private static UsbManager um;
    private static UsbDevice dev;
    private static UsbDeviceConnection conn;
    private static final Set<Integer> claimed = new HashSet<>();
    private static final ArrayDeque<String> EVENTS = new ArrayDeque<>();
    private static BroadcastReceiver rx;

    private McpUsb() {}

    // ------------------------------------------------------------ 初始化

    private static synchronized void ensure(Context c) {
        if (c != null && app == null) app = c.getApplicationContext();
        if (app == null) return;
        if (um == null) um = (UsbManager) app.getSystemService(Context.USB_SERVICE);
        if (rx != null) return;
        rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String a = intent == null ? "" : String.valueOf(intent.getAction());
                UsbDevice d = intent == null ? null : intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                String who = d == null ? "?" : (d.getVendorId() + ":" + d.getProductId());
                note(a.endsWith("ATTACHED") ? "插入 " + who : "拔出 " + who);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(rx, f);
            }
        } catch (Throwable e) {
            BridgeLog.w(BridgeLog.TUNNEL, "USB 热插拔监听注册失败", e);
        }
    }

    private static void note(String s) {
        synchronized (EVENTS) {
            EVENTS.addLast(System.currentTimeMillis() + " " + s);
            while (EVENTS.size() > EVENT_MAX) EVENTS.removeFirst();
        }
    }

    private static McpToolSpec.McpError err(int code, String msg) {
        return new McpToolSpec.McpError(code, msg);
    }

    /** 带语义分类的同款，kind 取值见 {@link McpToolSpec.McpError#kindOrDefault()}。 */
    private static McpToolSpec.McpError err(int code, String msg, String kind) {
        return new McpToolSpec.McpError(code, msg, kind);
    }

    // ------------------------------------------------------------ 枚举

    public static String list(Context c) throws McpToolSpec.McpError {
        ensure(c);
        if (um == null) throw err(-32001, "拿不到 UsbManager", "unsupported");
        List<String> items = new ArrayList<>();
        for (UsbDevice d : um.getDeviceList().values()) {
            items.add(one(d, um.hasPermission(d)));
        }
        return Json.obj("count", items.size(),
            "host", app != null && app.getPackageManager()
                .hasSystemFeature("android.hardware.usb.host"),
            "devices", new Json.Raw("[" + join(items) + "]"));
    }

    private static String one(UsbDevice d, boolean perm) {
        List<String> ifs = new ArrayList<>();
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface itf = d.getInterface(i);
            List<String> eps = new ArrayList<>();
            for (int j = 0; j < itf.getEndpointCount(); j++) {
                UsbEndpoint ep = itf.getEndpoint(j);
                eps.add(Json.obj("addr", ep.getAddress(),
                    "type", typeName(ep.getType()),
                    "dir", ep.getDirection() == UsbConstants.USB_DIR_IN ? "in" : "out",
                    "max", ep.getMaxPacketSize()));
            }
            ifs.add(Json.obj("id", itf.getId(),
                "class", itf.getInterfaceClass(),
                "subclass", itf.getInterfaceSubclass(),
                "proto", itf.getInterfaceProtocol(),
                "endpoints", new Json.Raw("[" + join(eps) + "]")));
        }
        return Json.obj("device_id", d.getDeviceId(),
            "vid", d.getVendorId(), "pid", d.getProductId(),
            "vid_hex", String.format(Locale.ROOT, "0x%04x", d.getVendorId()),
            "pid_hex", String.format(Locale.ROOT, "0x%04x", d.getProductId()),
            "class", d.getDeviceClass(),
            "name", safe(d.getDeviceName()),
            "manufacturer", safe(d.getManufacturerName()),
            "product", safe(d.getProductName()),
            "serial", safe(d.getSerialNumber()),
            "permission", perm,
            "interfaces", new Json.Raw("[" + join(ifs) + "]"));
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static String typeName(int t) {
        switch (t) {
            case UsbConstants.USB_ENDPOINT_XFER_CONTROL: return "control";
            case UsbConstants.USB_ENDPOINT_XFER_ISOC: return "iso";
            case UsbConstants.USB_ENDPOINT_XFER_BULK: return "bulk";
            case UsbConstants.USB_ENDPOINT_XFER_INT: return "interrupt";
            default: return "unknown";
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------ 打开 / 关闭

    public static String open(Context c, long deviceId, int vid, int pid, int timeoutMs)
        throws McpToolSpec.McpError {
        ensure(c);
        if (um == null) throw err(-32001, "拿不到 UsbManager", "unsupported");
        UsbDevice target = null;
        for (UsbDevice d : um.getDeviceList().values()) {
            if (deviceId >= 0 && d.getDeviceId() == deviceId) {
                target = d;
                break;
            }
            if (deviceId < 0 && (vid <= 0 || d.getVendorId() == vid)
                && (pid <= 0 || d.getProductId() == pid)) {
                target = d;
                break;
            }
        }
        if (target == null) throw err(-32001, deviceId >= 0
            ? "没有 device_id=" + deviceId + " 的设备" : "没找到匹配 vid/pid 的设备，先 usb_list");

        if (!um.hasPermission(target)) {
            String why = requestPermission(target, timeoutMs);
            if (why != null) throw err(-32001, why);
        }
        close();
        UsbDeviceConnection nc = um.openDevice(target);
        if (nc == null) throw err(-32001, "openDevice 返回 null（设备可能被系统占用，或已被拔出）", "not_connected");
        dev = target;
        conn = nc;
        claimed.clear();
        note("打开 " + target.getVendorId() + ":" + target.getProductId());
        return Json.obj("opened", true,
            "device_id", target.getDeviceId(),
            "vid", target.getVendorId(), "pid", target.getProductId(),
            "product", safe(target.getProductName()),
            "fd", nc.getFileDescriptor());
    }

    /** 请求权限并等用户点允许；返回 null 表示已拿到，否则是失败原因。 */
    private static String requestPermission(UsbDevice d, int timeoutMs) {
        try {
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(app, 0,
                new Intent(ACTION_PERM).setPackage(app.getPackageName()), flags);
            um.requestPermission(d, pi);
        } catch (Throwable e) {
            return "发起权限申请失败: " + e;
        }
        long end = System.currentTimeMillis() + Math.max(5_000, timeoutMs);
        while (System.currentTimeMillis() < end) {
            if (um.hasPermission(d)) return null;
            if (!um.getDeviceList().containsKey(d.getDeviceName())) return "设备已拔出";
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return "用户没在手机上点允许（或超时）。首次用某设备必须在弹框上确认一次";
    }

    public static synchronized String close() {
        try {
            if (conn != null) {
                for (Integer id : claimed) {
                    try {
                        UsbInterface itf = itfById(id);
                        if (itf != null) conn.releaseInterface(itf);
                    } catch (Throwable ignored) {
                    }
                }
                conn.close();
            }
        } catch (Throwable ignored) {
        }
        claimed.clear();
        conn = null;
        dev = null;
        return Json.obj("closed", true);
    }

    // ------------------------------------------------------------ 接口 claim

    public static synchronized String claim(long interfaceId, boolean force) throws McpToolSpec.McpError {
        UsbDeviceConnection c = requireConn();
        UsbInterface itf = itfById((int) interfaceId);
        if (itf == null) throw err(-32602, "没有 interface_id=" + interfaceId + "，先 usb_list 看接口号");
        boolean ok;
        try {
            ok = c.claimInterface(itf, force);
        } catch (Throwable e) {
            throw err(-32001, "claimInterface 异常: " + e);
        }
        if (ok) claimed.add(itf.getId());
        return Json.obj("interface_id", itf.getId(), "claimed", ok,
            "note", ok ? "" : "被系统驱动占用，或需要先 usb_close 再重开");
    }

    public static synchronized String release(long interfaceId) throws McpToolSpec.McpError {
        UsbDeviceConnection c = requireConn();
        UsbInterface itf = itfById((int) interfaceId);
        if (itf == null) throw err(-32602, "没有 interface_id=" + interfaceId);
        boolean ok;
        try {
            ok = c.releaseInterface(itf);
        } catch (Throwable e) {
            throw err(-32001, "releaseInterface 异常: " + e);
        }
        if (ok) claimed.remove(itf.getId());
        return Json.obj("interface_id", itf.getId(), "released", ok);
    }

    private static UsbInterface itfById(int id) {
        if (dev == null) return null;
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface itf = dev.getInterface(i);
            if (itf.getId() == id) return itf;
        }
        return null;
    }

    private static UsbDeviceConnection requireConn() throws McpToolSpec.McpError {
        if (conn == null || dev == null) throw err(-32001, "还没打开设备，先 usb_open", "not_connected");
        return conn;
    }

    /** 端点所在接口没 claim 就自动 claim，省得每次手动来一遍。 */
    private static void autoClaim(int endpoint) {
        if (dev == null || conn == null) return;
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface itf = dev.getInterface(i);
            for (int j = 0; j < itf.getEndpointCount(); j++) {
                if (itf.getEndpoint(j).getAddress() == endpoint) {
                    if (!claimed.contains(itf.getId())) {
                        try {
                            if (conn.claimInterface(itf, true)) claimed.add(itf.getId());
                        } catch (Throwable ignored) {
                        }
                    }
                    return;
                }
            }
        }
    }

    private static UsbEndpoint findEp(int endpoint) throws McpToolSpec.McpError {
        if (dev == null) throw err(-32001, "还没打开设备，先 usb_open", "not_connected");
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface itf = dev.getInterface(i);
            for (int j = 0; j < itf.getEndpointCount(); j++) {
                UsbEndpoint ep = itf.getEndpoint(j);
                if (ep.getAddress() == endpoint) return ep;
            }
        }
        throw err(-32602, "没有端点 " + endpoint + "（0x" + Integer.toHexString(endpoint)
            + "），先 usb_list 看端点地址");
    }

    // ------------------------------------------------------------ 控制传输

    public static String control(long requestType, long request, long value, long index,
                                 String dataHex, int length, int timeoutMs) throws McpToolSpec.McpError {
        UsbDeviceConnection c = requireConn();
        byte[] buf;
        int ask = length;
        boolean hasData = dataHex != null && !dataHex.isEmpty();
        if (hasData) {
            buf = hexToBytes(dataHex);
            ask = buf.length;
        } else {
            if (ask <= 0) ask = 0;
            buf = new byte[Math.max(ask, 1)];
        }
        int n;
        try {
            n = c.controlTransfer((int) requestType, (int) request, (int) value, (int) index,
                ask == 0 ? null : buf, ask, timeoutMs);
        } catch (Throwable e) {
            throw err(-32001, "controlTransfer 异常: " + e);
        }
        if (n < 0) {
            return Json.obj("ok", false, "rc", n,
                "note", "负数=底层失败，常见 -1 超时/STALL，" + describeRc(n));
        }
        return Json.obj("ok", true, "rc", n,
            "data_hex", n > 0 ? bytesToHex(buf, n) : "");
    }

    private static String describeRc(int rc) {
        switch (rc) {
            case -1: return "-1 一般是没有权限/接口没 claim/设备 STALL";
            case -2: return "-2 参数非法";
            default: return "";
        }
    }

    // ------------------------------------------------------------ 批量 / 中断

    public static String bulk(int endpoint, String hex, int length, int timeoutMs, boolean interrupt)
        throws McpToolSpec.McpError {
        UsbDeviceConnection c = requireConn();
        UsbEndpoint ep = findEp(endpoint);
        autoClaim(endpoint);
        boolean write = hex != null && !hex.isEmpty();
        try {
            if (write) {
                byte[] data = hexToBytes(hex);
                int n = c.bulkTransfer(ep, data, data.length, timeoutMs);
                return Json.obj("dir", "out", "sent", n, "ok", n >= 0,
                    "note", n < 0 ? "写失败：" + describeRc(n) + "；确认端点方向是 out" : "");
            }
            int ask = Math.max(1, Math.min(length <= 0 ? ep.getMaxPacketSize() : length, 1 << 20));
            byte[] buf = new byte[ask];
            int n = c.bulkTransfer(ep, buf, ask, timeoutMs);
            if (n < 0) {
                return Json.obj("dir", "in", "len", 0, "ok", false,
                    "note", "读超时或 STALL；确认端点方向是 in，且设备有数据");
            }
            return Json.obj("dir", "in", "len", n, "ok", true, "data_hex", bytesToHex(buf, n));
        } catch (Throwable e) {
            return Json.obj("ok", false, "error", String.valueOf(e));
        }
    }

    // ------------------------------------------------------------ 事件

    public static String monitor(boolean clear) {
        List<String> out = new ArrayList<>();
        synchronized (EVENTS) {
            for (String s : EVENTS) out.add(s);
            if (clear) EVENTS.clear();
        }
        return Json.obj("count", out.size(), "events", new Json.Raw("[" + join(out) + "]"));
    }

    // ------------------------------------------------------------ 工具表

    public static void register(List<McpToolSpec> t) {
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

    private static byte[] hexToBytes(String hex) throws McpToolSpec.McpError {
        String h = hex.replaceAll("\\s+", "");
        if ((h.length() & 1) != 0) throw err(-32602, "hex 长度必须是偶数: " + h.length());
        byte[] out = new byte[h.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(h.charAt(i * 2), 16);
            int lo = Character.digit(h.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw err(-32602, "hex 里有非十六进制字符");
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String bytesToHex(byte[] b, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = 0; i < len; i++) sb.append(String.format(Locale.ROOT, "%02x", b[i]));
        return sb.toString();
    }
}
