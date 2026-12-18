package com.termux.app.mcp.infra;
import com.termux.app.mcp.infra.log.BridgeLog;
import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.SecureRandom;

/**
 * MCP 访问 token 的持有与落盘。
 *
 * <p>从 TermuxMcpServer 抽出，归入 infra 层，让隧道信标（infra/tunnel）等
 * 也能读取 token 而不必反向依赖 server 层。进程级单例：token 全局唯一。</p>
 */
public final class TokenStore {

    private static final String DIR = TermuxEnv.HOME + "/.termux-mcp";
    private static final String TOKEN_FILE = DIR + "/token";

    private static String token = "";

    private TokenStore() {}

    public static synchronized String read(Context context) {
        if (!token.isEmpty()) return token;
        token = loadOrCreate();
        return token;
    }

    /** 换 token：旧客户端立刻 401。返回新 token，调用方负责通知 server。 */
    public static synchronized String regenerate(Context context) {
        String fresh = randomToken();
        try {
            File dir = new File(DIR);
            if (!dir.exists()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(TOKEN_FILE)) {
                out.write(fresh.getBytes("UTF-8"));
            }
        } catch (Exception e) {
            BridgeLog.e(BridgeLog.SERVER, "写 token 失败", e);
        }
        token = fresh;
        BridgeLog.i(BridgeLog.SERVER, "已生成新 token");
        return fresh;
    }

    /** 设置页展示用：只露前 4 位和后 4 位。 */
    public static String masked(Context context) {
        String t = read(context);
        if (t.length() <= 8) return t;
        return t.substring(0, 4) + "…" + t.substring(t.length() - 4);
    }

    private static String loadOrCreate() {
        try {
            File f = new File(TOKEN_FILE);
            if (f.exists()) {
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int n = in.read(buf);
                    String s = new String(buf, 0, Math.max(n, 0), "UTF-8").trim();
                    if (s.length() >= 32) return s;
                }
            }
        } catch (Throwable e) {
            BridgeLog.d(BridgeLog.SERVER, "读取 token 失败，将重新生成: " + e.getMessage());
        }
        String fresh = randomToken();
        try {
            File dir = new File(DIR);
            if (!dir.exists()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(TOKEN_FILE)) {
                out.write(fresh.getBytes("UTF-8"));
            }
        } catch (Throwable e) {
            BridgeLog.e(BridgeLog.SERVER, "token 落盘失败", e);
        }
        return fresh;
    }

    private static String randomToken() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : raw) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
