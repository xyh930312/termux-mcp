package com.termux.app.mcp.infra.log;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条日志的唯一表示。所有日志源（桥自己、cloudflared、logcat 反向读取）最终都归一到这里。
 *
 * <p>字段不可变，跨线程安全。{@link #seq} 是排序的唯一依据，不依赖墙钟——用户改系统时间或
 * 时区跳变都不会让顺序错乱；{@link #tsMono} 用于算时间差（单调时钟，不受改时间影响）。</p>
 */
public final class Entry {

    public final long seq;
    /** 墙钟，给人看。 */
    public final long tsWall;
    /** 单调时钟毫秒，算间隔用。 */
    public final long tsMono;
    /** 已格式化的 HH:mm:ss.SSS，写入时算好，渲染时不再碰 SimpleDateFormat。 */
    public final String timeText;
    /** TUNNEL / SERVER / BLE / SHELL / TOOL / WEB / UI / BOOT / EXTERNAL / SYS。 */
    public final String domain;
    /** DEBUG / INFO / WARN / ERROR。 */
    public final String level;
    public final String msg;
    /** 新式结构化字段，可为空 Map。 */
    public final Map<String, String> kv;
    /** 旧式 detail 原始串（"a · b"），兼容未迁移的调用点；新代码应使用 kv。 */
    public final String metaRaw;
    /** 耗时毫秒，-1 表示无。 */
    public final long costMs;
    /** 异常摘要（首帧 + 类名），可为空。 */
    public final String errText;
    /** 触发本次日志的工具名，可为空。 */
    public final String tool;
    /** MCP 会话 id 前 8 位，可为空。 */
    public final String session;

    Entry(long seq, long tsWall, long tsMono, String timeText, String domain, String level,
          String msg, Map<String, String> kv, String metaRaw, long costMs, String errText,
          String tool, String session) {
        this.seq = seq;
        this.tsWall = tsWall;
        this.tsMono = tsMono;
        this.timeText = timeText == null ? "" : timeText;
        this.domain = domain == null ? BridgeLog.SYS.name() : domain;
        this.level = level == null ? BridgeLog.INFO.name() : level;
        this.msg = msg == null ? "" : msg;
        this.kv = kv == null ? new LinkedHashMap<String, String>() : kv;
        this.metaRaw = metaRaw == null ? "" : metaRaw;
        this.costMs = costMs;
        this.errText = errText == null ? "" : errText;
        this.tool = tool == null ? "" : tool;
        this.session = session == null ? "" : session;
    }

    public boolean isError() {
        return level.equals(BridgeLog.ERROR.name());
    }

    public boolean isWarn() {
        return level.equals(BridgeLog.WARN.name());
    }

    /** 需要被保底环长期留存的条目。 */
    public boolean isProblem() {
        return isError() || isWarn();
    }

    public boolean isDebug() {
        return level.equals(BridgeLog.DEBUG.name());
    }

    /** 结构化字段拼成 "k=v · k=v"；无 kv 时退回旧式串，两者都空返回 ""。 */
    public String detailText() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : kv.entrySet()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(e.getKey()).append('=').append(oneline(e.getValue()));
        }
        if (sb.length() == 0) return metaRaw;
        if (!metaRaw.isEmpty()) sb.append(" · ").append(metaRaw);
        return sb.toString();
    }

    /** 单行化：伪装成一条日志的东西不该因为内容里有个换行就把导出文件撑成两倍行数。 */
    private static String oneline(String s) {
        if (s == null) return "";
        if (s.indexOf('\n') < 0 && s.indexOf('\r') < 0) return s;
        return s.replace("\r\n", "␊").replace('\n', '␊').replace('\r', '␊');
    }

    /** 一行文本形式，复制 / 导出用。 */
    public String line() {
        StringBuilder sb = new StringBuilder();
        sb.append(timeText).append(' ').append(level);
        if (!domain.isEmpty() && !domain.equals(BridgeLog.SYS.name())) {
            sb.append(" [").append(domain).append(']');
        }
        sb.append(' ').append(oneline(msg));
        String d = detailText();
        if (!d.isEmpty()) sb.append(" · ").append(d);
        if (costMs >= 0) sb.append(" (").append(costMs).append("ms)");
        if (!errText.isEmpty()) sb.append('\n').append(errText);
        return sb.toString();
    }
}
