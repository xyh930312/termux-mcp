package com.termux.app.mcp.infra.log;

import java.util.Map;
import android.content.Context;
import android.content.SharedPreferences;

/**
 * 调用量落盘：按小时、按天两个整数桶。
 *
 * <p>统计页的 7D / 30D 趋势以前是从内存里 2000 条日志反推的——重启即归零，
 * 等于给了个永远画不出东西的空图。这里改成持久计数，历史才是真的。</p>
 */
public final class StatsStore {

    private static volatile SharedPreferences sp;
    private static final Object LOCK = new Object();

    private StatsStore() {
    }

    public static void init(Context c) {
        if (c == null) return;
        sp = c.getApplicationContext().getSharedPreferences("mcp_stats", Context.MODE_PRIVATE);
        prune();
    }

    public static boolean ready() {
        return sp != null;
    }

    /** 每完成一次工具调用加一（含失败，失败也是调用）。 */
    public static void bump() {
        bump(true);
    }

    public static void bump(boolean ok) {
        SharedPreferences p = sp;
        if (p == null) return;
        long now = System.currentTimeMillis();
        String h = "h" + (now / 3600000L);
        String d = "d" + (now / 86400000L);
        String e = "e" + (now / 86400000L);
        synchronized (LOCK) {
            SharedPreferences.Editor ed = p.edit();
            ed.putInt(h, p.getInt(h, 0) + 1);
            ed.putInt(d, p.getInt(d, 0) + 1);
            if (!ok) ed.putInt(e, p.getInt(e, 0) + 1);
            ed.apply();
        }
    }

    /** 累计调用：所有日桶求和（保留 40 天，够看趋势也够看总量）。 */
    public static long total() {
        return sumPrefix("d");
    }

    /** 累计失败：所有错误日桶求和。 */
    public static long totalErrors() {
        return sumPrefix("e");
    }

    private static long sumPrefix(String prefix) {
        SharedPreferences p = sp;
        if (p == null) return 0;
        long sum = 0;
        for (Map.Entry<String, ?> en : p.getAll().entrySet()) {
            String k = en.getKey();
            if (k == null || !k.startsWith(prefix)) continue;
            Object v = en.getValue();
            if (v instanceof Integer) sum += (Integer) v;
            else if (v instanceof Long) sum += (Long) v;
        }
        return sum;
    }

    /** 最近 n 小时（含当前小时），时间正序。 */
    public static int[] hourly(int n) {
        int[] out = new int[n];
        SharedPreferences p = sp;
        if (p == null) return out;
        long nowH = System.currentTimeMillis() / 3600000L;
        for (int i = 0; i < n; i++) out[i] = p.getInt("h" + (nowH - n + 1 + i), 0);
        return out;
    }

    /** 最近 n 天（含今天），时间正序。 */
    public static int[] daily(int n) {
        int[] out = new int[n];
        SharedPreferences p = sp;
        if (p == null) return out;
        long nowD = System.currentTimeMillis() / 86400000L;
        for (int i = 0; i < n; i++) out[i] = p.getInt("d" + (nowD - n + 1 + i), 0);
        return out;
    }

    /** 清掉 40 天前的桶，避免无限增长。 */
    public static void prune() {
        SharedPreferences p = sp;
        if (p == null) return;
        long keepH = System.currentTimeMillis() / 3600000L - 24L * 40;
        long keepD = System.currentTimeMillis() / 86400000L - 40;
        SharedPreferences.Editor e = p.edit();
        boolean any = false;
        for (String k : p.getAll().keySet()) {
            if (k == null || k.length() < 2) continue;
            try {
                long n = Long.parseLong(k.substring(1));
                if ((k.charAt(0) == 'h' && n < keepH)
                    || ((k.charAt(0) == 'd' || k.charAt(0) == 'e') && n < keepD)) {
                    e.remove(k);
                    any = true;
                }
            } catch (Throwable ignored) {
            }
        }
        if (any) e.apply();
    }
}
