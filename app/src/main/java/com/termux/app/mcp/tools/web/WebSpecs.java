package com.termux.app.mcp.tools.web;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：WebSpecs。 */
public final class WebSpecs {
    private WebSpecs() {}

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
}
