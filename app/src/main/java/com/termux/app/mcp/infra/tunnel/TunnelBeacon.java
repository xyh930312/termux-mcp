package com.termux.app.mcp.infra.tunnel;
import com.termux.app.mcp.infra.TokenStore;
import com.termux.app.mcp.infra.log.BridgeLog;
import android.content.Context;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 域名播报：隧道地址变了就推一条 ntfy，客户端可以自动跟随。 */
public final class TunnelBeacon {

    /** 主题由 token 派生，别人猜不到。 */
    private static final String TOPIC_PREFIX = "dbt-";

    private TunnelBeacon() {}

    public static void announce(Context context, String url) {
        if (url == null || url.isEmpty()) return;
        final String topic = topicFor(TokenStore.read(context));
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("https://ntfy.sh/" + topic).openConnection();
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setConnectTimeout(10_000);
                c.setReadTimeout(10_000);
                c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
                byte[] body = (url + "/mcp").getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
                int code = c.getResponseCode();
                BridgeLog.i(BridgeLog.TUNNEL, "地址播报 " + (code / 100 == 2 ? "成功" : "失败 " + code) + " · " + topic);
            } catch (Throwable e) {
                BridgeLog.w(BridgeLog.TUNNEL, "地址播报失败", e);
            } finally {
                if (c != null) c.disconnect();
            }
        }, "mcp-beacon").start();
    }

    public static String topicFor(String token) {
        if (token == null || token.isEmpty()) return TOPIC_PREFIX + "anonymous";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", dig[i] & 0xff));
            return TOPIC_PREFIX + sb;
        } catch (Throwable ignored) {
            // 理论上不会失败；退回 hashCode 仅保证不崩
            return TOPIC_PREFIX + String.format("%08x", token.hashCode());
        }
    }
}
