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

/** USB 打开/关闭、接口 claim、控制与批量传输。 */
final class UsbTransfer {
    private static final String ACTION_PERM = "com.termux.mcp.USB_PERMISSION";
    private final UsbHotplug hotplug;
    private UsbDevice dev;
    private UsbDeviceConnection conn;
    private final Set<Integer> claimed = new HashSet<>();
    UsbTransfer(UsbHotplug hotplug) { this.hotplug = hotplug; }
    private McpToolSpec.McpError err(int code, String msg) { return new McpToolSpec.McpError(code, msg); }
    private McpToolSpec.McpError err(int code, String msg, String kind) { return new McpToolSpec.McpError(code, msg, kind); }

    String open(UsbManager um, Context app, long deviceId, int vid, int pid, int timeoutMs)
        throws McpToolSpec.McpError {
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
            String why = requestPermission(um, app, target, timeoutMs);
            if (why != null) throw err(-32001, why);
        }
        close();
        UsbDeviceConnection nc = um.openDevice(target);
        if (nc == null) throw err(-32001, "openDevice 返回 null（设备可能被系统占用，或已被拔出）", "not_connected");
        dev = target;
        conn = nc;
        claimed.clear();
        hotplug.note("打开 " + target.getVendorId() + ":" + target.getProductId());
        return Json.obj("opened", true,
            "device_id", target.getDeviceId(),
            "vid", target.getVendorId(), "pid", target.getProductId(),
            "product", UsbListing.safe(target.getProductName()),
            "fd", nc.getFileDescriptor());
    }

    /** 请求权限并等用户点允许；返回 null 表示已拿到，否则是失败原因。 */

    private String requestPermission(UsbManager um, Context app, UsbDevice d, int timeoutMs) {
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


    public synchronized String close() {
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

    public synchronized String claim(long interfaceId, boolean force) throws McpToolSpec.McpError {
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

    public synchronized String release(long interfaceId) throws McpToolSpec.McpError {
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

    private UsbInterface itfById(int id) {
        if (dev == null) return null;
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface itf = dev.getInterface(i);
            if (itf.getId() == id) return itf;
        }
        return null;
    }

    private UsbDeviceConnection requireConn() throws McpToolSpec.McpError {
        if (conn == null || dev == null) throw err(-32001, "还没打开设备，先 usb_open", "not_connected");
        return conn;
    }

    /** 端点所在接口没 claim 就自动 claim，省得每次手动来一遍。 */
    private void autoClaim(int endpoint) {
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

    private UsbEndpoint findEp(int endpoint) throws McpToolSpec.McpError {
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


    public String control(long requestType, long request, long value, long index,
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

    private String describeRc(int rc) {
        switch (rc) {
            case -1: return "-1 一般是没有权限/接口没 claim/设备 STALL";
            case -2: return "-2 参数非法";
            default: return "";
        }
    }

    // ------------------------------------------------------------ 批量 / 中断

    public String bulk(int endpoint, String hex, int length, int timeoutMs, boolean interrupt)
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


    private byte[] hexToBytes(String hex) throws McpToolSpec.McpError {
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

    private String bytesToHex(byte[] b, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = 0; i < len; i++) sb.append(String.format(Locale.ROOT, "%02x", b[i]));
        return sb.toString();
    }
}
