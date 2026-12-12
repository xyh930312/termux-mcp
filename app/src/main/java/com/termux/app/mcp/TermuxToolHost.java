package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 十四个工具的实现。读文件的默认行为、列目录用 lstat、危险命令拦截都在这里。
 * 参数错误统一 -32602，执行失败 -32001，未知工具 -32601。
 */
public final class TermuxToolHost implements McpToolSpec.Host {

    private static final int MAX_FILE = 4 * 1024 * 1024;

    private final Context context;
    private final long defaultTimeoutMs;
    private final long maxTimeoutMs;
    private final boolean allowDangerous;
    private final List<String> roots;

    private final Map<String, String> lastOutput = new ConcurrentHashMap<>();

    /** 最近一次 listTools() 的数量，服务页的 TOOLS 读数直接读它。 */
    public static volatile int LAST_COUNT = 0;

    // 每个工具自己的调用次数与累计耗时，工具页那三块统计和详情页都读这里
    private static final java.util.Map<String, Integer> CALLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Long> COSTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Integer> FAILS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger ERRORS = new java.util.concurrent.atomic.AtomicInteger();

    public static int callsOf(String name) {
        Integer v = CALLS.get(name);
        return v == null ? 0 : v;
    }

    /** 单个工具的失败次数（与 callsOf 同源，详情页成功率用）。 */
    public static int errorsOf(String name) {
        Integer v = FAILS.get(name);
        return v == null ? 0 : v;
    }

    public static long avgOf(String name) {
        Integer n = CALLS.get(name);
        Long ms = COSTS.get(name);
        if (n == null || n == 0 || ms == null) return 0;
        return ms / n;
    }

    /** 各工具调用次数快照，供统计页排行用（不依赖是否拿到了工具清单）。 */
    public static java.util.Map<String, Integer> callsSnapshot() {
        return new java.util.HashMap<String, Integer>(CALLS);
    }

    /** 各工具失败次数快照：错误分布与 CALLS/SUCCESS 同源，不再从日志环里数。 */
    public static java.util.Map<String, Integer> failsSnapshot() {
        return new java.util.HashMap<String, Integer>(FAILS);
    }

    public static int totalCalls() {
        int sum = 0;
        for (Integer v : CALLS.values()) sum += v == null ? 0 : v;
        return sum;
    }

    /** 累计失败的工具调用数（与 totalCalls 同源，不受日志环形缓冲影响）。 */
    public static int totalErrors() {
        return ERRORS.get();
    }

    /**
     * 清空"本次运行"的计数。{@link StatsStore} 里跨重启的历史累计不动——
     * 日志页的「清空」要能真的把眼前这些数清掉，否则按了没反应像坏了。
     */
    public static void clearStats() {
        CALLS.clear();
        COSTS.clear();
        FAILS.clear();
        ERRORS.set(0);
    }

    public static long totalAvg() {
        long ms = 0;
        int n = 0;
        for (java.util.Map.Entry<String, Long> e : COSTS.entrySet()) {
            ms += e.getValue();
            n += callsOf(e.getKey());
        }
        return n == 0 ? 0 : ms / n;
    }

    private static void recordStat(String name, long ms) {
        CALLS.merge(name, 1, Integer::sum);
        COSTS.merge(name, ms, Long::sum);
    }

    public TermuxToolHost(Context context, long defaultTimeoutMs, long maxTimeoutMs,
                          boolean allowDangerous, List<String> roots) {
        this.context = context;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.maxTimeoutMs = maxTimeoutMs;
        this.allowDangerous = allowDangerous;
        this.roots = roots;
        McpBle.init(context);
        // 渐进重构：已迁移的工具由 ToolRegistry 提供，未迁移的仍走下方 switch 兜底。
        this.registry = AllTools.build(context, defaultTimeoutMs, maxTimeoutMs, allowDangerous, roots);
    }

    private final ToolRegistry registry;

    // ------------------------------------------------------------ 清单

    @Override
    public List<McpToolSpec> listTools() {
        List<McpToolSpec> t = new ArrayList<>(registry.list());
        t.add(Specs.job_list);
        t.add(Specs.web_show);
        t.add(Specs.web_size);
        t.add(Specs.web_min);
        t.add(Specs.web_hide);
        t.add(Specs.web_focus);
        t.add(Specs.ble_grant);
        t.add(Specs.ble_status);
        t.add(Specs.ble_scan);
        t.add(Specs.ble_stop);
        t.add(Specs.ble_devices);
        t.add(Specs.ble_connect);
        t.add(Specs.ble_disconnect);
        t.add(Specs.ble_services);
        t.add(Specs.ble_read);
        t.add(Specs.ble_write);
        t.add(Specs.ble_notify);
        t.add(Specs.ble_page);

        // ---------------- 全量版：经典蓝牙 / 广播解析 / 连接增强 ----------------
        t.add(Specs.bt_adapter);
        t.add(Specs.bt_paired);
        t.add(Specs.bt_class);
        t.add(Specs.bt_profiles);
        t.add(Specs.bt_discover);
        t.add(Specs.bt_discover_cancel);
        t.add(Specs.bt_bond);
        t.add(Specs.bt_unbond);
        t.add(Specs.ble_adv);
        t.add(Specs.ble_adv_watch);
        t.add(Specs.ble_adv_stop);
        t.add(Specs.ble_beacon);
        t.add(Specs.ble_scan_filter);
        t.add(Specs.ble_rssi);
        t.add(Specs.ble_mtu);
        t.add(Specs.ble_desc_read);
        t.add(Specs.ble_desc_write);
        t.add(Specs.ble_multi);
        t.add(Specs.ble_notify_log);
        t.add(Specs.gatt_refresh);

        // ---------------- 第三轮：补齐经典蓝牙 / 外设 / 调优 ----------------
        t.add(Specs.bt_sdp);
        t.add(Specs.bt_spp_connect);
        t.add(Specs.bt_spp_send);
        t.add(Specs.bt_spp_recv);
        t.add(Specs.bt_spp_close);
        t.add(Specs.bt_spp_state);
        t.add(Specs.bt_pin);
        t.add(Specs.bt_pair_confirm);
        t.add(Specs.bt_unbond_cancel);
        t.add(Specs.gatt_priority);
        t.add(Specs.gatt_phy);
        t.add(Specs.gatt_phy_state);
        t.add(Specs.ble_rssi_poll);
        t.add(Specs.ble_write_long);
        t.add(Specs.ble_scan_ex);
        t.add(Specs.bt_adv_start);
        t.add(Specs.bt_adv_stop);
        t.add(Specs.bt_adv_state);
        t.add(Specs.bt_server_open);
        t.add(Specs.bt_server_notify);
        t.add(Specs.bt_server_close);
        t.add(Specs.bt_server_state);
        t.add(Specs.web_ua);
        t.add(Specs.web_back);
        t.add(Specs.web_forward);
        t.add(Specs.web_reload);
        t.add(Specs.web_info);
        t.add(Specs.web_console);
        t.add(Specs.web_downloads);
        t.add(Specs.web_grant);
        t.add(Specs.web_nav);
        t.add(Specs.web_js);
        McpUsb.register(t);
        McpAdb.register(t);

        if (context != null) {
            java.util.Set<String> off = McpPrefs.getDisabledTools(context);
            if (!off.isEmpty()) {
                List<McpToolSpec> kept = new ArrayList<>();
                for (McpToolSpec one : t) {
                    if (!off.contains(one.name)) kept.add(one);
                }
                t = kept;
            }
        }
        LAST_COUNT = t.size();
        return t;
    }

    @Override
    public String[] recentCalls() {
        return com.termux.shared.mcp.HttpMcpServer.RecentCalls.snapshot();
    }

    // ------------------------------------------------------------ 分发

    @Override
    public String callTool(String name, Map<String, Object> args) throws McpToolSpec.McpError {
        long t0 = System.currentTimeMillis();
        try {
            String out = callToolInner(name, args);
            long cost = System.currentTimeMillis() - t0;
            recordStat(name, cost);
            if (name.startsWith("fs_") && args != null) {
                String path = Json.str(args, "path", Json.str(args, "from", ""));
                BridgeLog.detail("path=" + path);
            }
            return out;
        } catch (McpToolSpec.McpError e) {
            recordStat(name, System.currentTimeMillis() - t0);
            ERRORS.incrementAndGet();
            FAILS.merge(name, 1, Integer::sum);
            BridgeLog.detailFail(e.getMessage());
            throw e;
        }
    }

    private String callToolInner(String name, Map<String, Object> args) throws McpToolSpec.McpError {
        if (context != null && McpPrefs.getDisabledTools(context).contains(name)) {
            throw new McpToolSpec.McpError(-32602, "工具已停用: " + name);
        }
        // 已迁移到 ToolSet 的工具走新架构（行为等价，逐字提取）；其余走下方 switch
        Tool migrated = registry.get(name);
        if (migrated != null) return migrated.call(args);
        switch (name) {
            case "job_list": return McpJobs.listJson();
            case "usb_list": return McpUsb.list(context);
            case "usb_open": return McpUsb.open(context,
                Json.num(args, "device_id", -1), (int) Json.num(args, "vid", 0),
                (int) Json.num(args, "pid", 0), (int) Json.num(args, "timeout_ms", 25000));
            case "usb_close": return McpUsb.close();
            case "usb_claim": return McpUsb.claim(Json.num(args, "interface_id", -1),
                Json.bool(args, "force", true));
            case "usb_release": return McpUsb.release(Json.num(args, "interface_id", -1));
            case "usb_control": return McpUsb.control(Json.num(args, "request_type", 0x80),
                Json.num(args, "request", 0), Json.num(args, "value", 0),
                Json.num(args, "index", 0), Json.str(args, "data_hex", ""),
                (int) Json.num(args, "length", 0), (int) Json.num(args, "timeout_ms", 1000));
            case "usb_bulk": return McpUsb.bulk((int) Json.num(args, "endpoint", -1),
                Json.str(args, "hex", ""), (int) Json.num(args, "length", 0),
                (int) Json.num(args, "timeout_ms", 1000), false);
            case "usb_interrupt": return McpUsb.bulk((int) Json.num(args, "endpoint", -1),
                Json.str(args, "hex", ""), (int) Json.num(args, "length", 0),
                (int) Json.num(args, "timeout_ms", 1000), true);
            case "usb_monitor": return McpUsb.monitor(Json.bool(args, "clear", false));
            case "adb_connect": return McpAdb.connect(context,
                (int) Json.num(args, "device_id", -1), (int) Json.num(args, "timeout_ms", 30000));
            case "adb_status": return McpAdb.status();
            case "adb_shell": return Json.obj("output",
                McpAdb.shell(Json.str(args, "command", ""), (int) Json.num(args, "timeout_ms", 30000)));
            case "adb_push": return McpAdb.push(Json.str(args, "local", ""),
                Json.str(args, "remote", ""), (int) Json.num(args, "mode", 0100644),
                (int) Json.num(args, "timeout_ms", 120000));
            case "adb_pull": return McpAdb.pull(Json.str(args, "remote", ""),
                Json.str(args, "local", ""), (int) Json.num(args, "timeout_ms", 120000));
            case "adb_ls": return McpAdb.ls(Json.str(args, "path", "/sdcard"),
                (int) Json.num(args, "timeout_ms", 30000));
            case "adb_stat": return McpAdb.stat(Json.str(args, "path", ""),
                (int) Json.num(args, "timeout_ms", 30000));
            case "adb_install": return McpAdb.install(Json.str(args, "apk", ""),
                Json.bool(args, "reinstall", true), (int) Json.num(args, "timeout_ms", 180000));
            case "adb_screencap": return McpAdb.screencap(Json.str(args, "local", ""),
                (int) Json.num(args, "timeout_ms", 60000));
            case "adb_close": return McpAdb.close();
            case "web_show": return Json.obj("result", context == null ? "无 Context"
                : McpWeb.show(context, Json.str(args, "url", ""),
                    (int) Json.num(args, "w", 320), (int) Json.num(args, "h", 180),
                    (int) Json.num(args, "x", -1), (int) Json.num(args, "y", -1),
                    Json.num(args, "bar", 1) != 0,
                    (int) Json.num(args, "radius", 16),
                    Json.num(args, "close", 1) != 0,
                    Json.num(args, "min", 1) != 0,
                    Json.num(args, "resize", 1) != 0,
                    Json.num(args, "focus", 1) != 0,
                    accentArg(args),
                    "px".equalsIgnoreCase(Json.str(args, "xy_unit", "dp"))),
                "showing", McpWeb.isShowing(), "minimized", McpWeb.isMinimized());
            case "web_size": return Json.obj("result",
                McpWeb.setSize((int) Json.num(args, "w", 320), (int) Json.num(args, "h", 180)),
                "showing", McpWeb.isShowing());
            case "web_min": return Json.obj("result", Json.num(args, "on", 1) != 0
                    ? McpWeb.minimize() : McpWeb.restore(),
                "showing", McpWeb.isShowing(), "minimized", McpWeb.isMinimized());
            case "web_hide": return Json.obj("result", McpWeb.hide(),
                "showing", McpWeb.isShowing());
            case "web_focus": return Json.obj("result", Json.num(args, "on", 1) != 0
                    ? McpWeb.focus() : McpWeb.blur(),
                "showing", McpWeb.isShowing());
            case "web_nav": return Json.obj("result", McpWeb.nav(Json.str(args, "url", "")),
                "showing", McpWeb.isShowing());
            case "web_back": return Json.obj("result", McpWeb.back(),
                "showing", McpWeb.isShowing());
            case "web_forward": return Json.obj("result", McpWeb.forward(),
                "showing", McpWeb.isShowing());
            case "web_reload": return Json.obj("result", McpWeb.reload(),
                "showing", McpWeb.isShowing());
            case "web_info": return Json.obj("result", McpWeb.info(),
                "showing", McpWeb.isShowing());
            case "ble_grant": return Json.obj("result", McpWeb.grant(context, McpBle.perms()));
            case "ble_status": return Json.obj("result", McpBle.info());
            case "ble_scan": return Json.obj("result",
                McpBle.scanBlocking((int) Json.num(args, "ms", 5000)));
            case "ble_stop": return Json.obj("result", McpBle.scanStop());
            case "ble_devices": return Json.obj("result", McpBle.devicesText());
            case "ble_connect": return Json.obj("result", McpBle.connect(Json.str(args, "addr", "")));
            case "ble_disconnect": return Json.obj("result", McpBle.disconnect());
            case "ble_services": return Json.obj("result", McpBle.servicesAt(Json.str(args, "addr", "")));
            case "ble_read": return Json.obj("result",
                McpBle.readAt(Json.str(args, "addr", ""), Json.str(args, "service", ""), Json.str(args, "char", "")));
            case "ble_write": return Json.obj("result",
                McpBle.writeAt(Json.str(args, "addr", ""), Json.str(args, "service", ""), Json.str(args, "char", ""),
                    Json.str(args, "hex", ""), Json.num(args, "no_resp", 0) != 0));
            case "ble_notify": return Json.obj("result",
                McpBle.notifyAt(Json.str(args, "addr", ""), Json.str(args, "service", ""), Json.str(args, "char", ""),
                    Json.num(args, "on", 1) != 0));

            // ---------------- 全量版新增 ----------------
            case "bt_adapter": return Json.obj("result", McpBle.adapterInfo());
            case "bt_paired": return Json.obj("result", McpBle.paired());
            case "bt_class": return Json.obj("result", McpBle.classOf(Json.str(args, "addr", "")));
            case "bt_profiles": return Json.obj("result", McpBle.profiles());
            case "bt_discover": return Json.obj("result", McpBle.classicStart());
            case "bt_discover_cancel": return Json.obj("result", McpBle.classicStop());
            case "bt_bond": return Json.obj("result", McpBle.bond(Json.str(args, "addr", "")));
            case "bt_unbond": return Json.obj("result", McpBle.unbond(Json.str(args, "addr", "")));
            case "ble_adv": return Json.obj("result", McpBle.adv(Json.str(args, "addr", "")));
            case "ble_adv_watch": return Json.obj("result", McpBle.watch(Json.num(args, "on", 1) != 0));
            case "ble_adv_stop": return Json.obj("result", McpBle.watch(false));
            case "ble_beacon": return Json.obj("result", McpBle.beacons());
            case "ble_scan_filter": return Json.obj("result",
                McpBle.scanFiltered((int) Json.num(args, "ms", 5000),
                    Json.str(args, "service", ""), Json.str(args, "name", ""),
                    (int) Json.num(args, "min_rssi", -999)));
            case "ble_rssi": return Json.obj("result", McpBle.rssiAt(Json.str(args, "addr", "")));
            case "ble_mtu": return Json.obj("result", McpBle.mtuAt(Json.str(args, "addr", ""), (int) Json.num(args, "mtu", 247)));
            case "ble_desc_read": return Json.obj("result",
                McpBle.descReadAt(Json.str(args, "addr", ""), Json.str(args, "service", ""),
                    Json.str(args, "char", ""), Json.str(args, "desc", "")));
            case "ble_desc_write": return Json.obj("result",
                McpBle.descWriteAt(Json.str(args, "addr", ""), Json.str(args, "service", ""),
                    Json.str(args, "char", ""), Json.str(args, "desc", ""), Json.str(args, "hex", "")));
            case "ble_multi": {
                String act = Json.str(args, "action", "list");
                String ad = Json.str(args, "addr", "");
                if ("connect".equals(act)) return Json.obj("result", McpBle.multiConnect(ad));
                if ("disconnect".equals(act)) return Json.obj("result", McpBle.multiDisconnect(ad));
                return Json.obj("result", McpBle.multiList());
            }
            case "ble_notify_log": return Json.obj("result",
                McpBle.notifyLog(Json.bool(args, "clear", false)));
            case "gatt_refresh": return Json.obj("result", McpBle.refresh());
            case "bt_sdp": return Json.obj("result", McpBle.sdp(Json.str(args, "addr", "")));
            case "bt_spp_connect": return Json.obj("result",
                McpBle.sppConnect(Json.str(args, "addr", ""), Json.str(args, "uuid", "")));
            case "bt_spp_send": return Json.obj("result",
                McpBle.sppSend(Json.str(args, "data", ""), Json.bool(args, "hex", false)));
            case "bt_spp_recv": return Json.obj("result",
                McpBle.sppRecv((int) Json.num(args, "ms", 2000)));
            case "bt_spp_close": return Json.obj("result", McpBle.sppClose());
            case "bt_spp_state": return Json.obj("result", McpBle.sppState());
            case "bt_pin": return Json.obj("result",
                McpBle.pinSet(Json.str(args, "addr", ""), Json.str(args, "pin", "")));
            case "bt_pair_confirm": return Json.obj("result",
                McpBle.pairConfirm(Json.str(args, "addr", "")));
            case "bt_unbond_cancel": return Json.obj("result",
                McpBle.cancelBond(Json.str(args, "addr", "")));
            case "gatt_priority": return Json.obj("result",
                McpBle.priorityAt(Json.str(args, "addr", ""), Json.str(args, "mode", "balanced")));
            case "gatt_phy": return Json.obj("result",
                McpBle.phyAt(Json.str(args, "addr", ""), Json.str(args, "tx", "2m"), Json.str(args, "rx", "2m")));
            case "gatt_phy_state": return Json.obj("result",
                McpBle.phyState(Json.str(args, "addr", "")));
            case "ble_rssi_poll": return Json.obj("result",
                McpBle.rssiPoll(Json.str(args, "addr", ""), (int) Json.num(args, "times", 10),
                    (int) Json.num(args, "gap_ms", 500)));
            case "ble_write_long": return Json.obj("result",
                McpBle.writeLongAt(Json.str(args, "addr", ""), Json.str(args, "service", ""),
                    Json.str(args, "char", ""), Json.str(args, "hex", "")));
            case "ble_scan_ex": return Json.obj("result",
                McpBle.scanEx(Json.str(args, "mode", "low_latency"), (int) Json.num(args, "ms", 6000),
                    Json.str(args, "addr", "")));
            case "bt_adv_start": return Json.obj("result",
                McpBle.advStart(Json.str(args, "name", ""), Json.str(args, "svc_uuid", ""),
                    Json.str(args, "manuf_hex", ""), Json.str(args, "mode", "low_latency"),
                    Json.bool(args, "connectable", true), (int) Json.num(args, "timeout", 0)));
            case "bt_adv_stop": return Json.obj("result", McpBle.advStop());
            case "bt_adv_state": return Json.obj("result", McpBle.advState());
            case "bt_server_open": return Json.obj("result",
                McpBle.serverOpen(Json.str(args, "svc_uuid", ""), Json.str(args, "chr_uuid", "")));
            case "bt_server_notify": return Json.obj("result",
                McpBle.serverNotify(Json.str(args, "hex", "")));
            case "bt_server_close": return Json.obj("result", McpBle.serverClose());
            case "bt_server_state": return Json.obj("result", McpBle.serverState());
            case "ble_page": return Json.obj("result",
                McpWeb.blePage(context, (int) Json.num(args, "w", 340), (int) Json.num(args, "h", 480)),
                "showing", McpWeb.isShowing());
            case "web_ua": return Json.obj("result",
                McpWeb.setUa(Json.str(args, "ua", "default")),
                "showing", McpWeb.isShowing());
            case "web_console": return Json.obj("result",
                McpWeb.console(Json.bool(args, "clear", false)),
                "showing", McpWeb.isShowing());
            case "web_downloads": return Json.obj("result", McpWeb.downloads(),
                "showing", McpWeb.isShowing());
            case "web_grant": return Json.obj("result", McpWeb.grant(context, permList(Json.str(args, "values", ""))),
                "showing", McpWeb.isShowing());
            case "web_js": return Json.obj("result", McpWeb.js(Json.str(args, "js", "")),
                "showing", McpWeb.isShowing());
            default:
                throw new McpToolSpec.McpError(-32601, "未知工具: " + name);
        }
    }

    /** web_grant 的 "camera,audio,location" → Android 权限数组。 */
    private static String[] permList(String values) {
        if (values == null || values.trim().isEmpty()) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String raw : values.split("[,，\\s]+")) {
            String v = raw.trim().toLowerCase();
            if (v.isEmpty()) continue;
            if (v.equals("camera")) out.add(android.Manifest.permission.CAMERA);
            else if (v.equals("audio") || v.equals("mic") || v.equals("microphone"))
                out.add(android.Manifest.permission.RECORD_AUDIO);
            else if (v.equals("location") || v.equals("gps")) {
                out.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
                out.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
            }
        }
        return out.toArray(new String[0]);
    }

    /** accent 参数：支持 "#RRGGBB" / 颜色名 / 十进制整数；解析不出来返回 0（沿用默认深色）。 */
    private static int accentArg(Map<String, Object> args) {
        Object v = args == null ? null : args.get("accent");
        if (v == null) return 0;
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            if (n <= 0) return 0;
            return n <= 0xFFFFFFL ? (int) (n | 0xFF000000L) : (int) n;
        }
        String s = String.valueOf(v).trim();
        if (s.matches("[0-9]{7,9}")) {
            try {
                return (int) (Long.parseLong(s) | 0xFF000000L);
            } catch (Throwable ignored) {
            }
        }
        return McpWeb.parseColor(s);
    }

    // ------------------------------------------------------------ 命令


    private long clampTimeout(long v) {
        if (v <= 0) return defaultTimeoutMs;
        return Math.min(v, maxTimeoutMs);
    }

    private static final java.util.regex.Pattern SPLIT_CMDS =
        java.util.regex.Pattern.compile("\\s*(?:;|&&|\\|\\||\\n)\\s*");

    /**
     * 没有开「允许高危命令」时拦下这些；开了就全放行。
     *
     * <p>旧实现是 8 条子串 contains：{@code rm -fr /}、{@code rm -rf ~}、
     * {@code cd / && rm -rf *} 都能绕过，而 {@code rm -rf /data/data/.../tmp}
     * 这种日常操作反而被误拦。现在改成按 ; && || 切段、再逐词判断"参数 + 目标"。</p>
     */
    private void checkDangerous(String cmd) throws McpToolSpec.McpError {
        if (allowDangerous) return;
        String low = cmd == null ? "" : cmd.toLowerCase(java.util.Locale.ROOT);
        for (String seg : SPLIT_CMDS.split(low)) {
            String s = seg.trim();
            if (s.isEmpty()) continue;
            String[] tok = s.split("\\s+");

            for (String t : tok) {
                if (t.equals("mkfs") || t.startsWith("mkfs.") || t.equals("fdisk")
                    || t.equals("reboot") || t.equals("shutdown") || t.equals("halt")
                    || t.equals("poweroff") || t.equals("wipe")) {
                    throw blocked("会破坏分区或直接关机/重启（" + t + "）");
                }
            }
            if (s.contains("dd ") && (s.contains("of=/dev/") || s.contains("of=/proc/"))) {
                throw blocked("dd 直接写裸设备");
            }
            if (s.contains(":(){") || s.contains(":(){:|:&};:")) {
                throw blocked("fork 炸弹");
            }

            int rmAt = -1;
            for (int i = 0; i < tok.length; i++) {
                if (tok[i].equals("rm") || tok[i].endsWith("/rm")) {
                    rmAt = i;
                    break;
                }
            }
            if (rmAt >= 0) {
                boolean rec = false;
                boolean force = false;
                for (int i = rmAt + 1; i < tok.length; i++) {
                    String t = tok[i];
                    if (t.equals("--recursive")) {
                        rec = true;
                    } else if (t.equals("--force")) {
                        force = true;
                    } else if (t.startsWith("-")) {
                        if (t.contains("r")) rec = true;
                        if (t.contains("f")) force = true;
                    } else if (rec || force) {
                        if (t.equals("/") || t.equals("/*") || t.equals("~") || t.equals("~/")
                            || t.equals("$home") || t.equals("$home/") || t.equals("${home}")
                            || t.equals("/data") || t.equals("/system") || t.equals("/sdcard")
                            || t.equals("/storage")) {
                            throw blocked("递归删除指向 " + t);
                        }
                    }
                }
            }

            if (tok[0].equals("mv") && tok.length > 1
                && (tok[1].equals("/") || tok[1].equals("~"))) {
                throw blocked("mv 搬动根目录/家目录");
            }
            if (tok[0].equals("find") && s.contains(" -delete")
                && (s.startsWith("find / ") || s.contains("find / -"))) {
                throw blocked("find / -delete 扫根目录");
            }
            if (tok[0].equals("chmod") && s.contains("777")
                && (s.endsWith(" /") || s.endsWith(" /*"))) {
                throw blocked("chmod 777 根目录");
            }
        }
    }

    private McpToolSpec.McpError blocked(String what) {
        return new McpToolSpec.McpError(-32001, "已拦截高危操作：" + what
            + "。这是防手滑，不是安全边界；确要执行请在设置里打开「允许高危命令」。");
    }



    private McpShell.Session requireSession(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "session_id", "");
        McpShell.Session s = McpShell.session(id);
        if (s == null) throw new McpToolSpec.McpError(-32602, "没有这个会话: " + id);
        return s;
    }





    // ------------------------------------------------------------ 文件

    private File requireFile(Map<String, Object> args, String key) throws McpToolSpec.McpError {
        String path = Json.str(args, key, "");
        if (path.isEmpty()) throw new McpToolSpec.McpError(-32602, key + " 不能为空");
        if (path.equals("~")) path = TermuxEnv.HOME;
        else if (path.startsWith("~/")) path = TermuxEnv.HOME + path.substring(1);
        else if (!path.startsWith("/")) path = TermuxEnv.HOME + "/" + path;
        File f = new File(path);
        checkRoot(f);
        return f;
    }

    /**
     * 真正的越界检查。以前 {@code roots} 只在构造函数里赋过一次值就再没人读，
     * 所谓"只能访问家目录"从来没生效过。这里按规范路径比对，
     * 顺带把 /sdcard 这类软链解析成 /storage/emulated/0，不然它会被当成非法目录。
     */
    /** 三处构造 host 的地方都该用这一份，否则工具清单和实际可访问范围又会不一致。 */
    public static java.util.List<String> defaultRoots() {
        java.util.List<String> r = new java.util.ArrayList<String>();
        r.add(TermuxEnv.HOME);
        r.add(TermuxEnv.PREFIX);
        r.add("/data/data/com.termux");
        r.add("/sdcard");
        r.add("/storage/emulated/0");
        r.add("/data/local/tmp");
        return r;
    }

    private void checkRoot(File f) throws McpToolSpec.McpError {
        if (roots == null || roots.isEmpty()) return;
        String real = canonical(f.getPath());
        for (String r : roots) {
            String rr = canonical(r);
            if (real.equals(rr) || real.startsWith(rr.endsWith("/") ? rr : rr + "/")) return;
        }
        throw new McpToolSpec.McpError(-32001, "路径越界: " + TermuxEnv.pretty(f.getPath())
            + "\n允许的范围: " + android.text.TextUtils.join("、", roots));
    }

    private static String canonical(String p) {
        try {
            return new File(p).getCanonicalPath();
        } catch (Throwable e) {
            return new File(p).getAbsolutePath();
        }
    }




    private static String decodeUtf8(byte[] buf) {
        try {
            java.nio.charset.CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE);
            java.nio.CharBuffer cb = java.nio.CharBuffer.allocate(buf.length + 16);
            dec.decode(java.nio.ByteBuffer.wrap(buf), cb, true);
            dec.flush(cb);
            cb.flip();
            return cb.toString();
        } catch (Throwable e) {
            return new String(buf, StandardCharsets.UTF_8);
        }
    }

    private static String typeOf(File f) {
        if (Files.isSymbolicLink(f.toPath())) return "link";
        if (f.isDirectory()) return "dir";
        if (f.isFile()) return "file";
        return "other";
    }

    /** 符号链接报自己的长度，不跟到目标——之前就是这个坑把 [ 显示成 1.3MB 文件。 */
    private static long lstatSize(File f) {
        try {
            Object v = Files.getAttribute(f.toPath(), "unix:size", java.nio.file.LinkOption.NOFOLLOW_LINKS);
            return ((Number) v).longValue();
        } catch (Throwable e) {
            return f.length();
        }
    }



    private static boolean deleteTree(File f) {
        if (Files.isSymbolicLink(f.toPath())) return f.delete();
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        return f.delete();
    }


    // ------------------------------------------------------------ 后台任务


    private McpJobs.Job requireJob(Map<String, Object> args) throws McpToolSpec.McpError {
        String id = Json.str(args, "job_id", "");
        McpJobs.Job job = McpJobs.get(id);
        if (job == null) throw new McpToolSpec.McpError(-32602, "没有这个任务: " + id);
        return job;
    }



    // ------------------------------------------------------------ 包管理

    private static String shellArg(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static List<String> strList(Map<String, Object> args, String key) {
        List<String> out = new ArrayList<>();
        Object v = args == null ? null : args.get(key);
        if (v == null) return out;
        if (v instanceof List) {
            for (Object o : (List<?>) v) {
                if (o == null) continue;
                String x = String.valueOf(o).trim();
                if (!x.isEmpty()) out.add(x);
            }
        } else {
            for (String x : String.valueOf(v).split("[\\s,]+")) {
                if (!x.trim().isEmpty()) out.add(x.trim());
            }
        }
        return out;
    }


    private String startPkgJob(String cmd, String label) throws McpToolSpec.McpError {
        try {
            String full = "export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none; "
                + "APT_OPTS='-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold'; "
                + cmd + " $APT_OPTS 2>&1";
            McpJobs.Job job = McpJobs.start(full, label);
            BridgeLog.detail("job=" + job.id + " · " + label);
            return Json.obj("job_id", job.id, "state", "running", "task", label,
                "tip", "可能要几分钟，用 job_log 带 next_offset 增量看进度");
        } catch (Exception e) {
            throw new McpToolSpec.McpError(-32001, "启动失败: " + e);
        }
    }




    // ------------------------------------------------------------ 查找/复制



    private static void copyTree(final java.nio.file.Path src, final java.nio.file.Path dst,
                                 final boolean overwrite) throws Exception {
        Files.walkFileTree(src, new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            @Override
            public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                java.nio.file.Path target = dst.resolve(src.relativize(dir).toString());
                if (!Files.isDirectory(target)) Files.createDirectories(target);
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file,
                java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                java.nio.file.Path target = dst.resolve(src.relativize(file).toString());
                Files.copy(file, target, overwrite
                    ? new java.nio.file.CopyOption[]{StandardCopyOption.REPLACE_EXISTING}
                    : new java.nio.file.CopyOption[]{});
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
    }

    // ------------------------------------------------------------ 网络


    private static String probeOne(String url, long timeoutMs) {
        long t0 = System.currentTimeMillis();
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout((int) Math.min(timeoutMs, 60000));
            c.setReadTimeout((int) Math.min(timeoutMs, 60000));
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", "termux-mcp");
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            return Json.obj("url", url, "status", code, "ms", System.currentTimeMillis() - t0,
                "redirect", loc == null ? "" : loc, "ok", code >= 200 && code < 400);
        } catch (Throwable e) {
            return Json.obj("url", url, "status", 0, "ms", System.currentTimeMillis() - t0,
                "error", String.valueOf(e), "ok", false);
        } finally {
            if (c != null) c.disconnect();
        }
    }


    // ------------------------------------------------------------ 打包/下载/系统


    private static void zipTree(File src, File out) throws Exception {
        final java.nio.file.Path base = src.isDirectory()
            ? src.toPath() : src.toPath().getParent();
        try (java.util.zip.ZipOutputStream zos =
                 new java.util.zip.ZipOutputStream(new FileOutputStream(out))) {
            if (src.isFile()) {
                zos.putNextEntry(new java.util.zip.ZipEntry(src.getName()));
                try (FileInputStream in = new FileInputStream(src)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
                return;
            }
            Files.walkFileTree(src.toPath(),
                new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    @Override
                    public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                        java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                        String rel = base.relativize(dir).toString().replace(File.separatorChar, '/');
                        if (!rel.isEmpty()) zos.putNextEntry(new java.util.zip.ZipEntry(rel + "/"));
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file,
                        java.nio.file.attribute.BasicFileAttributes a) throws java.io.IOException {
                        String rel = base.relativize(file).toString().replace(File.separatorChar, '/');
                        zos.putNextEntry(new java.util.zip.ZipEntry(rel));
                        Files.copy(file, zos);
                        zos.closeEntry();
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
        }
    }


    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String tail(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(t.length() - max);
    }



    /** 读本应用（含 bridge/webview）与 Termux 进程的日志。两者同 uid，
     *  Android 10+ 普通应用只能拿到自己 uid 的条目，全系统日志拿不到（READ_LOGS 是系统权限）。 */

}










