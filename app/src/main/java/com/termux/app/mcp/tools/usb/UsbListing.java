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

/** USB 设备枚举与 JSON 描述。 */
final class UsbListing {
    static String list(UsbManager um, Context app) throws McpToolSpec.McpError {
        if (um == null) throw new McpToolSpec.McpError(-32001, "拿不到 UsbManager", "unsupported");
        List<String> items = new ArrayList<>();
        for (UsbDevice d : um.getDeviceList().values()) {
            items.add(one(d, um.hasPermission(d)));
        }
        return Json.obj("count", items.size(),
            "host", app != null && app.getPackageManager()
                .hasSystemFeature("android.hardware.usb.host"),
            "devices", new Json.Raw("[" + join(items) + "]"));
    }

    static String one(UsbDevice d, boolean perm) {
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

    static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    static String typeName(int t) {
        switch (t) {
            case UsbConstants.USB_ENDPOINT_XFER_CONTROL: return "control";
            case UsbConstants.USB_ENDPOINT_XFER_ISOC: return "iso";
            case UsbConstants.USB_ENDPOINT_XFER_BULK: return "bulk";
            case UsbConstants.USB_ENDPOINT_XFER_INT: return "interrupt";
            default: return "unknown";
        }
    }

    static String safe(String s) {
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------ 打开 / 关闭

}
