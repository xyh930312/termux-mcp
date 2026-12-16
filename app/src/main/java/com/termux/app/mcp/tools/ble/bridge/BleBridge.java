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
 * BleBridge：页面桥（WebView window.ble.* 的命令分发、JSON 快照、Js 接口）。
 * 从 BleManager 按职责拆出，持有 mgr 引用调用各能力模块。
 */
public final class BleBridge {
    private final BleManager mgr;
    public BleBridge(BleManager mgr) { this.mgr = mgr; }

    private String pairedJson() {
        mgr.ensure(null);
        StringBuilder sb = new StringBuilder();
        if (mgr.adapter== null) return "";
        try {
            java.util.Set<BluetoothDevice> set = mgr.adapter.getBondedDevices();
            if (set == null) return "";
            boolean first = true;
            for (BluetoothDevice d : set) {
                if (!first) sb.append(',');
                first = false;
                String nm = "";
                try {
                    nm = d.getName() == null ? "" : d.getName();
                } catch (Throwable ignored) {
                }
                String cls = "";
                try {
                    cls = mgr.classText(d);
                } catch (Throwable ignored) {
                }
                sb.append("{\"addr\":\"").append(esc(d.getAddress()))
                    .append("\",\"name\":\"").append(esc(nm))
                    .append("\",\"bond\":").append(d.getBondState())
                    .append(",\"class\":\"").append(esc(cls)).append("\"}");
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private String notifyJson() {
        StringBuilder sb = new StringBuilder();
        synchronized (mgr.LOCK) {
            int skip = Math.max(0, mgr.NOTIFY_LOG.size() - 30);
            int i = 0;
            boolean first = true;
            for (String s : mgr.NOTIFY_LOG) {
                if (i++ < skip) continue;
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(esc(s)).append('"');
            }
        }
        return sb.toString();
    }

    private String classicSummary() {
        synchronized (mgr.LOCK) {
            if (mgr.CLASSIC.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String v : mgr.CLASSIC.values()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(v);
            }
            return sb.toString();
        }
    }

    /** 页面通用命令口：{"op":"...","args":{...}}，直接映射到同一批原生能力。 */
    String cmd(String json) {
        String op = "";
        org.json.JSONObject a = new org.json.JSONObject();
        try {
            org.json.JSONObject o = new org.json.JSONObject(json == null ? "{}" : json);
            op = o.optString("op", "");
            org.json.JSONObject aa = o.optJSONObject("args");
            if (aa != null) a = aa;
        } catch (Throwable e) {
            return "参数不是合法 JSON: " + e.getMessage();
        }
        String r;
        try {
            r = exec(op, a);
        } catch (Throwable e) {
            r = "执行异常: " + e;
        }
        mgr.lastCmd= op + " → " + (r == null ? "" : r);
        mgr.log("cmd " + mgr.lastCmd);
        return r == null ? "" : r;
    }

    private String s(org.json.JSONObject a, String k) {
        return a.optString(k, "");
    }

    private int n(org.json.JSONObject a, String k, int def) {
        return a.optInt(k, def);
    }

    private boolean b(org.json.JSONObject a, String k, boolean def) {
        return a.optBoolean(k, def);
    }

    private String exec(String op, org.json.JSONObject a) {
        switch (op) {
            case "scan": return mgr.scanStart();
            case "scanStop": return mgr.scanStop();
            case "scanEx": return mgr.scanEx(s(a, "mode"), n(a, "ms", 6000), s(a, "addr"));
            case "scanFilter": return mgr.scanFiltered(n(a, "ms", 5000), s(a, "service"), s(a, "name"), n(a, "min_rssi", -999));
            case "watch": return mgr.watch(true);
            case "watchStop": return mgr.watch(false);
            case "beacons": return mgr.beacons();
            case "adv": return mgr.adv(s(a, "addr"));
            case "connect": return mgr.connect(s(a, "addr"));
            case "disconnect": return mgr.disconnect();
            case "services": return mgr.servicesAt(s(a, "addr"));
            case "read": return mgr.readAt(s(a, "addr"), s(a, "service"), s(a, "char"));
            case "write": return mgr.writeAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "hex"), b(a, "no_resp", false));
            case "writeLong": return mgr.writeLongAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "hex"));
            case "notify": return mgr.notifyAt(s(a, "addr"), s(a, "service"), s(a, "char"), b(a, "on", true));
            case "descRead": return mgr.descReadAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "desc"));
            case "descWrite": return mgr.descWriteAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "desc"), s(a, "hex"));
            case "rssi": return mgr.rssiAt(s(a, "addr"));
            case "rssiPoll": return mgr.rssiPoll(s(a, "addr"), n(a, "times", 10), n(a, "gap_ms", 500));
            case "mtu": return mgr.mtuAt(s(a, "addr"), n(a, "mtu", 247));
            case "priority": return mgr.priorityAt(s(a, "addr"), s(a, "mode"));
            case "phy": return mgr.phyAt(s(a, "addr"), s(a, "tx"), s(a, "rx"));
            case "phyState": return mgr.phyState(s(a, "addr"));
            case "refresh": return mgr.refresh();
            case "notifyLog": return mgr.notifyLog(b(a, "clear", false));
            case "multi": {
                String act = s(a, "action");
                if ("connect".equals(act)) return mgr.multiConnect(s(a, "addr"));
                if ("disconnect".equals(act)) return mgr.multiDisconnect(s(a, "addr"));
                return mgr.multiList();
            }
            case "adapter": return mgr.adapterInfo();
            case "paired": return mgr.paired();
            case "class": return mgr.classOf(s(a, "addr"));
            case "profiles": return mgr.profiles();
            case "discover": return mgr.classicStart();
            case "discoverStop": return mgr.classicStop();
            case "bond": return mgr.bond(s(a, "addr"));
            case "unbond": return mgr.unbond(s(a, "addr"));
            case "bondCancel": return mgr.cancelBond(s(a, "addr"));
            case "pin": return mgr.pinSet(s(a, "addr"), s(a, "pin"));
            case "pairConfirm": return mgr.pairConfirm(s(a, "addr"));
            case "sdp": return mgr.sdp(s(a, "addr"));
            case "sppConnect": return mgr.sppLink.sppConnect(s(a, "addr"), s(a, "uuid"));
            case "sppSend": return mgr.sppLink.sppSend(s(a, "data"), b(a, "hex", false));
            case "sppRecv": return mgr.sppLink.sppRecv(n(a, "ms", 2000));
            case "sppClose": return mgr.sppLink.sppClose();
            case "sppState": return mgr.sppLink.sppState();
            case "advStart": return mgr.advStart(s(a, "name"), s(a, "svc_uuid"), s(a, "manuf_hex"),
                s(a, "mode"), b(a, "connectable", true), n(a, "timeout", 0));
            case "advStop": return mgr.advStop();
            case "advState": return mgr.advState();
            case "serverOpen": return mgr.gattServer.serverOpen(s(a, "svc_uuid"), s(a, "chr_uuid"));
            case "serverNotify": return mgr.gattServer.serverNotify(s(a, "hex"));
            case "serverClose": return mgr.gattServer.serverClose();
            case "serverState": return mgr.gattServer.serverState();
            case "info": return mgr.info();
            case "status": return mgr.info();
            case "devices": return mgr.devicesText();
            case "perm": return mgr.grantedState();
            case "grant": return com.termux.app.mcp.tools.web.WebOverlayManager.get().grant(mgr.app, mgr.perms());
            case "logClear": {
                synchronized (mgr.LOCK) {
                    mgr.LOG.clear();
                }
                return "日志已清";
            }
            default: return "未知命令: " + op;
        }
    }

    public final class Js {
        @JavascriptInterface
        public String cmd(String json) {
            return cmd(json);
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

    private String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "").replace("\t", " ");
    }
}
