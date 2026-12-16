package com.termux.app.mcp.tools.ble;
import com.termux.app.mcp.core.Specs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.app.mcp.tools.ble.gatt.GattConn;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import com.termux.shared.mcp.Json;


/**
 * 蓝牙工具（30 个）：原 54 个按「一个动作一条」拆得太碎，24 个同类碎片合并成
 * 12 个带 {@code action} 的工具（扫描 / 广播 / 读写 / 通知 / 信号 / 配对 /
 * 经典发现 / SPP / 外设广播 / GATT 服务端 / PHY）。
 *
 * <p>合并只动入口：底层 BleManager 方法原样调用，参数默认值与合并前逐一对应。
 * 状态仍由 BleManager 的静态字段持有，本类只做「声明 + 路由」。</p>
 */
public final class BleToolSet extends ToolSet {

    public BleToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.ble_grant, a -> Json.obj("result", WebOverlayManager.get().grant(ctx.context, BleManager.get().perms()))));
        reg.register(make(Specs.ble_status, a -> Json.obj("result", BleManager.get().info())));

        // ble_scan <- ble_scan / ble_stop / ble_scan_ex / ble_scan_filter
        reg.register(make(Specs.ble_scan, a -> {
            if ("stop".equals(Json.str(a, "action", "start"))) return Json.obj("result", BleManager.get().scanStop());
            int ms = (int) Json.num(a, "ms", 0);          // 0 = 未给，按分支取默认
            String mode = Json.str(a, "mode", "");
            String addr = Json.str(a, "addr", "");
            String svc = Json.str(a, "service", "");
            String name = Json.str(a, "name", "");
            int minRssi = (int) Json.num(a, "min_rssi", -999);
            if (!mode.isEmpty() || !addr.isEmpty()) {
                return Json.obj("result", BleManager.get().scanEx(mode.isEmpty() ? "low_latency" : mode,
                    ms > 0 ? ms : 6000, addr));
            }
            if (!svc.isEmpty() || !name.isEmpty() || minRssi != -999) {
                return Json.obj("result", BleManager.get().scanFiltered(ms > 0 ? ms : 5000, svc, name, minRssi));
            }
            return Json.obj("result", BleManager.get().scanBlocking(ms > 0 ? ms : 5000));
        }));

        reg.register(make(Specs.ble_devices, a -> Json.obj("result", BleManager.get().devicesText())));
        reg.register(make(Specs.ble_connect, a -> Json.obj("result", GattConn.connect(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_disconnect, a -> Json.obj("result", GattConn.disconnect())));
        reg.register(make(Specs.ble_services, a -> Json.obj("result", GattConn.servicesAt(Json.str(a, "addr", "")))));

        // ble_read <- ble_read / ble_desc_read
        reg.register(make(Specs.ble_read, a -> {
            String desc = Json.str(a, "desc", "");
            if (!desc.isEmpty()) {
                return Json.obj("result", GattConn.descReadAt(Json.str(a, "addr", ""),
                    Json.str(a, "service", ""), Json.str(a, "char", ""), desc));
            }
            return Json.obj("result", GattConn.readAt(Json.str(a, "addr", ""),
                Json.str(a, "service", ""), Json.str(a, "char", "")));
        }));

        // ble_write <- ble_write / ble_desc_write / ble_write_long
        reg.register(make(Specs.ble_write, a -> {
            String desc = Json.str(a, "desc", "");
            String hex = Json.str(a, "hex", "");
            String svc = Json.str(a, "service", "");
            String chr = Json.str(a, "char", "");
            String addr = Json.str(a, "addr", "");
            if (!desc.isEmpty()) {
                return Json.obj("result", GattConn.descWriteAt(addr, svc, chr, desc, hex));
            }
            if (Json.bool(a, "long", false)) {
                return Json.obj("result", GattConn.writeLongAt(addr, svc, chr, hex));
            }
            return Json.obj("result", GattConn.writeAt(addr, svc, chr, hex, Json.num(a, "no_resp", 0) != 0));
        }));

        // ble_notify <- ble_notify / ble_notify_log
        reg.register(make(Specs.ble_notify, a -> {
            String act = Json.str(a, "action", "on");
            if ("log".equals(act)) {
                return Json.obj("result", BleManager.get().notifyLog(Json.bool(a, "clear", false)));
            }
            return Json.obj("result", GattConn.notifyAt(Json.str(a, "addr", ""),
                Json.str(a, "service", ""), Json.str(a, "char", ""), !"off".equals(act)));
        }));

        reg.register(make(Specs.ble_page, a -> Json.obj("result",
                WebOverlayManager.get().blePage(ctx.context, (int) Json.num(a, "w", 340), (int) Json.num(a, "h", 480)),
                "showing", WebOverlayManager.get().isShowing())));

        reg.register(make(Specs.bt_adapter, a -> Json.obj("result", BleManager.get().adapterInfo())));
        reg.register(make(Specs.bt_paired, a -> Json.obj("result", BleManager.get().paired())));
        reg.register(make(Specs.bt_class, a -> Json.obj("result", BleManager.get().classOf(Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_profiles, a -> Json.obj("result", BleManager.get().profiles())));

        // bt_discover <- bt_discover / bt_discover_cancel
        reg.register(make(Specs.bt_discover, a -> "cancel".equals(Json.str(a, "action", "start"))
            ? Json.obj("result", BleManager.get().classicStop())
            : Json.obj("result", BleManager.get().classicStart())));

        // bt_pair <- bt_bond / bt_unbond / bt_unbond_cancel / bt_pair_confirm
        reg.register(make(Specs.bt_pair, a -> {
            String addr = Json.str(a, "addr", "");
            switch (Json.str(a, "action", "bond")) {
                case "unbond": return Json.obj("result", BleManager.get().unbond(addr));
                case "cancel": return Json.obj("result", BleManager.get().cancelBond(addr));
                case "confirm": return Json.obj("result", BleManager.get().pairConfirm(addr));
                default: return Json.obj("result", BleManager.get().bond(addr));
            }
        }));

        // ble_adv <- ble_adv / ble_adv_watch / ble_adv_stop
        reg.register(make(Specs.ble_adv, a -> {
            String act = Json.str(a, "action", "read");
            if ("watch".equals(act)) return Json.obj("result", BleManager.get().watch(true));
            if ("stop".equals(act)) return Json.obj("result", BleManager.get().watch(false));
            return Json.obj("result", BleManager.get().adv(Json.str(a, "addr", "")));
        }));

        reg.register(make(Specs.ble_beacon, a -> Json.obj("result", BleManager.get().beacons())));

        // ble_rssi <- ble_rssi / ble_rssi_poll
        reg.register(make(Specs.ble_rssi, a -> {
            int times = (int) Json.num(a, "times", 1);
            if (times > 1) {
                return Json.obj("result", GattConn.rssiPoll(Json.str(a, "addr", ""), times,
                    (int) Json.num(a, "gap_ms", 500)));
            }
            return Json.obj("result", GattConn.rssiAt(Json.str(a, "addr", "")));
        }));

        reg.register(make(Specs.ble_mtu, a -> Json.obj("result",
                GattConn.mtuAt(Json.str(a, "addr", ""), (int) Json.num(a, "mtu", 247)))));

        reg.register(make(Specs.ble_multi, a -> {
            String act = Json.str(a, "action", "list");
            String ad = Json.str(a, "addr", "");
            if ("connect".equals(act)) return Json.obj("result", GattConn.multiConnect(ad));
            if ("disconnect".equals(act)) return Json.obj("result", GattConn.multiDisconnect(ad));
            return Json.obj("result", GattConn.multiList());
        }));

        reg.register(make(Specs.gatt_refresh, a -> Json.obj("result", GattConn.refresh())));
        reg.register(make(Specs.bt_sdp, a -> Json.obj("result", BleManager.get().sdp(Json.str(a, "addr", "")))));

        // bt_spp <- bt_spp_connect / send / recv / close / state
        reg.register(make(Specs.bt_spp, a -> {
            switch (Json.str(a, "action", "state")) {
                case "connect":
                    return Json.obj("result", GattConn.sppConnect(
                        Json.str(a, "addr", ""), Json.str(a, "uuid", "")));
                case "send":
                    return Json.obj("result", GattConn.sppSend(
                        Json.str(a, "data", ""), Json.bool(a, "hex", false)));
                case "recv":
                    return Json.obj("result", GattConn.sppRecv((int) Json.num(a, "ms", 2000)));
                case "close":
                    return Json.obj("result", GattConn.sppClose());
                default:
                    return Json.obj("result", GattConn.sppState());
            }
        }));

        reg.register(make(Specs.bt_pin, a -> Json.obj("result",
                BleManager.get().pinSet(Json.str(a, "addr", ""), Json.str(a, "pin", "")))));

        reg.register(make(Specs.gatt_priority, a -> Json.obj("result",
                GattConn.priorityAt(Json.str(a, "addr", ""), Json.str(a, "mode", "balanced")))));

        // gatt_phy <- gatt_phy / gatt_phy_state
        reg.register(make(Specs.gatt_phy, a -> "state".equals(Json.str(a, "action", "set"))
            ? Json.obj("result", GattConn.phyState(Json.str(a, "addr", "")))
            : Json.obj("result", GattConn.phyAt(Json.str(a, "addr", ""),
                Json.str(a, "tx", "2m"), Json.str(a, "rx", "2m")))));

        // bt_adv <- bt_adv_start / bt_adv_stop / bt_adv_state
        reg.register(make(Specs.bt_adv, a -> {
            String act = Json.str(a, "action", "start");
            if ("stop".equals(act)) return Json.obj("result", BleManager.get().advStop());
            if ("state".equals(act)) return Json.obj("result", BleManager.get().advState());
            return Json.obj("result", BleManager.get().advStart(
                Json.str(a, "name", ""), Json.str(a, "svc_uuid", ""),
                Json.str(a, "manuf_hex", ""), Json.str(a, "mode", "low_latency"),
                Json.bool(a, "connectable", true), (int) Json.num(a, "timeout", 0)));
        }));

        // bt_server <- bt_server_open / notify / close / state
        reg.register(make(Specs.bt_server, a -> {
            switch (Json.str(a, "action", "state")) {
                case "open":
                    return Json.obj("result", BleManager.get().gattServer.serverOpen(
                        Json.str(a, "svc_uuid", ""), Json.str(a, "chr_uuid", "")));
                case "notify":
                    return Json.obj("result", BleManager.get().gattServer.serverNotify(Json.str(a, "hex", "")));
                case "close":
                    return Json.obj("result", BleManager.get().gattServer.serverClose());
                default:
                    return Json.obj("result", BleManager.get().gattServer.serverState());
            }
        }));
    }

}