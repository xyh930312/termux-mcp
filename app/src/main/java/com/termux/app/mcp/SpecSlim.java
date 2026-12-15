package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 清单瘦身：tools/list 每次都要把全部工具发给客户端，schema 常驻上下文。
 * 这里在**输出时**把描述压短、把自明的参数描述去掉，源声明（Specs.java）保持完整。
 * 要回滚：把 ToolRegistry.list() 里的 slim() 去掉即可。
 */
public final class SpecSlim {

    /** 瘦身后的描述；没列到的沿用原描述。 */
    private static final Map<String, String> DESC = new LinkedHashMap<>();

    /** 参数名自明，描述直接省掉。 */
    private static final Set<String> DROP = new HashSet<>(Arrays.asList(
        "path", "from", "to", "command", "url", "hex", "addr", "char", "service", "data",
        "text", "js", "pin", "name", "query", "packages", "local", "remote", "apk",
        "pattern", "endpoint", "content", "content_base64", "target", "uuid",
        "svc_uuid", "chr_uuid", "manuf_hex", "ports", "urls", "ua", "values",
        "session_id", "job_id", "mode", "level", "grep", "offset", "limit"));

    private static final Map<String, McpToolSpec> CACHE = new HashMap<>();

    static {
        DESC.put("fs_read", "读文件，默认按 UTF-8 解码；含 NUL 时自动转 base64，mode=base64 可强制二进制。");
        DESC.put("fs_write", "写文件，默认覆盖；append=true 追加；二进制必须走 content_base64。");
        DESC.put("fs_list", "列单层目录，符号链接按链接本身算。");
        DESC.put("fs_stat", "路径属性：类型、大小、权限、mtime。");
        DESC.put("fs_delete", "删文件或空目录；recursive=true 才递归删目录。");
        DESC.put("fs_move", "移动或重命名；目标已存在需 overwrite=true。");
        DESC.put("fs_mkdir", "建目录，parents=true 等价 mkdir -p。");
        DESC.put("fs_find", "按 glob、大小、时间找文件；深度默认 6，按时间倒序。");
        DESC.put("fs_copy", "复制文件或整个目录；覆盖需 overwrite=true。");
        DESC.put("usb_list", "列 USB 外接设备：VID/PID、类、接口、端点、是否授权。");
        DESC.put("usb_open", "按 device_id 或 vid/pid 打开设备；无权限会弹系统授权框。");
        DESC.put("usb_close", "关闭当前 USB 设备并释放已 claim 的接口。");
        DESC.put("usb_claim", "claim 接口，bulk/control 前必需；force=true 强制抢占。");
        DESC.put("usb_release", "释放已 claim 的接口。");
        DESC.put("usb_control", "控制传输：0x80 读 / 0x00 写 / 0x21 类写；读给 length，写给 data_hex。");
        DESC.put("usb_bulk", "批量端点收发：给 hex 为写，给 length 为读，返回 data_hex。");
        DESC.put("usb_interrupt", "中断端点收发，参数同 usb_bulk。");
        DESC.put("usb_monitor", "USB 热插拔事件，最近 30 条；clear=true 读完清空。");
        DESC.put("adb_connect", "接管 USB 调试设备为 ADB 从机（手机当 Host）；对方需文件传输模式，首次会弹授权。");
        DESC.put("adb_status", "当前 ADB 连接状态与对方型号。");
        DESC.put("adb_shell", "在从机执行 shell（uid 2000）。");
        DESC.put("adb_push", "推文件到从机（sync SEND），mode 默认 644。");
        DESC.put("adb_pull", "从从机拉文件（sync RECV）。");
        DESC.put("adb_ls", "列从机目录（sync LIST）。");
        DESC.put("adb_stat", "从机路径属性（sync STAT）。");
        DESC.put("adb_install", "把本机 APK 装到从机：push 后 pm install -r -t。");
        DESC.put("adb_screencap", "截从机屏幕并拉回本机。");
        DESC.put("adb_close", "断开 ADB 并释放接口。");
        DESC.put("web_show", "开顶层网页悬浮窗；w/h 默认 320x180dp，radius 默认 16，bar=0 隐藏顶栏。");
        DESC.put("web_size", "直接设定窗口尺寸（dp），最小化会先还原。");
        DESC.put("web_resize_test", "自测：按拖动手柄的等效改宽度并回读真实 view 宽。");
        DESC.put("web_min", "最小化为 64x28 胶囊，网页不销毁；on=0 还原。");
        DESC.put("web_hide", "关闭窗口并销毁 WebView。");
        DESC.put("web_focus", "接管或交还输入焦点：on=1 可打字，0 交还。");
        DESC.put("web_nav", "已开窗口换地址，不重建、保留历史。");
        DESC.put("web_back", "后退一页。");
        DESC.put("web_forward", "前进一页。");
        DESC.put("web_reload", "刷新当前页。");
        DESC.put("web_info", "窗口状态：url、标题、进度、前进后退、最近错误、权限、控制台行数。");
        DESC.put("web_ua", "改 UA 并重载：default/android/desktop/mac/iphone/ipad/wechat/baidu/bot，或整条自定义。");
        DESC.put("web_console", "读控制台输出（JS 报错、资源失败、权限拒绝），留最近 200 条。");
        DESC.put("web_downloads", "网页触发的下载记录，最近 50 条。");
        DESC.put("web_grant", "申请权限：camera、audio、location，逗号分隔；结果看 web_info。");
        DESC.put("web_do", "动作：shot 截图 / click 点击 / type 填字 / read 取值 / dark 深色 / opacity 透明度。");
        DESC.put("web_watch", "DOM 变化监听，key 分多路各自独立；start/poll/wait/stop/status，记录含新值。");
        DESC.put("web_js", "执行 JS 并返回结果。");
        DESC.put("ble_grant", "申请蓝牙扫描/连接/定位权限，扫描与连接前必须先授权。");
        DESC.put("ble_status", "适配器状态、是否扫描中、当前连接、权限情况。");
        DESC.put("ble_scan", "扫描 ms 毫秒后返回设备列表（地址/名称/RSSI/广播服务）。");
        DESC.put("ble_stop", "停止正在进行的扫描。");
        DESC.put("ble_devices", "已扫到的设备缓存，不重新扫描。");
        DESC.put("ble_connect", "连接 BLE 设备并发现服务，超时 12 秒。");
        DESC.put("ble_disconnect", "断开当前 BLE 连接。");
        DESC.put("ble_services", "列服务与特征（含 R/W/w/N/I 属性）。");
        DESC.put("ble_read", "读特征值返回 hex；service 可省略。");
        DESC.put("ble_write", "写 hex 到特征；no_resp=1 走无响应写。");
        DESC.put("ble_notify", "订阅/取消通知（写 CCCD）；收到的数据看 ble_status.lastValue。");
        DESC.put("bt_adapter", "适配器完整状态：名称、地址、开关、可见模式、已配对、发现中、BLE、权限。");
        DESC.put("bt_paired", "已配对设备列表（名字/MAC/状态/类型/类别）。");
        DESC.put("bt_class", "设备的类型与类别（耳机/音箱/键鼠/手机等）。");
        DESC.put("bt_profiles", "A2DP、HFP、GATT、HID 的当前连接状态。");
        DESC.put("bt_discover", "开始经典蓝牙发现，约 12 秒自动结束。");
        DESC.put("bt_discover_cancel", "停止发现并返回已发现列表。");
        DESC.put("bt_bond", "发起配对，手机会弹确认框。");
        DESC.put("bt_unbond", "解除配对（隐藏 API），之后需重新配对。");
        DESC.put("ble_adv", "看原始广播：raw hex、厂商数据、服务数据、名称、发射功率。");
        DESC.put("ble_adv_watch", "开始/停止持续收集广播，不阻塞。");
        DESC.put("ble_adv_stop", "停止收集，保留缓存。");
        DESC.put("ble_beacon", "解析 iBeacon 与 Eddystone（UUID/major/minor/tx power）。");
        DESC.put("ble_scan_filter", "按服务 UUID、名称、最低 RSSI 过滤扫描。");
        DESC.put("ble_rssi", "当前连接的实时信号强度 dBm。");
        DESC.put("ble_mtu", "协商 MTU，默认 23；大包写入前调 185 或 247。");
        DESC.put("ble_desc_read", "读描述符值；desc 留空读第一个。");
        DESC.put("ble_desc_write", "写描述符值（hex）。");
        DESC.put("ble_multi", "副连接管理：action=list/connect/disconnect。");
        DESC.put("ble_notify_log", "最近 100 条通知记录；clear 读完清空。");
        DESC.put("gatt_refresh", "清 GATT 服务缓存；固件更新后不刷读到的还是旧表。");
        DESC.put("bt_sdp", "用 SDP 查经典设备的真实服务，比 bt_class 细。");
        DESC.put("bt_spp_connect", "连经典串口 RFCOMM/SPP，必须先配对。");
        DESC.put("bt_spp_send", "发 SPP 数据；hex=1 按十六进制，否则 UTF-8。");
        DESC.put("bt_spp_recv", "ms 毫秒内收 SPP 数据，同时给 hex 与文本。");
        DESC.put("bt_spp_close", "关闭 SPP 连接。");
        DESC.put("bt_spp_state", "SPP 当前状态。");
        DESC.put("bt_pin", "塞配对码；Android 13+ 已废弃，多半被忽略。");
        DESC.put("bt_pair_confirm", "自动确认 SSP 配对（Just Works 卡住时用）。");
        DESC.put("bt_unbond_cancel", "取消进行中的配对，不是解除已配对。");
        DESC.put("gatt_priority", "连接优先级：high / balanced / low_power。");
        DESC.put("gatt_phy", "请求 PHY：1m / 2m / coded，需 Android 8+。");
        DESC.put("gatt_phy_state", "读当前实际 PHY，验证 gatt_phy 是否生效。");
        DESC.put("ble_rssi_poll", "连续采样 RSSI 看信号波动。");
        DESC.put("ble_write_long", "长数据写入，按 MTU 自动分包。");
        DESC.put("ble_scan_ex", "带模式扫描，或只盯一个地址直接返回其广播。");
        DESC.put("bt_adv_start", "手机变 BLE 外设发广播（iBeacon/Eddystone 也靠它）。");
        DESC.put("bt_adv_stop", "停止外设广播。");
        DESC.put("bt_adv_state", "外设广播状态与失败码。");
        DESC.put("bt_server_open", "开 GATT 服务端，默认服务 fff0 / 特征 fff1。");
        DESC.put("bt_server_notify", "向已订阅客户端推通知值。");
        DESC.put("bt_server_close", "关闭 GATT 服务端。");
        DESC.put("bt_server_state", "服务端状态与接入客户端数。");
        DESC.put("ble_page", "打开内置 BLE 调试台网页（扫描/连接/读写/订阅都在里面点）。");
        DESC.put("session_create", "开常驻 shell 会话，cd/export 持续生效。");
        DESC.put("session_list", "列出会话：id、是否存活、最后使用时间。");
        DESC.put("session_write", "往会话发一条命令，等跑完返回本次输出。");
        DESC.put("session_read", "读会话上一次命令的输出，不重新执行。");
        DESC.put("session_kill", "结束并删除会话。");
        DESC.put("session_resize", "空操作：会话不是 PTY，无尺寸可调。");
        DESC.put("termux_exec", "执行一条命令并返回 stdout+stderr。");
        DESC.put("exec_bg", "后台执行一条命令，立刻返回 job_id。");
        DESC.put("job_list", "列出后台任务：id、名字、状态、退出码、耗时、产出字节。");
        DESC.put("job_log", "增量取任务输出，offset 用上次返回的 next_offset。");
        DESC.put("job_kill", "结束后台任务（先 TERM，200ms 后 KILL）。");
        DESC.put("pkg_search", "在 Termux 仓库搜包（pkg search）。");
        DESC.put("pkg_install", "装包（后台任务，用 job_log 看进度）。");
        DESC.put("pkg_remove", "卸包（后台任务）。");
        DESC.put("pkg_upgrade", "升级已装包；update_only=true 只刷索引。");
        DESC.put("net_probe", "并发探测多个 URL 的状态码、耗时、重定向。");
        DESC.put("port_check", "测本机或指定主机端口能否连上，含 connect 耗时。");
        DESC.put("archive", "压缩/解压 .tar / .tar.gz / .tgz / .zip。");
        DESC.put("http_download", "下载文件到指定路径，自动重试，可校验 sha256。");
        DESC.put("logcat", "读本应用与 Termux 日志；lines/grep/level/self/clear。");
        DESC.put("open_settings", "打开权限页：overlay / app / battery / storage。");
        DESC.put("sys_info", "设备概况：型号、系统、SDK、ABI、核数、内存、空间、权限状态。");
    }

    private SpecSlim() {
    }

    public static List<McpToolSpec> slimAll(List<McpToolSpec> in) {
        List<McpToolSpec> out = new ArrayList<>(in.size());
        for (McpToolSpec s : in) out.add(slim(s));
        return out;
    }

    public static McpToolSpec slim(McpToolSpec s) {
        if (s == null) return null;
        synchronized (CACHE) {
            McpToolSpec hit = CACHE.get(s.name);
            if (hit != null) return hit;
            String desc = DESC.containsKey(s.name) ? DESC.get(s.name) : s.description;
            McpToolSpec made = new McpToolSpec(s.name, desc, slimSchema(s.inputSchema));
            CACHE.put(s.name, made);
            return made;
        }
    }

    /** 按规则裁剪一份 JSON Schema；出错就原样返回，别把清单弄坏。 */
    @SuppressWarnings("unchecked")
    static String slimSchema(String schema) {
        if (schema == null || schema.isEmpty()) return schema;
        try {
            Map<String, Object> root = Json.asObject(Json.parse(schema));
            Object p = root.get("properties");
            if (p instanceof Map) {
                for (Map.Entry<String, Object> e : ((Map<String, Object>) p).entrySet()) {
                    if (!(e.getValue() instanceof Map)) continue;
                    Map<String, Object> prop = (Map<String, Object>) e.getValue();
                    String k = e.getKey();
                    Object d = prop.get("description");
                    if (d == null) continue;
                    String ds = String.valueOf(d);
                    if ("要做哪件事".equals(ds)) {
                        prop.remove("description");
                    } else if ("id".equals(k)) {
                        prop.put("description", "窗口 id，默认 main");
                    } else if ("action".equals(k) && prop.get("enum") != null) {
                        prop.remove("description");
                    } else if ("selector".equals(k)) {
                        prop.put("description", "CSS 选择器");
                    } else if ("boolean".equals(prop.get("type"))) {
                        prop.remove("description");
                    } else if (DROP.contains(k)) {
                        prop.remove("description");
                    }
                }
            }
            return Json.value(root);
        } catch (Throwable t) {
            return schema;
        }
    }
}
