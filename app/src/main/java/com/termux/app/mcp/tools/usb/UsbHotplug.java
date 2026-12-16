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

/** USB 热插拔事件与权限广播接收器。 */
final class UsbHotplug {
    private final String ACTION_PERM = "com.termux.mcp.USB_PERMISSION";
    private final int EVENT_MAX = 30;
    private final ArrayDeque<String> EVENTS = new ArrayDeque<>();
    private Context app;
    private BroadcastReceiver rx;

    synchronized void ensure(Context c) {
        if (c != null && app == null) app = c.getApplicationContext();
        if (app == null || rx != null) return;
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

    void note(String s) {
        synchronized (EVENTS) {
            EVENTS.addLast(System.currentTimeMillis() + " " + s);
            while (EVENTS.size() > EVENT_MAX) EVENTS.removeFirst();
        }
    }

    String monitor(boolean clear) {
        List<String> out = new ArrayList<>();
        synchronized (EVENTS) {
            for (String s : EVENTS) out.add(s);
            if (clear) EVENTS.clear();
        }
        return Json.obj("count", out.size(), "events", new Json.Raw(Json.arr(out.toArray())));
    }

}
