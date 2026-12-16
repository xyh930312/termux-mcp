package com.termux.app.mcp.infra.tunnel;

/**
 * 重试策略：纯函数，输入时间与历史计数，输出"等多久 / 是否放弃"。
 *
 * <p>两类错误分开算账，绝不共用同一个计数器：</p>
 * <ul>
 *   <li><b>429</b> 是出口 IP 的配额，重试一次少一次。5 分钟窗口内满 6 次就停手。</li>
 *   <li><b>断线</b> 是网络抖动，20 秒一次连 6 次，之后降到 1 分钟一次，永不放弃。</li>
 * </ul>
 * <p>以前的实现只有一个 tunnel_fails，导致上午的两次 429 会把下午的断线一起判死。</p>
 */
public final class RetryPolicy {

    /** 429 的判定窗口：只有窗口内的连续失败才累计。 */
    public static final long RATE_WINDOW_MS = 5 * 60_000L;
    /** 429 每次退避 50 秒。 */
    public static final long RATE_STEP_MS = 50_000L;
    /** 窗口内满 6 次放弃。 */
    public static final int RATE_LIMIT = 6;

    /** 断线重连：前 6 次每 20 秒一次。 */
    public static final long BURST_STEP_MS = 20_000L;
    public static final int BURST = 6;
    /** 超过 6 次后降到 1 分钟一次，继续试。 */
    public static final long SLOW_STEP_MS = 60_000L;

    /** 健康检查连续失败几次才判定假活。单次抖动不重启。 */
    public static final int HEALTH_FAILS_TO_DEGRADE = 2;

    private RetryPolicy() {}

    /** 429 的决策结果。 */
    public static final class RateLimited {
        public final int count;
        public final long windowStart;
        public final long delayMs;
        public final boolean giveUp;

        RateLimited(int count, long windowStart, long delayMs, boolean giveUp) {
            this.count = count;
            this.windowStart = windowStart;
            this.delayMs = delayMs;
            this.giveUp = giveUp;
        }

        @Override public String toString() {
            return "429#" + count + (giveUp ? " 放弃" : " 退避" + (delayMs / 1000) + "s");
        }
    }

    /**
     * 收到一次 429 后的决策。
     *
     * @param now         当前毫秒
     * @param fails       已累计次数
     * @param windowStart 窗口起点（0 表示没有历史）
     */
    public static RateLimited onRateLimited(long now, int fails, long windowStart) {
        long start = windowStart;
        int count = fails;
        if (start <= 0L || now - start > RATE_WINDOW_MS) {
            start = now;
            count = 0;
        }
        count++;
        boolean giveUp = count >= RATE_LIMIT;
        return new RateLimited(count, start, giveUp ? -1L : RATE_STEP_MS, giveUp);
    }

    /** 断线重连的第 step 次（从 0 开始）应等待多久。永不返回"放弃"。 */
    public static long restartDelay(int step) {
        return step < BURST ? BURST_STEP_MS : SLOW_STEP_MS;
    }

    /** 人类可读的剩余时间。 */
    public static String human(long ms) {
        if (ms <= 0) return "0 秒";
        long s = (ms + 999) / 1000;
        if (s < 60) return s + " 秒";
        return (s / 60) + " 分 " + (s % 60) + " 秒";
    }
}
