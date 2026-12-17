package com.termux.app.mcp.tools.ble;
import com.termux.app.mcp.tools.ble.BleSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import com.termux.shared.mcp.Json;


/**
 * 蓝牙工具（30 个）：原 54 个按「一个动作一条」拆得太碎，24 个同类碎片合并成
 * 12 个带 {@code action} 的工具（扫描 / 广播 / 读写 / 通知 / 信号 / 配对 /
 * 经典发现 / SPP / 外设广播 / GATT 服务端 / PHY）。
 *
 * <p>合并只动入口：底层 BleManager 方法原样调用，参数默认值与合并前逐一对应。
 * 状态由 ToolDependencies.ble() 持有的 BleManager 实例管理，本类只做「声明 + 路由」。</p>
 */
public final class BleToolSet extends ToolSet {

    private final com.termux.app.mcp.tools.ToolDependencies deps;

    public BleToolSet(ToolContext ctx, com.termux.app.mcp.tools.ToolDependencies deps) {
        super(ctx);
        this.deps = deps;
    }

    private BleManager ble() { return deps.ble(); }
    private WebOverlayManager web() { return deps.web(); }

    public void register(ToolRegistry reg) {
        reg.register(make(BleSpecs.ble_grant, a -> Json.obj("result", web().grant(ctx.context, ble().perms()))));
        reg.register(make(BleSpecs.ble_status, a -> Json.obj("result", ble().info())));

        // ble_scan <- ble_scan / ble_stop / ble_scan_ex / ble_scan_filter
        reg.register(make(BleSpecs.ble_scan, a -> {
            if ("stop".equals(Json.str(a, "action", "start"))) return Json.obj("result", ble().scanStop());
            int ms = (int) Json.num(a, "ms", 0);          // 0 = 未给，按分支取默认
            String mode = Json.str(a, "mode", "");
            String addr = Json.str(a, "addr", "");
            String svc = Json.str(a, "service", "");
            String name = Json.str(a, "name", "");
            int minRssi = (int) Json.num(a, "min_rssi", -999);
            if (!mode.isEmpty() || !addr.isEmpty()) {
                return Json.obj("result", ble().scanEx(mode.isEmpty() ? "low_latency" : mode,
                    ms > 0 ? ms : 6000, addr));
            }
            if (!svc.isEmpty() || !name.isEmpty() || minRssi != -999) {
                return Json.obj("result", ble().scanFiltered(ms > 0 ? ms : 5000, svc, name, minRssi));
            }
            return Json.obj("result", ble().scanBlocking(ms > 0 ? ms : 5000));
        }));

        reg.register(make(BleSpecs.ble_devices, a -> Json.obj("result", ble().devicesText())));
        reg.register(make(BleSpecs.ble_connect, a -> Json.obj("result", ble().connect(Json.str(a, "addr", "")))));
        reg.register(make(BleSpecs.ble_disconnect, a -> Json.obj("result", ble().disconnect())));
        reg.register(make(BleSpecs.ble_services, a -> Json.obj("result", ble().servicesAt(Json.str(a, "addr", "")))));

        // ble_read <- ble_read / ble_desc_read
        reg.register(make(BleSpecs.ble_read, a -> {
            String desc = Json.str(a, "desc", "");
            if (!desc.isEmpty()) {
                return Json.obj("result", ble().descReadAt(Json.str(a, "addr", ""),
                    Json.str(a, "service", ""), Json.str(a, "char", ""), desc));
            }
            return Json.obj("result", ble().readAt(Json.str(a, "addr", ""),
                Json.str(a, "service", ""), Json.str(a, "char", "")));
        }));

        // ble_write <- ble_write / ble_desc_write / ble_write_long
        reg.register(make(BleSpecs.ble_write, a -> {
            String desc = Json.str(a, "desc", "");
            String hex = Json.str(a, "hex", "");
            String svc = Json.str(a, "service", "");
            String chr = Json.str(a, "char", "");
            String addr = Json.str(a, "addr", "");
            if (!desc.isEmpty()) {
                return Json.obj("result", ble().descWriteAt(addr, svc, chr, desc, hex));
            }
            if (Json.bool(a, "long", false)) {
                return Json.obj("result", ble().writeLongAt(addr, svc, chr, hex));
            }
            return Json.obj("result", ble().writeAt(addr, svc, chr, hex, Json.num(a, "no_resp", 0) != 0));
        }));

        // ble_notify <- ble_notify / ble_notify_log
        reg.register(make(BleSpecs.ble_notify, a -> {
            String act = Json.str(a, "action", "on");
            if ("log".equals(act)) {
                return Json.obj("result", ble().notifyLog(Json.bool(a, "clear", false)));
            }
            return Json.obj("result", ble().notifyAt(Json.str(a, "addr", ""),
                Json.str(a, "service", ""), Json.str(a, "char", ""), !"off".equals(act)));
        }));

        reg.register(make(BleSpecs.ble_page, a -> Json.obj("result",
                web().blePage(ctx.context, (int) Json.num(a, "w", 340), (int) Json.num(a, "h", 480)),
                "showing", web().isShowing())));

        reg.register(make(BleSpecs.bt_adapter, a -> Json.obj("result", ble().adapterInfo())));
        reg.register(make(BleSpecs.bt_paired, a -> Json.obj("result", ble().paired())));
        reg.register(make(BleSpecs.bt_class, a -> Json.obj("result", ble().classOf(Json.str(a, "addr", "")))));
        reg.register(make(BleSpecs.bt_profiles, a -> Json.obj("result", ble().profiles())));

        // bt_discover <- bt_discover / bt_discover_cancel
        reg.register(make(BleSpecs.bt_discover, a -> "cancel".equals(Json.str(a, "action", "start"))
            ? Json.obj("result", ble().classicStop())
            : Json.obj("result", ble().classicStart())));

        // bt_pair <- bt_bond / bt_unbond / bt_unbond_cancel / bt_pair_confirm
        reg.register(make(BleSpecs.bt_pair, a -> {
            String addr = Json.str(a, "addr", "");
            switch (Json.str(a, "action", "bond")) {
                case "unbond": return Json.obj("result", ble().unbond(addr));
                case "cancel": return Json.obj("result", ble().cancelBond(addr));
                case "confirm": return Json.obj("result", ble().pairConfirm(addr));
                default: return Json.obj("result", ble().bond(addr));
            }
        }));

        // ble_adv <- ble_adv / ble_adv_watch / ble_adv_stop
        reg.register(make(BleSpecs.ble_adv, a -> {
            String act = Json.str(a, "action", "read");
            if ("watch".equals(act)) return Json.obj("result", ble().watch(true));
            if ("stop".equals(act)) return Json.obj("result", ble().watch(false));
            return Json.obj("result", ble().adv(Json.str(a, "addr", "")));
        }));

        reg.register(make(BleSpecs.ble_beacon, a -> Json.obj("result", ble().beacons())));

        // ble_rssi <- ble_rssi / ble_rssi_poll
        reg.register(make(BleSpecs.ble_rssi, a -> {
            int times = (int) Json.num(a, "times", 1);
            if (times > 1) {
                return Json.obj("result", ble().rssiPoll(Json.str(a, "addr", ""), times,
                    (int) Json.num(a, "gap_ms", 500)));
            }
            return Json.obj("result", ble().rssiAt(Json.str(a, "addr", "")));
        }));

        reg.register(make(BleSpecs.ble_mtu, a -> Json.obj("result",
                ble().mtuAt(Json.str(a, "addr", ""), (int) Json.num(a, "mtu", 247)))));

        reg.register(make(BleSpecs.ble_multi, a -> {
            String act = Json.str(a, "action", "list");
            String ad = Json.str(a, "addr", "");
            if ("connect".equals(act)) return Json.obj("result", ble().multiConnect(ad));
            if ("disconnect".equals(act)) return Json.obj("result", ble().multiDisconnect(ad));
            return Json.obj("result", ble().multiList());
        }));

        reg.register(make(BleSpecs.gatt_refresh, a -> Json.obj("result", ble().refresh())));
        reg.register(make(BleSpecs.bt_sdp, a -> Json.obj("result", ble().sdp(Json.str(a, "addr", "")))));

        // bt_spp <- bt_spp_connect / send / recv / close / state
        reg.register(make(BleSpecs.bt_spp, a -> {
            switch (Json.str(a, "action", "state")) {
                case "connect":
                    return Json.obj("result", ble().sppLink.sppConnect(
                        Json.str(a, "addr", ""), Json.str(a, "uuid", "")));
                case "send":
                    return Json.obj("result", ble().sppLink.sppSend(
                        Json.str(a, "data", ""), Json.bool(a, "hex", false)));
                case "recv":
                    return Json.obj("result", ble().sppLink.sppRecv((int) Json.num(a, "ms", 2000)));
                case "close":
                    return Json.obj("result", ble().sppLink.sppClose());
                default:
                    return Json.obj("result", ble().sppLink.sppState());
            }
        }));

        reg.register(make(BleSpecs.bt_pin, a -> Json.obj("result",
                ble().pinSet(Json.str(a, "addr", ""), Json.str(a, "pin", "")))));

        reg.register(make(BleSpecs.gatt_priority, a -> Json.obj("result",
                ble().priorityAt(Json.str(a, "addr", ""), Json.str(a, "mode", "balanced")))));

        // gatt_phy <- gatt_phy / gatt_phy_state
        reg.register(make(BleSpecs.gatt_phy, a -> "state".equals(Json.str(a, "action", "set"))
            ? Json.obj("result", ble().phyState(Json.str(a, "addr", "")))
            : Json.obj("result", ble().phyAt(Json.str(a, "addr", ""),
                Json.str(a, "tx", "2m"), Json.str(a, "rx", "2m")))));

        // bt_adv <- bt_adv_start / bt_adv_stop / bt_adv_state
        reg.register(make(BleSpecs.bt_adv, a -> {
            String act = Json.str(a, "action", "start");
            if ("stop".equals(act)) return Json.obj("result", ble().advStop());
            if ("state".equals(act)) return Json.obj("result", ble().advState());
            return Json.obj("result", ble().advStart(
                Json.str(a, "name", ""), Json.str(a, "svc_uuid", ""),
                Json.str(a, "manuf_hex", ""), Json.str(a, "mode", "low_latency"),
                Json.bool(a, "connectable", true), (int) Json.num(a, "timeout", 0)));
        }));

        // bt_server <- bt_server_open / notify / close / state
        reg.register(make(BleSpecs.bt_server, a -> {
            switch (Json.str(a, "action", "state")) {
                case "open":
                    return Json.obj("result", ble().gattServer.serverOpen(
                        Json.str(a, "svc_uuid", ""), Json.str(a, "chr_uuid", "")));
                case "notify":
                    return Json.obj("result", ble().gattServer.serverNotify(Json.str(a, "hex", "")));
                case "close":
                    return Json.obj("result", ble().gattServer.serverClose());
                default:
                    return Json.obj("result", ble().gattServer.serverState());
            }
        }));
    }

}