package com.termux.app.mcp.infra.tunnel;
import java.util.Locale;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import com.termux.app.mcp.infra.TermuxEnv;
import java.io.File;
import java.io.FileWriter;

/**
 * 隧道事件单独落盘。
 *
 * <p>为什么不能只靠环形缓冲：{@link BridgeLog} 只有 2000 条，工具调用一多，几秒就把隧道日志冲干净；
 * logcat 那边按 uid 抓 300 行，更是留不住。结果就是"隧道半夜断了、早上发现域名变了"，
 * 但没有任何证据能说明它是超时、被限流、还是被系统杀了。这里按天写文件，保留最近 3 天。</p>
 */
public final class TunnelLog {

    private static final int KEEP_DAYS = 3;
    private static final long MAX_BYTES = 256 * 1024;
    private static final java.text.SimpleDateFormat TS =
        new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    /** cloudflared 自己带 ISO 时间戳的行不再补前缀，免得一行两个时间。 */
    private static final java.util.regex.Pattern HAS_ISO =
        java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");
    private static int writes;

    private TunnelLog() {}

    public static synchronized void append(String msg) {
        if (msg == null) return;
        try {
            String day = new java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
                .format(new java.util.Date());
            File f = new File(TermuxEnv.HOME, "tunnel-" + day + ".log");
            if (f.length() > MAX_BYTES) {
                File old = new File(TermuxEnv.HOME, "tunnel-" + day + ".log.1");
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                //noinspection ResultOfMethodCallIgnored
                f.renameTo(old);
            }
            FileWriter w = new FileWriter(f, true);
            try {
                if (!HAS_ISO.matcher(msg).find()) {
                    w.write(TS.format(new java.util.Date()));
                    w.write("  ");
                }
                w.write(msg);
                w.write('\n');
            } finally {
                w.close();
            }
            // 每行都 do 一遍 listFiles+sort 太浪费，攒够一批再清
            if (++writes % 64 == 0) prune();
        } catch (Throwable ignored) {
        }
    }

    private static void prune() {
        File dir = new File(TermuxEnv.HOME);
        File[] all = dir.listFiles();
        if (all == null) return;
        List<File> mine = new ArrayList<File>();
        for (File f : all) {
            if (f.isFile() && f.getName().startsWith("tunnel-")
                && !f.getName().endsWith(".1")) mine.add(f);
        }
        if (mine.size() <= KEEP_DAYS) return;
        Collections.sort(mine, (a, b) -> a.getName().compareTo(b.getName()));
        for (int i = 0; i < mine.size() - KEEP_DAYS; i++) {
            //noinspection ResultOfMethodCallIgnored
            mine.get(i).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(mine.get(i).getPath() + ".1").delete();
        }
    }
}
