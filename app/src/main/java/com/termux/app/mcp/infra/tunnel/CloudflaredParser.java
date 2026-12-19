package com.termux.app.mcp.infra.tunnel;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * cloudflared stdout 的纯解析层：只把文本翻译成事实，不做任何决策、不碰状态。
 *
 * <p>放在这里单独成类，是为了能脱离 Android 跑单测——今天一半的 bug
 * 都出在"哪行日志算事件"这种判断上，而它们以前夹在几百行的业务代码里没法测。</p>
 */
public final class CloudflaredParser {

    /** 只认隧道域名；api/www/dash 是 cloudflared 自己的接口域名，抓错会把端点写死成 api。 */
    private static final Pattern QUICK_URL =
        Pattern.compile("https://([a-z0-9][a-z0-9-]*)\\.trycloudflare\\.com");

    private static final Pattern RATE_LIMIT = Pattern.compile(
        "provisioning failed with status 429"
            + "|quick tunnel provisioning failed with status 429"
            + "|Tunnelstore request failed");

    private static final String[] RESERVED = {"api", "www", "dash", "update", "cloudflared"};

    private static final Pattern CONN_INDEX = Pattern.compile("connIndex=(\\d+)");

    private CloudflaredParser() {}

    /** 返回可用的隧道地址；没有则 null。多次出现时返回第一个非保留域名。 */
    public static String urlFrom(String line) {
        if (line == null || line.isEmpty()) return null;
        Matcher m = QUICK_URL.matcher(line);
        while (m.find()) {
            String host = m.group(1);
            boolean reserved = false;
            for (String r : RESERVED) {
                if (r.equals(host)) {
                    reserved = true;
                    break;
                }
            }
            if (!reserved) return m.group();
        }
        return null;
    }

    /**
     * 是不是真正的配额拒绝。
     *
     * <p>必须排除 precheck 表格：那种行里带 run_id=...4292...，用 contains("429")
     * 判断会把一条已经连上的隧道当场连杀。这条规则是血的教训，写死在这里。</p>
     */
    public static boolean isRateLimited(String line) {
        if (line == null) return false;
        if (line.contains("precheck") || line.contains("run_id=")) return false;
        return RATE_LIMIT.matcher(line).find();
    }

    /** 从日志里取 connIndex；没有则返回 -1。 */
    public static int connIndex(String line) {
        if (line == null) return -1;
        Matcher m = CONN_INDEX.matcher(line);
        if (!m.find()) return -1;
        try {
            return Integer.parseInt(m.group(1));
        } catch (Throwable e) {
            return -1;
        }
    }

    /** 连接已注册到 Cloudflare 边缘。这是"地址真的可用"的唯一硬证据。 */
    public static boolean isRegistered(String line) {
        return line != null && line.contains("Registered tunnel connection");
    }

    /** 连接被对端摘掉 / 客户端正在重连。用于把 UP 降级，避免假"已连接"。 */
    public static boolean isConnectionLost(String line) {
        if (line == null) return false;
        return line.contains("Connection terminated")
            || line.contains("Unregistered tunnel connection")
            || line.contains("Retrying connection");
    }

    /** 是否值得留在日志里（cloudflared 启动一次会吐 40+ 行 precheck 噪声）。 */
    public static boolean worthKeeping(String line) {
        if (line == null || line.isEmpty()) return false;
        if (line.contains("precheck") || line.contains("run_id=")) return false;
        if (line.contains("|") && line.contains("+---")) return false;
        return line.contains("trycloudflare.com")
            || line.contains("Registered tunnel connection")
            || line.contains("Unregistered")
            || line.contains("Connection terminated")
            || line.contains("Retrying")
            || line.contains("ERR")
            || line.contains("error=")
            || line.contains("429")
            || line.contains("rate limit");
    }
}
