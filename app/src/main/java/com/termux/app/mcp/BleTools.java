package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 蓝牙工具（54 个）：BLE 26 + 经典蓝牙 bt 24 + gatt 4，原实现在 McpBle。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 McpBle 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class BleTools {

    private final ToolContext ctx;

    public BleTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.ble_grant, a -> Json.obj("result", McpWeb.grant(ctx.context, McpBle.perms()))));
        reg.register(make(Specs.ble_status, a -> Json.obj("result", McpBle.info())));
        reg.register(make(Specs.ble_scan, a -> Json.obj("result",
                McpBle.scanBlocking((int) Json.num(a, "ms", 5000)))));
        reg.register(make(Specs.ble_stop, a -> Json.obj("result", McpBle.scanStop())));
        reg.register(make(Specs.ble_devices, a -> Json.obj("result", McpBle.devicesText())));
        reg.register(make(Specs.ble_connect, a -> Json.obj("result", McpBle.connect(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_disconnect, a -> Json.obj("result", McpBle.disconnect())));
        reg.register(make(Specs.ble_services, a -> Json.obj("result", McpBle.servicesAt(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_read, a -> Json.obj("result",
                McpBle.readAt(Json.str(a, "addr", ""), Json.str(a, "service", ""), Json.str(a, "char", "")))));
        reg.register(make(Specs.ble_write, a -> Json.obj("result",
                McpBle.writeAt(Json.str(a, "addr", ""), Json.str(a, "service", ""), Json.str(a, "char", ""),
                    Json.str(a, "hex", ""), Json.num(a, "no_resp", 0) != 0))));
        reg.register(make(Specs.ble_notify, a -> Json.obj("result",
                McpBle.notifyAt(Json.str(a, "addr", ""), Json.str(a, "service", ""), Json.str(a, "char", ""),
                    Json.num(a, "on", 1) != 0))));
        reg.register(make(Specs.bt_adapter, a -> Json.obj("result", McpBle.adapterInfo())));
        reg.register(make(Specs.bt_paired, a -> Json.obj("result", McpBle.paired())));
        reg.register(make(Specs.bt_class, a -> Json.obj("result", McpBle.classOf(Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_profiles, a -> Json.obj("result", McpBle.profiles())));
        reg.register(make(Specs.bt_discover, a -> Json.obj("result", McpBle.classicStart())));
        reg.register(make(Specs.bt_discover_cancel, a -> Json.obj("result", McpBle.classicStop())));
        reg.register(make(Specs.bt_bond, a -> Json.obj("result", McpBle.bond(Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_unbond, a -> Json.obj("result", McpBle.unbond(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_adv, a -> Json.obj("result", McpBle.adv(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_adv_watch, a -> Json.obj("result", McpBle.watch(Json.num(a, "on", 1) != 0))));
        reg.register(make(Specs.ble_adv_stop, a -> Json.obj("result", McpBle.watch(false))));
        reg.register(make(Specs.ble_beacon, a -> Json.obj("result", McpBle.beacons())));
        reg.register(make(Specs.ble_scan_filter, a -> Json.obj("result",
                McpBle.scanFiltered((int) Json.num(a, "ms", 5000),
                    Json.str(a, "service", ""), Json.str(a, "name", ""),
                    (int) Json.num(a, "min_rssi", -999)))));
        reg.register(make(Specs.ble_rssi, a -> Json.obj("result", McpBle.rssiAt(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_mtu, a -> Json.obj("result", McpBle.mtuAt(Json.str(a, "addr", ""), (int) Json.num(a, "mtu", 247)))));
        reg.register(make(Specs.ble_desc_read, a -> Json.obj("result",
                McpBle.descReadAt(Json.str(a, "addr", ""), Json.str(a, "service", ""),
                    Json.str(a, "char", ""), Json.str(a, "desc", "")))));
        reg.register(make(Specs.ble_desc_write, a -> Json.obj("result",
                McpBle.descWriteAt(Json.str(a, "addr", ""), Json.str(a, "service", ""),
                    Json.str(a, "char", ""), Json.str(a, "desc", ""), Json.str(a, "hex", "")))));
        reg.register(make(Specs.ble_multi, a -> {
                String act = Json.str(a, "action", "list");
                String ad = Json.str(a, "addr", "");
                if ("connect".equals(act)) return Json.obj("result", McpBle.multiConnect(ad));
                if ("disconnect".equals(act)) return Json.obj("result", McpBle.multiDisconnect(ad));
                return Json.obj("result", McpBle.multiList());
            }));
        reg.register(make(Specs.ble_notify_log, a -> Json.obj("result",
                McpBle.notifyLog(Json.bool(a, "clear", false)))));
        reg.register(make(Specs.gatt_refresh, a -> Json.obj("result", McpBle.refresh())));
        reg.register(make(Specs.bt_sdp, a -> Json.obj("result", McpBle.sdp(Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_spp_connect, a -> Json.obj("result",
                McpBle.sppConnect(Json.str(a, "addr", ""), Json.str(a, "uuid", "")))));
        reg.register(make(Specs.bt_spp_send, a -> Json.obj("result",
                McpBle.sppSend(Json.str(a, "data", ""), Json.bool(a, "hex", false)))));
        reg.register(make(Specs.bt_spp_recv, a -> Json.obj("result",
                McpBle.sppRecv((int) Json.num(a, "ms", 2000)))));
        reg.register(make(Specs.bt_spp_close, a -> Json.obj("result", McpBle.sppClose())));
        reg.register(make(Specs.bt_spp_state, a -> Json.obj("result", McpBle.sppState())));
        reg.register(make(Specs.bt_pin, a -> Json.obj("result",
                McpBle.pinSet(Json.str(a, "addr", ""), Json.str(a, "pin", "")))));
        reg.register(make(Specs.bt_pair_confirm, a -> Json.obj("result",
                McpBle.pairConfirm(Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_unbond_cancel, a -> Json.obj("result",
                McpBle.cancelBond(Json.str(a, "addr", "")))));
        reg.register(make(Specs.gatt_priority, a -> Json.obj("result",
                McpBle.priorityAt(Json.str(a, "addr", ""), Json.str(a, "mode", "balanced")))));
        reg.register(make(Specs.gatt_phy, a -> Json.obj("result",
                McpBle.phyAt(Json.str(a, "addr", ""), Json.str(a, "tx", "2m"), Json.str(a, "rx", "2m")))));
        reg.register(make(Specs.gatt_phy_state, a -> Json.obj("result",
                McpBle.phyState(Json.str(a, "addr", "")))));
        reg.register(make(Specs.ble_rssi_poll, a -> Json.obj("result",
                McpBle.rssiPoll(Json.str(a, "addr", ""), (int) Json.num(a, "times", 10),
                    (int) Json.num(a, "gap_ms", 500)))));
        reg.register(make(Specs.ble_write_long, a -> Json.obj("result",
                McpBle.writeLongAt(Json.str(a, "addr", ""), Json.str(a, "service", ""),
                    Json.str(a, "char", ""), Json.str(a, "hex", "")))));
        reg.register(make(Specs.ble_scan_ex, a -> Json.obj("result",
                McpBle.scanEx(Json.str(a, "mode", "low_latency"), (int) Json.num(a, "ms", 6000),
                    Json.str(a, "addr", "")))));
        reg.register(make(Specs.bt_adv_start, a -> Json.obj("result",
                McpBle.advStart(Json.str(a, "name", ""), Json.str(a, "svc_uuid", ""),
                    Json.str(a, "manuf_hex", ""), Json.str(a, "mode", "low_latency"),
                    Json.bool(a, "connectable", true), (int) Json.num(a, "timeout", 0)))));
        reg.register(make(Specs.bt_adv_stop, a -> Json.obj("result", McpBle.advStop())));
        reg.register(make(Specs.bt_adv_state, a -> Json.obj("result", McpBle.advState())));
        reg.register(make(Specs.bt_server_open, a -> Json.obj("result",
                McpBle.serverOpen(Json.str(a, "svc_uuid", ""), Json.str(a, "chr_uuid", "")))));
        reg.register(make(Specs.bt_server_notify, a -> Json.obj("result",
                McpBle.serverNotify(Json.str(a, "hex", "")))));
        reg.register(make(Specs.bt_server_close, a -> Json.obj("result", McpBle.serverClose())));
        reg.register(make(Specs.bt_server_state, a -> Json.obj("result", McpBle.serverState())));
        reg.register(make(Specs.ble_page, a -> Json.obj("result",
                McpWeb.blePage(ctx.context, (int) Json.num(a, "w", 340), (int) Json.num(a, "h", 480)),
                "showing", McpWeb.isShowing())));
    }

    private Tool make(final McpToolSpec spec, final Call call) {
        return new Tool() {
            public McpToolSpec spec() { return spec; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError { return call.run(a); }
        };
    }

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}
