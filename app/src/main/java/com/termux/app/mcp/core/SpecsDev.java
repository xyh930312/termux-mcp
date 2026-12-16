package com.termux.app.mcp.core;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明分组：SpecsDev。 */
public final class SpecsDev {
    private SpecsDev() {}

    public static final McpToolSpec open_settings = new McpToolSpec("open_settings",
            "在手机上直接打开权限页：overlay=悬浮窗、app=本应用详情、battery=电池优化、storage=存储。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "target", new Json.Raw(Json.obj("type", "string",
                    "description", "overlay / app / battery / storage")))),
                "required", new Json.Raw(Json.arr("target"))));

    public static final McpToolSpec logcat = new McpToolSpec("logcat",
            "读日志：本应用（bridge+webview）和 Termux 进程两块，同 uid 一起返回。"
                + "Android 10+ 普通应用只拿得到自己 uid 的条目，全系统日志要 adb。"
                + "lines 行数(20~3000) / grep 关键字 / level V,D,I,W,E,F,A / self 只看本进程 / clear 先清缓冲。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "lines", new Json.Raw(Json.obj("type", "integer", "description", "取最近多少行，默认 300，上限 3000")),
                "grep", new Json.Raw(Json.obj("type", "string", "description", "关键字过滤，不区分大小写")),
                "level", new Json.Raw(Json.obj("type", "string", "description", "最低级别：V/D/I/W/E/F/A")),
                "self", new Json.Raw(Json.obj("type", "boolean", "description", "只看本进程，默认 false")),
                "clear", new Json.Raw(Json.obj("type", "boolean", "description", "读完清空缓冲区，默认 false"))))));

    public static final McpToolSpec sys_info = new McpToolSpec("sys_info",
            "设备概况：型号、Android 版本、SDK、ABI、核数、内存、/data 空间、开机时长，以及 overlay（悬浮窗权限）、notifications（通知权限）、prefix（Termux 前缀路径）。",
            McpToolSpec.NO_ARGS);

    // ---------------- USB / ADB：原先内联在 UsbSession.register / AdbClient.register ----------------

    public static final McpToolSpec dev_state = new McpToolSpec("dev_state",
            "看设备状态。battery=电量/温度/电流/健康/循环次数，thermal=各温区温度，cpu=每核频率与使用率，screen=分辨率/刷新率/亮度/锁屏/支持的刷新率，net=WiFi/信号/IP/流量/实时速度，mem=内存明细（缓存/Swap/ZRAM），storage=各分区占用，audio=各流音量/勿扰/飞行模式；action=all（默认）一次全给。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("all", "battery", "thermal", "cpu", "screen",
                        "net", "mem", "storage", "audio"))))))));

    public static final McpToolSpec dev_set = new McpToolSpec("dev_set",
            "调硬件。volume=调某路音量（value 0-100，stream 选 music/ring/notification/alarm/system/voice），brightness=亮度（value 0-100，需「修改系统设置」授权），torch=手电筒（value 非 0 开、0 关），vibrate=振动（ms），setting=直写 Settings.System（key + key_value）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("volume", "brightness", "torch", "vibrate", "setting")))),
                "value", new Json.Raw(Json.obj("type", "integer", "description", "0-100 的百分比；torch 用 1/0")),
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "vibrate 时长毫秒，默认 200")),
                "stream", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("music", "ring", "notification", "alarm", "system", "voice")),
                    "description", "volume 调哪一路，默认 music")),
                "key", new Json.Raw(Json.obj("type", "string",
                    "description", "action=setting 写哪个 Settings.System 键，如 volume_music")),
                "key_value", new Json.Raw(Json.obj("type", "integer",
                    "description", "action=setting 写入的整数值"))))));

    public static final McpToolSpec sensor = new McpToolSpec("sensor",
            "传感器。action=list 列全部（名字/类型/量程/精度/功耗）；action=read 读一次值，name 按名字模糊匹配（如「加速度」「光」），或 type 传数字类型；ms 是最长等待，默认 1000。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("list", "read")))),
                "name", new Json.Raw(Json.obj("type", "string", "description", "传感器名片段，如 加速度 / 陀螺仪 / 光 / 气压")),
                "type", new Json.Raw(Json.obj("type", "integer", "description", "传感器类型编号，与 name 二选一")),
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "等待数据的毫秒数，默认 1000，最多 5000"))))));

    public static final McpToolSpec clip = new McpToolSpec("clip",
            "剪贴板。action=set 把 text 写入剪贴板；action=get 读当前内容（Android 10+ 只允许有焦点的应用读，后台大概率读不到，会明确提示）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("get", "set")))),
                "text", new Json.Raw(Json.obj("type", "string", "description", "action=set 时写入的文本"))))));

    public static final McpToolSpec location = new McpToolSpec("location",
            "定位。action=last 拿缓存（秒回），action=once 现取（默认最多等 12 秒，provider 可填 gps/network，留空优先 GPS，室内超时会回退网络定位）；action=gnss 读卫星状态（总数、参与定位数、各星座分布、信噪比；等到有卫星参与定位即返回，否则等满 ms，默认 3000，最多 10000）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("last", "once", "gnss")))),
                "provider", new Json.Raw(Json.obj("type", "string", "description", "gps / network，留空自动选")),
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "action=once 的最长等待（默认 12000，最多 30000）；action=gnss 的等待（默认 3000，最多 10000）"))))));

    public static final McpToolSpec app_fg = new McpToolSpec("app_fg",
            "当前前台应用的包名。需要「使用情况访问」权限（open_settings target=usage 打开），没授权会直接说明。",
            McpToolSpec.NO_ARGS);

    // ---------------- 通知与媒体（依赖通知使用权） ----------------

    public static final McpToolSpec notify = new McpToolSpec("notify",
            "通知。action=list 读当前通知栏（包名/标题/正文/多久前，需通知使用权）；action=send 发一条（id/title/body）；action=cancel 撤回指定 id。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("list", "send", "cancel")))),
                "id", new Json.Raw(Json.obj("type", "integer", "description", "通知 id，send/cancel 用，默认 1")),
                "title", new Json.Raw(Json.obj("type", "string", "description", "标题")),
                "body", new Json.Raw(Json.obj("type", "string", "description", "正文"))))));

    public static final McpToolSpec media = new McpToolSpec("media",
            "媒体控制。action=play/pause/next/prev/stop/state，作用于当前活跃播放器（网易云、B站等）。需要通知使用权，否则无法读媒体会话。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("state", "play", "pause", "next", "prev", "stop"))))))));

}
