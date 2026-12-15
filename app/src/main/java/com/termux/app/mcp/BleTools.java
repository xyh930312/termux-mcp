package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 蓝牙工具（30 个）：原 54 个按「一个动作一条」拆得太碎，24 个同类碎片合并成
 * 12 个带 {@code action} 的工具（扫描 / 广播 / 读写 / 通知 / 信号 / 配对 /
 * 经典发现 / SPP / 外设广播 / GATT 服务端 / PHY）。
 *
 * <p>合并只动入口：底层 McpBle 方法原样调用，参数默认值与合并前逐一对应。
 * 状态仍由 McpBle 的静态字段持有，本类只做「声明 + 路由」。</p>
 */
public final class BleTools {

    private final ToolContext ctx;

    public BleTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.ble_grant, a -> Json.obj("result", McpWeb.grant(ctx.context, McpBle.perms()))));
        reg.register(make(Specs.ble_status, a -> Json.obj("result", McpBle.info())));

        // ble_scan <- ble_scan / ble_stop / ble_scan_ex / ble_scan_filter
        reg.register(make(Specs.ble_scan, a -> {
            if ("stop".equals(Json.str(a, "action", "start"))) return Json.obj("result", McpBle.scanStop());
            int ms = (int) Json.num(a, "ms", 0);          // 0 = 未给，按分支取默认
            String mode = Json.str(a, "mode", "");
            String addr = Json.str(a, "addr", "");
            String svc = Json.str(a, "service", "");
            String name = Json.str(a, "name", "");
            int minRssi = (int) Json.num(a, "min_rssi", -999);
            if (!mode.isEmpty() || !addr.isEmpty()) {
                return Json.obj("result", McpBle.scanEx(mode.isEmpty() ? "low_latency" : mode,
                    ms > 0 ? ms : 6000, addr));
            }
            if (!svc.isEmpty() || !name.isEmpty() || minRssi != -999) {
                return Json.obj("result", McpBle.scanFiltered(ms > 0 ? ms : 5000, svc, name, minRssi));
            }
            return Json.obj("result", McpBle.scanBlocking(ms > 0 ? ms : 5000));
        }));

        reg.register(make(Specs.ble_devices, a -> Json.obj("result", McpBle.devicesText())));
        reg.register(make(Specs.ble_connect, a -> Json.obj("result", McpBle.connect(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_disconnect, a -> Json.obj("result", McpBle.disconnect())));
        reg.register(make(Specs.ble_services, a -> Json.obj("result", McpBle.servicesAt(Json.str(a, "addr", "")))));

        // ble_read <- ble_read / ble_desc_read
        reg.register(make(Specs.ble_read, a -> {
            String desc = Json.str(a, "desc", "");
            if (!desc.isEmpty()) {
                return Json.obj("result", McpBle.descReadAt(Json.str(a, "addr", ""),
                    Json.str(a, "service", ""), Json.str(a, "char", ""), desc));
            }
            return Json.obj("result", McpBle.readAt(Json.str(a, "addr", ""),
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
                return Json.obj("result", McpBle.descWriteAt(addr, svc, chr, desc, hex));
            }
            if (Json.bool(a, "long", false)) {
                return Json.obj("result", McpBle.writeLongAt(addr, svc, chr, hex));
            }
            return Json.obj("result", McpBle.writeAt(addr, svc, chr, hex, Json.num(a, "no_resp", 0) != 0));
        }));

        // ble_notify <- ble_notify / ble_notify_log
        reg.register(make(Specs.ble_notify, a -> {
            String act = Json.str(a, "action", "on");
            if ("log".equals(act)) {
                return Json.obj("result", McpBle.notifyLog(Json.bool(a, "clear", false)));
            }
            return Json.obj("result", McpBle.notifyAt(Json.str(a, "addr", ""),
                Json.str(a, "service", ""), Json.str(a, "char", ""), !"off".equals(act)));
        }));

        reg.register(make(Specs.ble_page, a -> Json.obj("result",
                McpWeb.blePage(ctx.context, (int) Json.num(a, "w", 340), (int) Json.num(a, "h", 480)),
                "showing", McpWeb.isShowing())));

        reg.register(make(Specs.bt_adapter, a -> Json.obj("result", McpBle.adapterInfo())));
        reg.register(make(Specs.bt_paired, a -> Json.obj("result", McpBle.paired())));
        reg.register(make(Specs.bt_class, a -> Json.obj("result", McpBle.classOf(Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_profiles, a -> Json.obj("result", McpBle.profiles())));

        // bt_discover <- bt_discover / bt_discover_cancel
        reg.register(make(Specs.bt_discover, a -> "cancel".equals(Json.str(a, "action", "start"))
            ? Json.obj("result", McpBle.classicStop())
            : Json.obj("result", McpBle.classicStart())));

        // bt_pair <- bt_bond / bt_unbond / bt_unbond_cancel / bt_pair_confirm
        reg.register(make(Specs.bt_pair, a -> {
            String addr = Json.str(a, "addr", "");
            switch (Json.str(a, "action", "bond")) {
                case "unbond": return Json.obj("result", McpBle.unbond(addr));
                case "cancel": return Json.obj("result", McpBle.cancelBond(addr));
                case "confirm": return Json.obj("result", McpBle.pairConfirm(addr));
                default: return Json.obj("result", McpBle.bond(addr));
            }
        }));

        // ble_adv <- ble_adv / ble_adv_watch / ble_adv_stop
        reg.register(make(Specs.ble_adv, a -> {
            String act = Json.str(a, "action", "read");
            if ("watch".equals(act)) return Json.obj("result", McpBle.watch(true));
            if ("stop".equals(act)) return Json.obj("result", McpBle.watch(false));
            return Json.obj("result", McpBle.adv(Json.str(a, "addr", "")));
        }));

        reg.register(make(Specs.ble_beacon, a -> Json.obj("result", McpBle.beacons())));

        // ble_rssi <- ble_rssi / ble_rssi_poll
        reg.register(make(Specs.ble_rssi, a -> {
            int times = (int) Json.num(a, "times", 1);
            if (times > 1) {
                return Json.obj("result", McpBle.rssiPoll(Json.str(a, "addr", ""), times,
                    (int) Json.num(a, "gap_ms", 500)));
            }
            return Json.obj("result", McpBle.rssiAt(Json.str(a, "addr", "")));
        }));

        reg.register(make(Specs.ble_mtu, a -> Json.obj("result",
                McpBle.mtuAt(Json.str(a, "addr", ""), (int) Json.num(a, "mtu", 247)))));

        reg.register(make(Specs.ble_multi, a -> {
            String act = Json.str(a, "action", "list");
            String ad = Json.str(a, "addr", "");
            if ("connect".equals(act)) return Json.obj("result", McpBle.multiConnect(ad));
            if ("disconnect".equals(act)) return Json.obj("result", McpBle.multiDisconnect(ad));
            return Json.obj("result", McpBle.multiList());
        }));

        reg.register(make(Specs.gatt_refresh, a -> Json.obj("result", McpBle.refresh())));
        reg.register(make(Specs.bt_sdp, a -> Json.obj("result", McpBle.sdp(Json.str(a, "addr", "")))));

        // bt_spp <- bt_spp_connect / send / recv / close / state
        reg.register(make(Specs.bt_spp, a -> {
            switch (Json.str(a, "action", "state")) {
                case "connect":
                    return Json.obj("result", McpBle.sppConnect(
                        Json.str(a, "addr", ""), Json.str(a, "uuid", "")));
                case "send":
                    return Json.obj("result", McpBle.sppSend(
                        Json.str(a, "data", ""), Json.bool(a, "hex", false)));
                case "recv":
                    return Json.obj("result", McpBle.sppRecv((int) Json.num(a, "ms", 2000)));
                case "close":
                    return Json.obj("result", McpBle.sppClose());
                default:
                    return Json.obj("result", McpBle.sppState());
            }
        }));

        reg.register(make(Specs.bt_pin, a -> Json.obj("result",
                McpBle.pinSet(Json.str(a, "addr", ""), Json.str(a, "pin", "")))));

        reg.register(make(Specs.gatt_priority, a -> Json.obj("result",
                McpBle.priorityAt(Json.str(a, "addr", ""), Json.str(a, "mode", "balanced")))));

        // gatt_phy <- gatt_phy / gatt_phy_state
        reg.register(make(Specs.gatt_phy, a -> "state".equals(Json.str(a, "action", "set"))
            ? Json.obj("result", McpBle.phyState(Json.str(a, "addr", "")))
            : Json.obj("result", McpBle.phyAt(Json.str(a, "addr", ""),
                Json.str(a, "tx", "2m"), Json.str(a, "rx", "2m")))));

        // bt_adv <- bt_adv_start / bt_adv_stop / bt_adv_state
        reg.register(make(Specs.bt_adv, a -> {
            String act = Json.str(a, "action", "start");
            if ("stop".equals(act)) return Json.obj("result", McpBle.advStop());
            if ("state".equals(act)) return Json.obj("result", McpBle.advState());
            return Json.obj("result", McpBle.advStart(
                Json.str(a, "name", ""), Json.str(a, "svc_uuid", ""),
                Json.str(a, "manuf_hex", ""), Json.str(a, "mode", "low_latency"),
                Json.bool(a, "connectable", true), (int) Json.num(a, "timeout", 0)));
        }));

        // bt_server <- bt_server_open / notify / close / state
        reg.register(make(Specs.bt_server, a -> {
            switch (Json.str(a, "action", "state")) {
                case "open":
                    return Json.obj("result", McpBle.serverOpen(
                        Json.str(a, "svc_uuid", ""), Json.str(a, "chr_uuid", "")));
                case "notify":
                    return Json.obj("result", McpBle.serverNotify(Json.str(a, "hex", "")));
                case "close":
                    return Json.obj("result", McpBle.serverClose());
                default:
                    return Json.obj("result", McpBle.serverState());
            }
        }));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}