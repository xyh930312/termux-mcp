package com.termux.app.mcp.tools.dev;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：DevSpecs。 */
public final class DevSpecs {
    private DevSpecs() {}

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
}
