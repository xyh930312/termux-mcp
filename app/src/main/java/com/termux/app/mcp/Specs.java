package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 所有工具声明，逐字提取自原 TermuxToolHost.listTools()，保证清单等价。 */
public final class Specs {

    public static final McpToolSpec termux_exec = new McpToolSpec("termux_exec",
            "执行一条命令并返回合并输出（stdout+stderr）。用：一次性命令、要立刻看结果。不用：要保持 cwd 或环境变量请用 session_*；预计超过 60 秒用 exec_bg。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "command", new Json.Raw(Json.obj("type", "string", "description", "要执行的命令")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("command"))));

    public static final McpToolSpec session_create = new McpToolSpec("session_create",
            "开一个常驻 shell 会话，里面的 cd/export 会一直生效。返回 session_id。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec session_list = new McpToolSpec("session_list",
            "列出所有会话：id、是否存活、最后使用时间。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec session_write = new McpToolSpec("session_write",
            "往会话里发一条命令，等它跑完并返回这次输出。用：多步操作要继承 cwd/环境变量。不用：一次性命令用 termux_exec；会话不存在先 session_create。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")),
                    "command", new Json.Raw(Json.obj("type", "string")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("session_id", "command"))));

    public static final McpToolSpec session_read = new McpToolSpec("session_read",
            "读会话上一次命令的输出（不重新执行）。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("session_id"))));

    public static final McpToolSpec session_kill = new McpToolSpec("session_kill",
            "结束并删除一个会话。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("session_id"))));

    public static final McpToolSpec session_resize = new McpToolSpec("session_resize",
            "兼容老客户端的空操作：会话不是 PTY，没有尺寸可调。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "session_id", new Json.Raw(Json.obj("type", "string")),
                    "rows", new Json.Raw(Json.obj("type", "integer")),
                    "cols", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("session_id"))));

    public static final McpToolSpec fs_read = new McpToolSpec("fs_read",
            "读文件。mode=auto 按 UTF-8 解码，内容含 NUL 字节时改返回 base64；要强制二进制请传 mode=base64。不用：要整目录列表用 fs_list；远程文件用 http_download。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "mode", new Json.Raw(Json.obj("type", "string", "enum", new Json.Raw(Json.arr("auto", "text", "base64")))),
                    "offset", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "limit", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_write = new McpToolSpec("fs_write",
            "写文件，默认覆盖。用：内容已在手里、路径确定。不用：追加请传 append=true；二进制必须走 content_base64，传成别的字段会写出 0 字节。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "content", new Json.Raw(Json.obj("type", "string")),
                    "content_base64", new Json.Raw(Json.obj("type", "string")),
                    "append", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_list = new McpToolSpec("fs_list",
            "列目录（单层），用 lstat，符号链接不会被当成它指向的文件。不用：要找深层文件用 fs_find；只看单个路径属性用 fs_stat。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "limit", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_stat = new McpToolSpec("fs_stat",
            "看路径属性：类型、大小、权限、mtime。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_delete = new McpToolSpec("fs_delete",
            "删除文件或空目录；recursive=true 时才递归删目录。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "recursive", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_move = new McpToolSpec("fs_move",
            "移动或重命名；目标存在时需 overwrite=true。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "from", new Json.Raw(Json.obj("type", "string")),
                    "to", new Json.Raw(Json.obj("type", "string")),
                    "overwrite", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("from", "to"))));

    public static final McpToolSpec fs_mkdir = new McpToolSpec("fs_mkdir",
            "建目录，parents=true 等价于 mkdir -p。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "parents", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec exec_bg = new McpToolSpec("exec_bg",
            "后台执行一条命令，立刻返回 job_id。用：超过 60 秒的活（pkg upgrade、编译、长脚本）。不用：短命令用 termux_exec，省一次 job_log 往返；要交互用 session_*。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "command", new Json.Raw(Json.obj("type", "string")),
                    "name", new Json.Raw(Json.obj("type", "string", "description", "便于识别的名字")))),
                "required", new Json.Raw(Json.arr("command"))));

    public static final McpToolSpec job_list = new McpToolSpec("job_list",
            "列出后台任务：id、名字、状态、退出码、跑多久、产出多少字节。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec job_log = new McpToolSpec("job_log",
            "增量取后台任务输出。offset 用上次返回的 next_offset，避免重复读。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "job_id", new Json.Raw(Json.obj("type", "string")),
                    "offset", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "max_bytes", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("job_id"))));

    public static final McpToolSpec job_kill = new McpToolSpec("job_kill",
            "结束一个后台任务（先 TERM，200ms 后还在就 KILL）。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "job_id", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("job_id"))));

    public static final McpToolSpec pkg_search = new McpToolSpec("pkg_search",
            "在 Termux 仓库里搜包（pkg search），每行是 包名/源、版本、架构；不含包简介。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "query", new Json.Raw(Json.obj("type", "string")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("query"))));

    public static final McpToolSpec pkg_install = new McpToolSpec("pkg_install",
            "装包（pkg install -y），走后台任务，返回 job_id 用 job_log 看进度。不用：只查有没有用 pkg_search；升级已装的用 pkg_upgrade。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "packages", new Json.Raw(Json.obj("type", "array",
                    "items", new Json.Raw(Json.obj("type", "string")))))),
                "required", new Json.Raw(Json.arr("packages"))));

    public static final McpToolSpec pkg_remove = new McpToolSpec("pkg_remove",
            "卸包（pkg uninstall -y），后台任务。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "packages", new Json.Raw(Json.obj("type", "array",
                    "items", new Json.Raw(Json.obj("type", "string")))))),
                "required", new Json.Raw(Json.arr("packages"))));

    public static final McpToolSpec pkg_upgrade = new McpToolSpec("pkg_upgrade",
            "升级已装的包（pkg upgrade -y）；update_only=true 只刷新索引。后台任务。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "update_only", new Json.Raw(Json.obj("type", "boolean"))))));

    public static final McpToolSpec fs_find = new McpToolSpec("fs_find",
            "按 glob、大小、修改时间在目录里找文件，最大深度默认 6，结果按时间倒序。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string", "description", "起点目录，默认 ~")),
                    "pattern", new Json.Raw(Json.obj("type", "string", "description", "glob，如 *.log、a*.txt")),
                    "max_depth", new Json.Raw(Json.obj("type", "integer", "minimum", 1)),
                    "type", new Json.Raw(Json.obj("type", "string", "enum", new Json.Raw(Json.arr("file", "dir", "any")))),
                    "min_size", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "max_size", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "newer_than_minutes", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "limit", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("pattern"))));

    public static final McpToolSpec fs_copy = new McpToolSpec("fs_copy",
            "复制文件或整个目录（默认不覆盖，覆盖请传 overwrite=true）。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "from", new Json.Raw(Json.obj("type", "string")),
                    "to", new Json.Raw(Json.obj("type", "string")),
                    "overwrite", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("from", "to"))));

    public static final McpToolSpec net_probe = new McpToolSpec("net_probe",
            "并发探多个 URL：状态码、耗时、重定向目标。验隧道、测站点通不通都用它。不用：要响应正文用 http_download；测端口通不通用 port_check。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "urls", new Json.Raw(Json.obj("type", "array",
                        "items", new Json.Raw(Json.obj("type", "string")))),
                    "url", new Json.Raw(Json.obj("type", "string", "description", "单个地址时的简写")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr())));

    public static final McpToolSpec port_check = new McpToolSpec("port_check",
            "测本机（或指定主机）端口能不能连上，含 connect 耗时。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "ports", new Json.Raw(Json.obj("type", "array",
                        "items", new Json.Raw(Json.obj("type", "integer")))),
                    "port", new Json.Raw(Json.obj("type", "integer", "description", "单个端口时的简写")),
                    "host", new Json.Raw(Json.obj("type", "string", "description", "默认 127.0.0.1")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr())));

    public static final McpToolSpec archive = new McpToolSpec("archive",
            "压缩/解压：.tar / .tar.gz / .tgz / .zip。action=compress 传 out，action=extract 传 to。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "action", new Json.Raw(Json.obj("type", "string", "enum", new Json.Raw(Json.arr("compress", "extract")))),
                    "path", new Json.Raw(Json.obj("type", "string", "description", "要压缩的源，或要解压的包")),
                    "out", new Json.Raw(Json.obj("type", "string", "description", "压缩产物路径")),
                    "to", new Json.Raw(Json.obj("type", "string", "description", "解压目标目录")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("action", "path"))));

    public static final McpToolSpec http_download = new McpToolSpec("http_download",
            "下载文件到指定路径，自动重试，可校验 sha256，写失败不留半截文件。不用：只探活用 net_probe；下完不解压，要解压接 archive。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "url", new Json.Raw(Json.obj("type", "string")),
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "sha256", new Json.Raw(Json.obj("type", "string")),
                    "retries", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("url", "path"))));

    public static final McpToolSpec open_settings = new McpToolSpec("open_settings",
            "在手机上直接打开权限页：overlay=悬浮窗、app=本应用详情、battery=电池优化、storage=存储。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "target", new Json.Raw(Json.obj("type", "string",
                    "description", "overlay / app / battery / storage")))),
                "required", new Json.Raw(Json.arr("target"))));

    public static final McpToolSpec web_show = new McpToolSpec("web_show",
            "在系统最上层开一个网页窗（独立悬浮窗），主体是 WebView，可圆角、可拖动、可关闭、可最小化。"
                + "url 必填；w/h 为窗口 dp（默认 320x180）；bar=0 去掉顶部条改顶部 14dp 隐形拖动区；"
                + "radius 圆角 dp（默认 16）；close/min 控制右上角 × 与 – 按钮；x/y 初始位置，xy_unit=px 时按像素。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "url", new Json.Raw(Json.obj("type", "string", "description", "要打开的网址")),
                "w", new Json.Raw(Json.obj("type", "integer", "description", "宽 dp，默认 320")),
                "h", new Json.Raw(Json.obj("type", "integer", "description", "高 dp，默认 180")),
                "x", new Json.Raw(Json.obj("type", "integer", "description", "初始左边距，默认 -1 居中")),
                "y", new Json.Raw(Json.obj("type", "integer", "description", "初始上边距，默认 -1 居中")),
                "bar", new Json.Raw(Json.obj("type", "integer", "description", "1=显示顶部条（默认），0=隐藏")),
                "radius", new Json.Raw(Json.obj("type", "integer", "description", "圆角 dp，默认 16，0 直角")),
                "close", new Json.Raw(Json.obj("type", "integer", "description", "1=显示关闭按钮（默认）")),
                "min", new Json.Raw(Json.obj("type", "integer", "description", "1=显示最小化按钮（默认）")),
                "resize", new Json.Raw(Json.obj("type", "integer", "description", "1=允许拖边缩放（默认）")),
                "focus", new Json.Raw(Json.obj("type", "integer", "description", "1=打开后拿焦点（默认）")),
                "accent", new Json.Raw(Json.obj("type", "string", "description", "强调色，如 #3ddc84")),
                "xy_unit", new Json.Raw(Json.obj("type", "string", "description", "dp（默认）或 px")))),
                "required", new Json.Raw(Json.arr("url"))));

    public static final McpToolSpec web_size = new McpToolSpec("web_size",
            "直接设定网页窗尺寸（dp），已最小化会先还原。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "w", new Json.Raw(Json.obj("type", "integer", "description", "宽 dp，最小 140，上限按屏幕可用宽度")),
                "h", new Json.Raw(Json.obj("type", "integer", "description", "高 dp，最小 90，上限按屏幕可用高度")))),
                "required", new Json.Raw(Json.arr("w", "h"))));

    public static final McpToolSpec web_resize_test = new McpToolSpec("web_resize_test",
            "自测：不走触摸，直接按“拖左下角某个距离”的效果改窗口宽度，再回读真实 view 宽度。用来区分「计算没生效」和「触摸没到手柄」。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "id", new Json.Raw(Json.obj("type", "string", "description", "窗口 id，留空用当前窗口")),
                "dx", new Json.Raw(Json.obj("type", "integer", "description", "横向位移 px，负数=向左拖变宽，默认 -200"))))));

    public static final McpToolSpec web_min = new McpToolSpec("web_min",
            "把网页窗最小化成 64x28 的小胶囊（网页不销毁，点胶囊还原）；on=0 直接还原。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "on", new Json.Raw(Json.obj("type", "integer", "description", "1=最小化（默认），0=还原"))))));

    public static final McpToolSpec web_hide = new McpToolSpec("web_hide",
            "关闭网页窗，WebView 一并销毁，重开需再 web_show。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec web_focus = new McpToolSpec("web_focus",
            "接管或交还悬浮窗的输入焦点。on=1 窗口可打字（会让下面应用暂时收不到键盘）；"
                + "on=0 立刻交还焦点，别的应用恢复输入。点窗口外会自动交还，通常不用手动调。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "on", new Json.Raw(Json.obj("type", "integer", "description", "1=接管焦点，0=交还（默认 1）"))))));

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

    public static final McpToolSpec web_ua = new McpToolSpec("web_ua",            "改网页窗的浏览器标识（User-Agent）并重载当前页；对之后新开的窗口同样生效。"
                + "预设：default（WebView 默认，UA 里带 ; wv 标记）/ android / desktop / mac / iphone / ipad / "
                + "wechat / baidu / bot；也可以直接传一整条自定义 UA。只换标识，不改视口，桌面版页面仍可能因窄窗口重排。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "ua", new Json.Raw(Json.obj("type", "string",
                    "description", "预设名或完整 UA 字符串，default 恢复 WebView 默认")))),
                "required", new Json.Raw(Json.arr("ua"))));

    public static final McpToolSpec web_back = new McpToolSpec("web_back",
            "网页后退一页。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec web_forward = new McpToolSpec("web_forward",
            "网页前进一页。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec web_reload = new McpToolSpec("web_reload",
            "刷新当前网页。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec web_info = new McpToolSpec("web_info",
            "看网页窗当前状态：url、标题、加载进度、能否前进后退、最近一次加载错误、权限申请结果、控制台行数。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec web_console = new McpToolSpec("web_console",
            "读网页窗的控制台输出（含 JS 报错、资源失败、外链拦截、权限拒绝等），最多留最近 200 条。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "clear", new Json.Raw(Json.obj("type", "boolean", "description", "读完是否清空，默认 false"))))));

    public static final McpToolSpec web_downloads = new McpToolSpec("web_downloads",
            "列出经网页触发的下载（内存记录最近 50 条 id·文件名·url）。文件由系统 DownloadManager 落到 /storage/emulated/0/Download，这里不反映真实进度或失败。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec web_grant = new McpToolSpec("web_grant",
            "为网页窗申请运行时权限。values 支持 camera、audio、location，逗号分隔。"
                + "申请后系统会弹授权框，结果用 web_info 的 permissions 字段查。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "values", new Json.Raw(Json.obj("type", "string", "description", "camera,audio,location 逗号分隔")))),
                "required", new Json.Raw(Json.arr("values"))));

    public static final McpToolSpec web_nav = new McpToolSpec("web_nav",
            "让已开着的网页窗换地址，窗口不重建、历史记录保留。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "url", new Json.Raw(Json.obj("type", "string", "description", "新地址")))),
                "required", new Json.Raw(Json.arr("url"))));

    public static final McpToolSpec web_js = new McpToolSpec("web_js",
            "在网页窗里执行一段 JS 并返回结果，可读 DOM、点按钮、取数据、改样式。不用：页面没加载完会取到旧值，先 web_info 看 progress；要页面报错用 web_console。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "js", new Json.Raw(Json.obj("type", "string", "description", "要执行的 JavaScript")))),
                "required", new Json.Raw(Json.arr("js"))));

    public static final McpToolSpec web_do = new McpToolSpec("web_do",
            "网页窗的动作集合，用 action 切换：\n"
                + "· shot — 截当前网页，返回 base64 图（format=png|jpg，quality=10~100）。截的是窗口里的网页，不是整屏。\n"
                + "· click — 按 selector 点击，先把元素滚到视口中央再派发真实 DOWN/UP。\n"
                + "· type — 往 selector 填 text，补发 input/change；submit=true 顺带提交表单。\n"
                + "· read — 读 selector 的 value 或可见文本；attr 指定属性（href/src/data-id），max 截断长度。\n"
                + "· dark — 强制深色并重载，on=true|false，需 Android 10+。\n"
                + "· opacity — 整窗透明度 alpha=0.2~1，低于 0.2 会钳到 0.2。\n"
                + "动之前先用 shot 或 read 看一眼当前状态，比盲操作可靠。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("shot", "click", "type", "read", "dark", "opacity")),
                    "description", "要做哪件事")),
                "selector", new Json.Raw(Json.obj("type", "string",
                    "description", "CSS 选择器，如 #submit / .btn / input[name=q]")),
                "text", new Json.Raw(Json.obj("type", "string", "description", "type 时要填的内容")),
                "attr", new Json.Raw(Json.obj("type", "string", "description", "read 时要读的属性名")),
                "max", new Json.Raw(Json.obj("type", "integer", "minimum", 1, "maximum", 20000,
                    "description", "read 最多返回多少字符，默认 4000")),
                "submit", new Json.Raw(Json.obj("type", "boolean", "description", "type 后是否提交表单")),
                "format", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("png", "jpg")), "description", "shot 的图片格式")),
                "quality", new Json.Raw(Json.obj("type", "integer", "minimum", 10, "maximum", 100,
                    "description", "shot 的 jpg 质量，默认 85")),
                "on", new Json.Raw(Json.obj("type", "boolean", "description", "dark 开或关")),
                "alpha", new Json.Raw(Json.obj("type", "number", "minimum", 0.2, "maximum", 1,
                    "description", "opacity 的透明度")))),
                "required", new Json.Raw(Json.arr("action"))));

    public static final McpToolSpec web_watch = new McpToolSpec("web_watch",
            "监听网页 DOM 变化（MutationObserver），记录+拉取模型。支持多路独立监听，用 key 区分："
                + "每路各自一个 observer、各自队列，互不覆盖。\n"
                + "· start  — 在 selector（默认 body）上挂监听，key 默认 main。\n"
                + "· poll   — 取走记录，max 限条数；给 key 只取那一路。\n"
                + "· wait   — 阻塞等到有变化再返回，最多 seconds 秒，等价主动推送。\n"
                + "· stop   — 停某一路；key 省略则全停。\n"
                + "· status — 各路选择器与积压条数。\n"
                + "记录带新值：childList 给新增节点及其文本片段，attributes 给新值和旧值，"
                + "characterData 给文本新值和旧值。页面跳转后自动重挂。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("start", "poll", "wait", "stop", "status")),
                    "description", "要做哪件事")),
                "selector", new Json.Raw(Json.obj("type", "string",
                    "description", "监听范围，默认 body，可写 #list / .content 缩小范围")),
                "id", new Json.Raw(Json.obj("type", "string",
                    "description", "窗口 id，默认当前窗口。多窗口时用它指定挂到哪个窗口")),
                "key", new Json.Raw(Json.obj("type", "string",
                    "description", "监听名，默认 main；不同 key 是彼此独立的监听")),
                "max", new Json.Raw(Json.obj("type", "integer", "minimum", 1, "maximum", 300,
                    "description", "poll 单次最多返回几条，默认 50")),
                "seconds", new Json.Raw(Json.obj("type", "integer", "minimum", 1, "maximum", 50,
                    "description", "wait 最多等多少秒，默认 20")))),
            "required", new Json.Raw(Json.arr("action"))));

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

    // ---------------- USB / ADB：原先内联在 McpUsb.register / McpAdb.register ----------------
    public static final McpToolSpec usb_list = new McpToolSpec("usb_list",
            "列出 USB 主机侧的所有外接设备：VID/PID、类、接口、端点（地址/方向/类型）、是否已授权。"
                + "不用：手机当从设备（模拟 U 盘给电脑）做不到，需要 root。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec usb_open = new McpToolSpec("usb_open",
            "按 device_id 或 vid/pid 打开设备；没有权限会自动弹系统授权框并等待。"
                + "返回 opened=true 才能继续 control/bulk。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "device_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "vid", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "pid", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1000)))),
                "required", new Json.Raw(Json.arr())));

    public static final McpToolSpec usb_close = new McpToolSpec("usb_close",
            "关闭当前 USB 设备并释放所有已 claim 的接口。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec usb_claim = new McpToolSpec("usb_claim",
            "claim 一个接口（bulk/control 前需要）。force=true 表示强制抢占。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "interface_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "force", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("interface_id"))));

    public static final McpToolSpec usb_release = new McpToolSpec("usb_release",
            "释放一个已 claim 的接口。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "interface_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)))),
                "required", new Json.Raw(Json.arr("interface_id"))));

    public static final McpToolSpec usb_control = new McpToolSpec("usb_control",
            "控制传输（任何 USB 设备都能用）：request_type 如 0x80 是读、0x00 是写、0x21 是类写（CDC 常用）。"
                + "读时给 length，写时给 data_hex。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "request_type", new Json.Raw(Json.obj("type", "integer")),
                "request", new Json.Raw(Json.obj("type", "integer")),
                "value", new Json.Raw(Json.obj("type", "integer")),
                "index", new Json.Raw(Json.obj("type", "integer")),
                "data_hex", new Json.Raw(Json.obj("type", "string")),
                "length", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 100)))),
                "required", new Json.Raw(Json.arr("request_type", "request", "value", "index"))));

    public static final McpToolSpec usb_bulk = new McpToolSpec("usb_bulk",
            "批量端点收发：给 hex 表示写（端点方向须 out），不给 hex 表示读 length 字节（方向须 in），返回 data_hex。"
                + "CDC 串口要先 usb_control 发 SET_CONTROL_LINE_STATE(0x22)。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "endpoint", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "hex", new Json.Raw(Json.obj("type", "string")),
                "length", new Json.Raw(Json.obj("type", "integer", "minimum", 1)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 50)))),
                "required", new Json.Raw(Json.arr("endpoint"))));

    public static final McpToolSpec usb_interrupt = new McpToolSpec("usb_interrupt",
            "中断端点收发，参数同 usb_bulk（HID、部分传感器走中断端点）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "endpoint", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "hex", new Json.Raw(Json.obj("type", "string")),
                "length", new Json.Raw(Json.obj("type", "integer", "minimum", 1)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 50)))),
                "required", new Json.Raw(Json.arr("endpoint"))));

    public static final McpToolSpec usb_monitor = new McpToolSpec("usb_monitor",
            "USB 热插拔事件（插入/拔出/打开），最近 30 条；clear=true 读完即清空。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "clear", new Json.Raw(Json.obj("type", "boolean"))))));

    public static final McpToolSpec adb_connect = new McpToolSpec("adb_connect",
            "把另一台开了 USB 调试的安卓设备接管成 ADB 从机（手机当 USB Host）。自动找 class=255/sub=66 的 ADB 接口、"
                + "申请 USB 权限、完成 CNXN 鉴权。对方需把 USB 模式从“仅充电”改成“传输文件”。首次连接手机上会弹授权，点允许即可。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "device_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000))))));

    public static final McpToolSpec adb_status = new McpToolSpec("adb_status",
            "当前 ADB 连接状态（是否已连、对方型号、接口 id）。",
            McpToolSpec.NO_ARGS);

    public static final McpToolSpec adb_shell = new McpToolSpec("adb_shell",
            "在已连接的从机上执行 shell 命令，返回输出（uid=2000 shell 权限）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "command", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1000)))),
                "required", new Json.Raw(Json.arr("command"))));

    public static final McpToolSpec adb_push = new McpToolSpec("adb_push",
            "往从机推文件（sync SEND，支持二进制）。mode 是八进制权限字符串转成的整数，默认 644。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "local", new Json.Raw(Json.obj("type", "string")),
                "remote", new Json.Raw(Json.obj("type", "string")),
                "mode", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("local", "remote"))));

    public static final McpToolSpec adb_pull = new McpToolSpec("adb_pull",
            "从从机拉文件到本机（sync RECV，支持二进制）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "remote", new Json.Raw(Json.obj("type", "string")),
                "local", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("remote", "local"))));

    public static final McpToolSpec adb_ls = new McpToolSpec("adb_ls",
            "列从机目录（sync LIST），返回每项名称、大小、是否目录、修改时间。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "path", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 3000)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec adb_stat = new McpToolSpec("adb_stat",
            "查从机上某个路径的属性（sync STAT）：权限、大小、修改时间、是否目录。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "path", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 3000)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec adb_install = new McpToolSpec("adb_install",
            "把本机 APK 装到从机：先 push 到 /data/local/tmp 再 pm install -r -t，返回 Success/Failure。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "apk", new Json.Raw(Json.obj("type", "string")),
                "reinstall", new Json.Raw(Json.obj("type", "boolean")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 10000)))),
                "required", new Json.Raw(Json.arr("apk"))));

    public static final McpToolSpec adb_screencap = new McpToolSpec("adb_screencap",
            "截从机的屏幕：screencap -p 到临时文件再 pull 回来，落到本机路径。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "local", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("local"))));

    public static final McpToolSpec adb_close = new McpToolSpec("adb_close",
            "断开 ADB 连接并释放接口。",
            McpToolSpec.NO_ARGS);
    // ---------------- 设备自身能力：dev_state / dev_set / sensor / clip / location / app_fg ----------------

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
            "定位。action=last 拿缓存（秒回），action=once 现取（默认最多等 12 秒）；provider 可填 gps/network，留空优先 GPS，室内超时会回退网络定位。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "action", new Json.Raw(Json.obj("type", "string",
                    "enum", new Json.Raw(Json.arr("last", "once")))),
                "provider", new Json.Raw(Json.obj("type", "string", "description", "gps / network，留空自动选")),
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "action=once 的最长等待，默认 12000，最多 30000"))))));

    public static final McpToolSpec gnss = new McpToolSpec("gnss",
            "卫星状态：在视野的卫星总数、几颗参与定位、各星座（GPS/北斗/GLONASS/Galileo/QZSS）分布、信噪比和最强的几颗。等 ms 毫秒收一帧，默认 3000，最多 10000。需要定位权限。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "ms", new Json.Raw(Json.obj("type", "integer", "description", "等待卫星状态回调的毫秒数，默认 3000，最多 10000"))))));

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
