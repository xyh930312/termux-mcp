package com.termux.app.mcp.tools.ble.bridge;
import com.termux.app.mcp.tools.ble.BleManager;
import android.content.Context;
import android.bluetooth.*;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanRecord;
import android.os.ParcelUuid;
import java.util.*;
import android.webkit.JavascriptInterface;

/**
 * BleBridge：页面桥门面，命令路由委托 {@link BleCommandRouter}，快照辅助在 {@link BleJson}；
 * 本类保留 WebView 注入的 Js 接口。
 */
public final class BleBridge {
    private final BleManager mgr;
    private final BleCommandRouter router;
    public BleBridge(BleManager mgr) { this.mgr = mgr; this.router = new BleCommandRouter(mgr); }

    private String pairedJson() { return BleJson.pairedJson(mgr); }
    private String notifyJson() { return BleJson.notifyJson(mgr); }
    private String classicSummary() { return BleJson.classicSummary(mgr); }
    String cmd(String json) { return router.cmd(json); }

    public final class Js {
        @JavascriptInterface
        public String cmd(String json) {
            // 显式限定外层实例：这里的 cmd 会遮蔽 BleBridge.cmd，裸调用是无条件自递归（栈溢出）
            return BleBridge.this.cmd(json);
        }

        @JavascriptInterface
        public String copy(final String text) {
            try {
                final android.content.Context ctx = mgr.app;
                if (ctx == null) return "没有上下文";
                final String t = text == null ? "" : text;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        try {
                            android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("termux-mcp", t));
                            mgr.lastError= "";
                        } catch (Throwable e) {
                            mgr.lastError= "剪贴板失败: " + e;
                        }
                    }
                });
                return "已复制 " + t.length() + " 字";
            } catch (Throwable e) {
                return "剪贴板失败: " + e;
            }
        }

        @JavascriptInterface
        public String state() {
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"supported\":").append(mgr.adapter != null);
            sb.append(",\"enabled\":").append(mgr.adapter != null && mgr.adapter.isEnabled());
            sb.append(",\"phase\":\"").append(esc(mgr.phase)).append('"');
            sb.append(",\"scanning\":").append(mgr.scanning);
            sb.append(",\"error\":\"").append(esc(mgr.lastError)).append('"');
            sb.append(",\"perm\":\"").append(esc(mgr.grantedState())).append('"');
            sb.append(",\"lastValue\":\"").append(esc(mgr.lastValueKey.isEmpty() ? "" : mgr.lastValueKey + " = " + mgr.lastValue)).append('"');
            sb.append(",\"devices\":[");
            synchronized (mgr.LOCK) {
                boolean first = true;
                for (ScanResult r : mgr.DEVICES.values()) {
                    if (!first) sb.append(',');
                    first = false;
                    String name = null;
                    try {
                        name = r.getDevice().getName();
                    } catch (Throwable ignored) {
                    }
                    String adv = "";
                    try {
                        ScanRecord rec = r.getScanRecord();
                        if (rec != null && rec.getServiceUuids() != null) {
                            StringBuilder u = new StringBuilder();
                            for (ParcelUuid p : rec.getServiceUuids()) u.append(mgr.shortUuid(p.getUuid())).append(' ');
                            adv = u.toString().trim();
                        }
                    } catch (Throwable ignored) {
                    }
                    sb.append("{\"addr\":\"").append(esc(r.getDevice().getAddress()))
                        .append("\",\"name\":\"").append(esc(name == null ? "" : name))
                        .append("\",\"rssi\":").append(r.getRssi())
                        .append(",\"adv\":\"").append(esc(adv)).append("\"}");
                }
            }
            sb.append("],\"services\":[");
            if (mgr.gatt != null) {
                try {
                    List<BluetoothGattService> ss = mgr.gatt.getServices();
                    if (ss != null) {
                        boolean f1 = true;
                        for (BluetoothGattService s : ss) {
                            if (!f1) sb.append(',');
                            f1 = false;
                            sb.append("{\"uuid\":\"").append(mgr.shortUuid(s.getUuid()))
                                .append("\",\"full\":\"").append(mgr.uuidFull(s.getUuid()))
                                .append("\",\"chars\":[");
                            boolean f2 = true;
                            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                                if (!f2) sb.append(',');
                                f2 = false;
                                sb.append("{\"uuid\":\"").append(mgr.shortUuid(c.getUuid()))
                                    .append("\",\"full\":\"").append(mgr.uuidFull(c.getUuid()))
                                    .append("\",\"props\":\"").append(mgr.props(c.getProperties())).append("\",\"descs\":[");
                                boolean f3 = true;
                                try {
                                    List<BluetoothGattDescriptor> ds = c.getDescriptors();
                                    if (ds != null) {
                                        for (BluetoothGattDescriptor d : ds) {
                                            if (!f3) sb.append(',');
                                            f3 = false;
                                            sb.append("{\"uuid\":\"").append(mgr.shortUuid(d.getUuid()))
                                                .append("\",\"full\":\"").append(mgr.uuidFull(d.getUuid()))
                                                .append("\",\"perm\":\"").append(mgr.descPerm(d.getPermissions()))
                                                .append("\"}");
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                sb.append("]}");
                            }
                            sb.append("]}");
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            sb.append("],\"log\":[");
            synchronized (mgr.LOCK) {
                boolean first = true;
                int skip = Math.max(0, mgr.LOG.size() - 40);
                int i = 0;
                for (String s : mgr.LOG) {
                    if (i++ < skip) continue;
                    if (!first) sb.append(',');
                    first = false;
                    sb.append('"').append(esc(s)).append('"');
                }
            }
            sb.append("],\"device\":\"").append(esc(mgr.device== null ? "" : mgr.device.getAddress())).append('"');
            sb.append(",\"paired\":[").append(pairedJson()).append(']');
            sb.append(",\"notify\":[").append(notifyJson()).append(']');
            sb.append(",\"classic\":\"").append(esc(classicSummary())).append('"');
            sb.append(",\"spp\":\"").append(esc(mgr.sppLink.sppState())).append('"');
            sb.append(",\"adv\":\"").append(esc(mgr.advState())).append('"');
            sb.append(",\"srv\":\"").append(esc(mgr.gattServer.serverState())).append('"');
            sb.append(",\"watching\":").append(mgr.watching);
            sb.append(",\"cmdResult\":\"").append(esc(mgr.lastCmd)).append('"');
            sb.append(",\"rssi\":").append(mgr.lastRssi);
            sb.append(",\"mtu\":").append(mgr.lastMtu);
            sb.append('}');
            return sb.toString();
        }

        @JavascriptInterface
        public void scanStart() {
            mgr.WORKER.execute(mgr::scanStart);
        }

        @JavascriptInterface
        public void scanStop() {
            mgr.WORKER.execute(mgr::scanStop);
        }

        @JavascriptInterface
        public void connect(final String addr) {
            mgr.WORKER.execute(() -> mgr.connect(addr));
        }

        @JavascriptInterface
        public void disconnectDev() {
            mgr.WORKER.execute(mgr::disconnect);
        }

        @JavascriptInterface
        public void read(final String svc, final String chr) {
            mgr.WORKER.execute(() -> mgr.read(svc, chr));
        }

        @JavascriptInterface
        public void write(final String svc, final String chr, final String hexStr, final boolean noResp) {
            mgr.WORKER.execute(() -> mgr.write(svc, chr, hexStr, noResp));
        }

        @JavascriptInterface
        public void notify(final String svc, final String chr, final boolean on) {
            mgr.WORKER.execute(() -> mgr.notify(svc, chr, on));
        }

        @JavascriptInterface
        public void clearLog() {
            synchronized (mgr.LOCK) {
                mgr.LOG.clear();
            }
        }
    }


    private String esc(String s) { return BleJson.esc(s); }
}
