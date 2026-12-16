package com.termux.app.mcp.tools.ble.bridge;

import com.termux.app.mcp.tools.ble.BleManager;

/** 页面命令分发：JSON 解析后路由到 BleManager 的原生能力。 */
final class BleCommandRouter {
    private final BleManager mgr;
    BleCommandRouter(BleManager mgr) { this.mgr = mgr; }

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

}
