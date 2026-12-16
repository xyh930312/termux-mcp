package com.termux.app.mcp.tools.web;
import com.termux.app.mcp.core.Specs;
import com.termux.app.mcp.core.Tool;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 网页窗工具（18 个）：TYPE_APPLICATION_OVERLAY 悬浮窗 WebView，原实现在 WebOverlayManager。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 WebOverlayManager 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class WebToolSet extends ToolSet {

    public WebToolSet(ToolContext ctx) { super(ctx); }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.web_show, a -> Json.obj("result", ctx.context == null ? "无 Context"
                : WebOverlayManager.get().show(ctx.context, Json.str(a, "url", ""),
                    (int) Json.num(a, "w", 320), (int) Json.num(a, "h", 180),
                    (int) Json.num(a, "x", -1), (int) Json.num(a, "y", -1),
                    Json.num(a, "bar", 1) != 0,
                    (int) Json.num(a, "radius", 16),
                    Json.num(a, "close", 1) != 0,
                    Json.num(a, "min", 1) != 0,
                    Json.num(a, "resize", 1) != 0,
                    Json.num(a, "focus", 1) != 0,
                    accentArg(a),
                    "px".equalsIgnoreCase(Json.str(a, "xy_unit", "dp"))),
                "showing", WebOverlayManager.get().isShowing(), "minimized", WebOverlayManager.get().isMinimized())));
        reg.register(make(Specs.web_size, a -> Json.obj("result",
                WebOverlayManager.get().setSize((int) Json.num(a, "w", 320), (int) Json.num(a, "h", 180)),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_resize_test, a -> Json.obj("result",
                WebOverlayManager.get().resizeTest(Json.str(a, "id", ""), (int) Json.num(a, "dx", -200)),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_min, a -> Json.obj("result", Json.num(a, "on", 1) != 0
                    ? WebOverlayManager.get().minimize() : WebOverlayManager.get().restore(),
                "showing", WebOverlayManager.get().isShowing(), "minimized", WebOverlayManager.get().isMinimized())));
        reg.register(make(Specs.web_hide, a -> Json.obj("result", WebOverlayManager.get().hide(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_focus, a -> Json.obj("result", Json.num(a, "on", 1) != 0
                    ? WebOverlayManager.get().focus() : WebOverlayManager.get().blur(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_nav, a -> Json.obj("result", WebOverlayManager.get().nav(Json.str(a, "url", "")),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_back, a -> Json.obj("result", WebOverlayManager.get().back(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_forward, a -> Json.obj("result", WebOverlayManager.get().forward(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_reload, a -> Json.obj("result", WebOverlayManager.get().reload(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_info, a -> Json.obj("result",
                WebOverlayManager.get().info() + "\n\n【全部窗口】\n" + WebOverlayManager.get().listWins(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_ua, a -> Json.obj("result",
                WebOverlayManager.get().setUa(Json.str(a, "ua", "default")),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_console, a -> Json.obj("result",
                WebOverlayManager.get().console(Json.bool(a, "clear", false)),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_downloads, a -> Json.obj("result", WebOverlayManager.get().downloads(),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_grant, a -> Json.obj("result", WebOverlayManager.get().grant(ctx.context, permList(Json.str(a, "values", ""))),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_do, WebToolSet::webDo));
        reg.register(make(Specs.web_watch, a -> Json.obj("result",
                WebOverlayManager.get().watch(Json.str(a, "action", ""),
                    Json.str(a, "selector", ""),
                    (int) Json.num(a, "max", 50),
                    Json.str(a, "key", ""),
                    (int) Json.num(a, "seconds", 20),
                    Json.str(a, "id", "")),
                "showing", WebOverlayManager.get().isShowing())));
        reg.register(make(Specs.web_js, a -> Json.obj("result", WebOverlayManager.get().js(Json.str(a, "js", "")),
                "showing", WebOverlayManager.get().isShowing())));
    }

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
            return WebOverlayManager.get().parseColor(s);
        }
    private static String[] permList(String values) {
            if (values == null || values.trim().isEmpty()) return new String[0];
            java.util.List<String> out = new java.util.ArrayList<>();
            for (String raw : values.split("[,，\\s]+")) {
                String v = raw.trim().toLowerCase();
                if (v.isEmpty()) continue;
                if (v.equals("camera")) out.add(android.Manifest.permission.CAMERA);
                else if (v.equals("audio") || v.equals("mic") || v.equals("microphone"))
                    out.add(android.Manifest.permission.RECORD_AUDIO);
                else if (v.equals("location") || v.equals("gps") || v.equals("geolocation")) {
                    out.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
                    out.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
                }
            }
            return out.toArray(new String[0]);
        }

    /** action 分发：六个网页动作合成一个工具，避免清单里再长六条。 */
    static String webDo(Map<String, Object> a) throws McpToolSpec.McpError {
        String act = Json.str(a, "action", "");
        switch (act) {
            case "shot":
                return WebOverlayManager.get().shot(Json.str(a, "format", "png"), (int) Json.num(a, "quality", 85));
            case "click":
                return WebOverlayManager.get().click(requireSel(a));
            case "type":
                return WebOverlayManager.get().type(requireSel(a), Json.str(a, "text", ""), Json.bool(a, "submit", false));
            case "read":
                return WebOverlayManager.get().read(requireSel(a), Json.str(a, "attr", ""), (int) Json.num(a, "max", 4000));
            case "dark":
                return Json.obj("result", WebOverlayManager.get().setDark(Json.bool(a, "on", true)),
                    "showing", WebOverlayManager.get().isShowing());
            case "opacity":
                return Json.obj("result", WebOverlayManager.get().setOpacity((float) Json.dbl(a, "alpha", 1)),
                    "showing", WebOverlayManager.get().isShowing());
            default:
                throw new McpToolSpec.McpError(-32602, "未知 action: " + act
                    + "（可选 shot / click / type / read / dark / opacity）");
        }
    }

    private static String requireSel(Map<String, Object> a) throws McpToolSpec.McpError {
        String sel = Json.str(a, "selector", "");
        if (sel.isEmpty()) throw new McpToolSpec.McpError(-32602, "这个 action 需要 selector");
        return sel;
    }

    @Override
    protected Tool make(final McpToolSpec spec, final Call call) {
        final McpToolSpec s = withId(spec);
        return new Tool() {
            public McpToolSpec spec() { return s; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError {
                // 多窗口：select → call → checkpoint 必须原子，避免多条 MCP 连接交叉切换窗口状态
                synchronized (WebOverlayManager.get()) {
                    WebOverlayManager.get().select(Json.str(a, "id", ""));
                    try {
                        return call.run(a);
                    } finally {
                        WebOverlayManager.get().checkpoint();
                    }
                }
            }
        };
    }

    /**
     * 给每个 web_* 的 schema 补一个可选 id 参数。
     * 一处包装就覆盖全部 16 个工具，不用逐个改 Specs（也就不会漏）。
     */
    private static McpToolSpec withId(McpToolSpec s) {
        try {
            Map<String, Object> sch = Json.asObject(Json.parse(s.inputSchema));
            if (sch == null) return s;
            Map<String, Object> props = Json.asObject(sch.get("properties"));
            if (props == null || props.containsKey("id")) return s;
            Map<String, Object> id = new java.util.LinkedHashMap<>();
            id.put("type", "string");
            id.put("description", "窗口 id，默认 main。相同 id 复用该窗口，不同 id 新开一个");
            props.put("id", id);
            return new McpToolSpec(s.name, s.description, Json.value(sch));
        } catch (Throwable t) {
            return s;
        }
    }
}
