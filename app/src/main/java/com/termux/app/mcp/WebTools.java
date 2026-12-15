package com.termux.app.mcp;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 网页窗工具（15 个）：TYPE_APPLICATION_OVERLAY 悬浮窗 WebView，原实现在 McpWeb。
 *
 * <p>从 TermuxToolHost.callToolInner 的 switch 逐字搬出，参数解析与默认值完全一致。
 * 状态仍由 McpWeb 的静态字段持有，本类只做「声明 + 调用」。</p>
 */
public final class WebTools {

    private final ToolContext ctx;

    public WebTools(ToolContext ctx) { this.ctx = ctx; }

    public void register(ToolRegistry reg) {
        reg.register(make(Specs.web_show, a -> Json.obj("result", ctx.context == null ? "无 Context"
                : McpWeb.show(ctx.context, Json.str(a, "url", ""),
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
                "showing", McpWeb.isShowing(), "minimized", McpWeb.isMinimized())));
        reg.register(make(Specs.web_size, a -> Json.obj("result",
                McpWeb.setSize((int) Json.num(a, "w", 320), (int) Json.num(a, "h", 180)),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_resize_test, a -> Json.obj("result",
                McpWeb.resizeTest(Json.str(a, "id", ""), (int) Json.num(a, "dx", -200)),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_min, a -> Json.obj("result", Json.num(a, "on", 1) != 0
                    ? McpWeb.minimize() : McpWeb.restore(),
                "showing", McpWeb.isShowing(), "minimized", McpWeb.isMinimized())));
        reg.register(make(Specs.web_hide, a -> Json.obj("result", McpWeb.hide(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_focus, a -> Json.obj("result", Json.num(a, "on", 1) != 0
                    ? McpWeb.focus() : McpWeb.blur(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_nav, a -> Json.obj("result", McpWeb.nav(Json.str(a, "url", "")),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_back, a -> Json.obj("result", McpWeb.back(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_forward, a -> Json.obj("result", McpWeb.forward(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_reload, a -> Json.obj("result", McpWeb.reload(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_info, a -> Json.obj("result",
                McpWeb.info() + "\n\n【全部窗口】\n" + McpWeb.listWins(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_ua, a -> Json.obj("result",
                McpWeb.setUa(Json.str(a, "ua", "default")),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_console, a -> Json.obj("result",
                McpWeb.console(Json.bool(a, "clear", false)),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_downloads, a -> Json.obj("result", McpWeb.downloads(),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_grant, a -> Json.obj("result", McpWeb.grant(ctx.context, permList(Json.str(a, "values", ""))),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_do, WebTools::webDo));
        reg.register(make(Specs.web_watch, a -> Json.obj("result",
                McpWeb.watch(Json.str(a, "action", ""),
                    Json.str(a, "selector", ""),
                    (int) Json.num(a, "max", 50),
                    Json.str(a, "key", ""),
                    (int) Json.num(a, "seconds", 20),
                    Json.str(a, "id", "")),
                "showing", McpWeb.isShowing())));
        reg.register(make(Specs.web_js, a -> Json.obj("result", McpWeb.js(Json.str(a, "js", "")),
                "showing", McpWeb.isShowing())));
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
            return McpWeb.parseColor(s);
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
                return McpWeb.shot(Json.str(a, "format", "png"), (int) Json.num(a, "quality", 85));
            case "click":
                return McpWeb.click(requireSel(a));
            case "type":
                return McpWeb.type(requireSel(a), Json.str(a, "text", ""), Json.bool(a, "submit", false));
            case "read":
                return McpWeb.read(requireSel(a), Json.str(a, "attr", ""), (int) Json.num(a, "max", 4000));
            case "dark":
                return Json.obj("result", McpWeb.setDark(Json.bool(a, "on", true)),
                    "showing", McpWeb.isShowing());
            case "opacity":
                return Json.obj("result", McpWeb.setOpacity((float) Json.dbl(a, "alpha", 1)),
                    "showing", McpWeb.isShowing());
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

    private Tool make(final McpToolSpec spec, final Call call) {
        final McpToolSpec s = withId(spec);
        return new Tool() {
            public McpToolSpec spec() { return s; }
            public String call(Map<String,Object> a) throws McpToolSpec.McpError {
                // 多窗口：调用前先把状态切到目标窗口，后面的逻辑完全不用感知 id
                McpWeb.select(Json.str(a, "id", ""));
                try {
                    return call.run(a);
                } finally {
                    // 调用完把静态状态写回窗口对象，否则新窗口在表里还是空的
                    McpWeb.checkpoint();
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

    @FunctionalInterface interface Call { String run(Map<String,Object> a) throws McpToolSpec.McpError; }
}
