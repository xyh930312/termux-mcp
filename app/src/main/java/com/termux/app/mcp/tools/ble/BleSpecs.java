package com.termux.app.mcp.tools.ble;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：BleSpecs。 */
public final class BleSpecs {
    private BleSpecs() {}

    public static final McpToolSpec ble_grant = new McpToolSpec("ble_grant",
            "申请蓝牙运行时权限（BLUETOOTH_SCAN / BLUETOOTH_CONNECT / 定位）。扫描和连接前必须先授权。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec ble_status = new McpToolSpec("ble_status",
            "看蓝牙适配器状态、是否在扫描、当前连接、已发现的权限情况。",
            McpToolSpec.NO_ARGS);

    /** 合并 ble_scan / ble_stop / ble_scan_ex / ble_scan_filter。 */

    public static final McpToolSpec ble_scan = new McpToolSpec("ble_scan",
            "扫描 BLE 设备。action=start（默认）扫 ms 毫秒后返回；可按 service/name/min_rssi 过滤，或只盯一个 addr 直接回它的广播。action=stop 停止扫描。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("start", "stop")))),
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "扫描时长毫秒，默认 5000，最多 30000")),
                "mode", new Json.Raw(Json.obj("type", "string", "description", "low_latency / balanced / low_power；给了走带参扫描")),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "只盯这个地址，留空返回全部")),
                "service", new Json.Raw(Json.obj("type", "string", "description", "按服务 UUID 过滤，可短写如 180f")),
                "name", new Json.Raw(Json.obj("type", "string", "description", "按设备名精确匹配")),
                "min_rssi", new Json.Raw(Json.obj("type", "integer", "description", "最低 RSSI，如 -70"))))));

    public static final McpToolSpec ble_devices = new McpToolSpec("ble_devices",
            "看当前已扫到的设备缓存（不重新扫描）。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec ble_connect = new McpToolSpec("ble_connect",
            "连接指定 BLE 设备（地址如 AA:BB:CC:DD:EE:FF），自动发现服务并返回服务/特征表。超时 12 秒。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "设备地址")))),
                "required", new Json.Raw(Json.arr("addr"))));

    public static final McpToolSpec ble_disconnect = new McpToolSpec("ble_disconnect",
            "断开当前 BLE 连接。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec ble_services = new McpToolSpec("ble_services",
            "列出已连接设备的服务与特征（含属性 R/W/w/N/I）。addr 可指定副连接。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接地址，留空=主连接"))))));

    /** 合并 ble_read / ble_desc_read。 */

    public static final McpToolSpec ble_read = new McpToolSpec("ble_read",
            "读特征值或描述符，返回 hex。desc 留空读特征值（service 可留空只给 char）；desc 给 2902 这类则读该描述符。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "service", new Json.Raw(Json.obj("type", "string", "description", "服务 UUID，可用 4 位短写如 180f")),
                "char", new Json.Raw(Json.obj("type", "string", "description", "特征 UUID")),
                "desc", new Json.Raw(Json.obj("type", "string", "description", "描述符 UUID；留空读特征值")),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接的目标地址，留空=主连接")))),
                "required", new Json.Raw(Json.arr("char"))));

    /** 合并 ble_write / ble_desc_write / ble_write_long。 */

    public static final McpToolSpec ble_write = new McpToolSpec("ble_write",
            "写 hex 数据。desc 非空写该描述符；long=true 自动按 MTU 分包（固件块/图片/长指令用）；no_resp=1 无响应写。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "service", new Json.Raw(Json.obj("type", "string", "description", "服务 UUID，可留空")),
                "char", new Json.Raw(Json.obj("type", "string", "description", "特征 UUID")),
                "hex", new Json.Raw(Json.obj("type", "string", "description", "要写入的 hex，如 0102ff")),
                "desc", new Json.Raw(Json.obj("type", "string", "description", "描述符 UUID；给了就写描述符")),
                "long", new Json.Raw(Json.obj("type", "boolean", "description", "true=按 MTU 分包长写")),
                "no_resp", new Json.Raw(Json.obj("type", "integer", "description", "1=无响应写")),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接的目标地址，留空=主连接")))),
                "required", new Json.Raw(Json.arr("char", "hex"))));

    /** 合并 ble_notify / ble_notify_log。 */

    public static final McpToolSpec ble_notify = new McpToolSpec("ble_notify",
            "特征通知。action=on 订阅（默认，会写 CCCD）、off 取消、log 看最近 100 条记录（clear=true 读完清空）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("on", "off", "log")))),
                "service", new Json.Raw(Json.obj("type", "string", "description", "服务 UUID，可留空")),
                "char", new Json.Raw(Json.obj("type", "string", "description", "特征 UUID")),
                "clear", new Json.Raw(Json.obj("type", "boolean", "description", "action=log 时读完是否清空")),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接的目标地址，留空=主连接"))))));

    public static final McpToolSpec ble_page = new McpToolSpec("ble_page",
            "打开内置的 BLE 调试台（悬浮窗里的网页）：扫描列表、点设备连接、列服务特征、读/写/订阅都在里面点。"
                + "页面用 window.ble 桥调原生 BLE，不依赖 Web Bluetooth。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "w", new Json.Raw(Json.obj("type", "integer", "description", "宽 dp，默认 340")),
                "h", new Json.Raw(Json.obj("type", "integer", "description", "高 dp，默认 480"))))));

    public static final McpToolSpec bt_adapter = new McpToolSpec("bt_adapter",
            "蓝牙适配器完整状态：名称、本机地址、开关、可见模式、已配对数量、是否正在发现、是否支持 BLE、权限情况。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec bt_paired = new McpToolSpec("bt_paired",
            "列出所有已配对设备（名字、MAC、配对状态、类型、设备类别）。用：找耳机的地址、看哪些设备还绑着。不用：只想看 BLE 广播里的设备用 ble_scan。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec bt_class = new McpToolSpec("bt_class",
            "看某个地址的设备类型与类别（耳机/音箱/键鼠/手机等）。可判断耳机是不是经典蓝牙设备。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "设备地址，如 AA:BB:CC:DD:EE:FF")))),
                "required", new Json.Raw(Json.arr("addr"))));

    public static final McpToolSpec bt_profiles = new McpToolSpec("bt_profiles",
            "各协议连接状态：A2DP 音频播放、HFP 通话、GATT、HID 键鼠现在是否在连。",
            McpToolSpec.NO_ARGS);

    /** 合并 bt_discover / bt_discover_cancel。 */

    public static final McpToolSpec bt_discover = new McpToolSpec("bt_discover",
            "经典蓝牙（BR/EDR）发现。action=start 开始（约 12 秒自动结束；耳机、音箱、车机只有经典蓝牙才有名字，ble_scan 扫不到）、action=cancel 停止并返回已发现列表。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("start", "cancel"))))))));

    /** 合并 bt_bond / bt_unbond / bt_unbond_cancel / bt_pair_confirm。 */

    public static final McpToolSpec bt_pair = new McpToolSpec("bt_pair",
            "配对管理。action=bond 发起配对（手机弹确认框）、unbond 解除配对（隐藏 API removeBond）、cancel 取消正在进行的配对、confirm 自动确认 SSP（Just Works 卡住时用）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("bond", "unbond", "cancel", "confirm")))),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "设备地址")))),
                "required", new Json.Raw(Json.arr("action", "addr"))));

    /** 合并 ble_adv / ble_adv_watch / ble_adv_stop。 */

    public static final McpToolSpec ble_adv = new McpToolSpec("ble_adv",
            "BLE 广播数据。action=read（默认）看原始广播：raw hex、厂商数据（0x004C 苹果 / 0x0006 微软）、服务数据、广播名、发射功率，addr 留空列出全部；watch 开始持续收集（不阻塞）；stop 停止收集并保留缓存。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("read", "watch", "stop")))),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "action=read 时留空=全部"))))));

    public static final McpToolSpec ble_beacon = new McpToolSpec("ble_beacon",
            "解析缓存里的 iBeacon 与 Eddystone（UID / URL / TLM）：UUID、major、minor、tx power。",
            McpToolSpec.NO_ARGS);

    /** 合并 ble_rssi / ble_rssi_poll。 */

    public static final McpToolSpec ble_rssi = new McpToolSpec("ble_rssi",
            "读信号强度（dBm）。times=1 单次（默认）；times>1 连续采样看波动，间隔 gap_ms 毫秒（默认 500，越短越费电）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接地址，留空=主连接")),
                "times", new Json.Raw(Json.obj("type", "integer", "description", "采样次数，默认 1，上限 50")),
                "gap_ms", new Json.Raw(Json.obj("type", "integer", "description", "采样间隔毫秒，默认 500"))))));

    public static final McpToolSpec ble_mtu = new McpToolSpec("ble_mtu",
            "协商 MTU（默认 23 字节，单包只能写 20 字节）。大包写入前先调到 185 或 247。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "mtu", new Json.Raw(Json.obj("type", "integer", "description", "目标 MTU，23-517，默认 247"))))));

    public static final McpToolSpec ble_multi = new McpToolSpec("ble_multi",
            "副连接管理：action=list 看主/副连接，connect 加一条副连接（不顶掉主连接），disconnect 断开指定地址。多数手机最多同时 3–4 条 GATT。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("list", "connect", "disconnect")))),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "connect/disconnect 时必填")))),
                "required", new Json.Raw(Json.arr("action"))));

    public static final McpToolSpec gatt_refresh = new McpToolSpec("gatt_refresh",
            "清 GATT 服务缓存（隐藏 API）。外设固件更新后服务表变了，不刷新读到的还是旧表；刷完建议断开重连。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec bt_sdp = new McpToolSpec("bt_sdp",
            "用 SDP 拿经典设备真正开了哪些服务（比 bt_class 细得多，能看出有没有串口 / A2DP / HID）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "对方 MAC")))),
                "required", new Json.Raw(Json.arr("addr"))));

    /** 合并 bt_spp_connect / send / recv / close / state。 */

    public static final McpToolSpec bt_spp = new McpToolSpec("bt_spp",
            "经典蓝牙串口（RFCOMM/SPP），HC-05、老式 OBD、串口模块都靠这个，必须先配对。"
                + "action=connect 连（addr 必填，uuid 默认 SPP）、send 发数据（hex=true 按十六进制，否则 UTF-8）、recv 收 ms 毫秒、close 关闭、state 看状态。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("connect", "send", "recv", "close", "state")))),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "对方 MAC（已配对），connect 时必填")),
                "uuid", new Json.Raw(Json.obj("type", "string", "description", "服务 UUID，默认 SPP 1101")),
                "data", new Json.Raw(Json.obj("type", "string", "description", "send 时要发的数据")),
                "hex", new Json.Raw(Json.obj("type", "boolean", "description", "send 时 true=按 hex 解析")),
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "recv 收多久，默认 2000"))))));

    public static final McpToolSpec bt_pin = new McpToolSpec("bt_pin",
            "给正在配对的设备塞配对码（0000/1234 那种）。注意：Android 13 起该接口已废弃，多半被系统忽略，"
                + "更稳的是 bt_pair action=bond 让系统弹窗手动输入。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "对方 MAC")),
                "pin", new Json.Raw(Json.obj("type", "string", "description", "配对码，如 0000")))),
                "required", new Json.Raw(Json.arr("addr", "pin"))));

    public static final McpToolSpec gatt_priority = new McpToolSpec("gatt_priority",
            "设置连接优先级：high 提高吞吐/降延迟，low_power 省电，balanced 默认。传数据慢、通知延迟大时调 high。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接地址，留空=主连接")),
                "mode", new Json.Raw(Json.obj("type", "string", "description", "high / low_power / balanced")))),
                "required", new Json.Raw(Json.arr("mode"))));

    /** 合并 gatt_phy / gatt_phy_state。 */

    public static final McpToolSpec gatt_phy = new McpToolSpec("gatt_phy",
            "PHY 设置与查询（需要 Android 8+）。action=set（默认）请求 tx/rx PHY：2m 快（近距离）、coded 远但慢、1m 默认；action=state 读当前实际 PHY（隐藏 API 反射，读不到会如实说）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("set", "state")))),
                "addr", new Json.Raw(Json.obj("type", "string", "description", "副连接地址，留空=主连接")),
                "tx", new Json.Raw(Json.obj("type", "string", "description", "发送 PHY：1m/2m/coded")),
                "rx", new Json.Raw(Json.obj("type", "string", "description", "接收 PHY：1m/2m/coded"))))));

    /** 合并 bt_adv_start / bt_adv_stop / bt_adv_state。 */

    public static final McpToolSpec bt_adv = new McpToolSpec("bt_adv",
            "把手机变成 BLE 外设发广播（iBeacon / Eddystone 都靠这个）。action=start 开始发（name/svc_uuid/manuf_hex/mode/connectable/timeout）、stop 停、state 看状态与失败码。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("start", "stop", "state")))),
                "name", new Json.Raw(Json.obj("type", "string",
                    "description", "广播里带的本机名，留空则不带（27 字节广播包很挤）")),
                "svc_uuid", new Json.Raw(Json.obj("type", "string", "description", "广播里的服务 UUID，可留空")),
                "manuf_hex", new Json.Raw(Json.obj("type", "string",
                    "description", "厂商数据 hex；iBeacon 填 0215+UUID+Major+Minor+Tx，以 Apple 0x004C 发")),
                "mode", new Json.Raw(Json.obj("type", "string", "description", "low_latency / balanced / low_power")),
                "connectable", new Json.Raw(Json.obj("type", "boolean", "description", "是否可被连接，默认 true")),
                "timeout", new Json.Raw(Json.obj("type", "integer", "description", "多少秒后自动停，0=不限"))))));

    /** 合并 bt_server_open / notify / close / state。 */

    public static final McpToolSpec bt_server = new McpToolSpec("bt_server",
            "GATT 服务端（外设角色），让别的手机连上来读/写/订阅你的特征。"
                + "action=open 开（默认服务 fff0 / 特征 fff1）、notify 推送数据 hex、close 关、state 看服务端与接入客户端数量。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("open", "notify", "close", "state")))),
                "svc_uuid", new Json.Raw(Json.obj("type", "string", "description", "服务 UUID，默认 0000fff0-...")),
                "chr_uuid", new Json.Raw(Json.obj("type", "string", "description", "特征 UUID，默认 0000fff1-...")),
                "hex", new Json.Raw(Json.obj("type", "string", "description", "notify 时推送的数据 hex")))),
                "required", new Json.Raw(Json.arr("action"))));
}
