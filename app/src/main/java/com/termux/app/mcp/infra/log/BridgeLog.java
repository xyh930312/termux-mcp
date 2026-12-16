package com.termux.app.mcp.infra.log;
import com.termux.app.mcp.infra.BridgePrefs;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 桥内唯一日志门面：一次写入，四路扇出。
 *
 * <p>四路消费者：
 * <ol>
 *   <li>主环 {@link #MAIN_CAP} 条，FIFO，UI 与统计读这里；</li>
 *   <li>保底环 {@link #RESERVED_CAP} 条，只收 WARN/ERROR，<b>永不淘汰</b>——
 *       防止错误被后续 DEBUG 冲走（之前 cloudflared 刷屏就是这么丢掉错误现场的）；</li>
 *   <li>logcat，tag {@code McpBridge/<domain>}，异步写，绝不阻塞请求线程；</li>
 *   <li>崩溃快照，{@link CrashReporter} 直接读本类。</li>
 * </ol>
 *
 * <p>写入是同步入环（保证崩溃前最后一条不丢）、异步进 logcat（IO 不占调用线程）。
 * 环形缓冲写入只在 {@link #LOCK} 上做极短的数组赋值，不做格式化、不拼字符串。</p>
 */
public final class BridgeLog {

    /** 日志等级。enum 化后拼错在编译期就能拦住，不再靠字符串猜。 */
    public enum Level { DEBUG, INFO, WARN, ERROR }

    /** 日志域：UI 的来源筛选直接读它，不再靠副标题里有没有 cloudflared 去猜。 */
    public enum Domain { TUNNEL, SERVER, BLE, SHELL, SESS, TOOL, WEB, UI, BOOT, EXTERNAL, SYS }

    // 常量名保持不变，调用点无需改动；类型升级为 enum，获得编译期检查。
    // 存入 Entry 时用 .name() 转回 String，UI/序列化/导出侧仍按 String 处理。
    public static final Level DEBUG = Level.DEBUG;
    public static final Level INFO = Level.INFO;
    public static final Level WARN = Level.WARN;
    public static final Level ERROR = Level.ERROR;

    public static final Domain TUNNEL = Domain.TUNNEL;
    public static final Domain SERVER = Domain.SERVER;
    public static final Domain BLE = Domain.BLE;
    public static final Domain SHELL = Domain.SHELL;
    public static final Domain SESS = Domain.SESS;
    public static final Domain TOOL = Domain.TOOL;
    public static final Domain WEB = Domain.WEB;
    public static final Domain UI = Domain.UI;
    public static final Domain BOOT = Domain.BOOT;
    public static final Domain EXTERNAL = Domain.EXTERNAL;
    public static final Domain SYS = Domain.SYS;

    private static final int MAIN_CAP = 2000;
    private static final int RESERVED_CAP = 200;

    private static final Object LOCK = new Object();
    private static final Entry[] MAIN = new Entry[MAIN_CAP];
    private static final Entry[] RESERVED = new Entry[RESERVED_CAP];
    private static int head = 0;
    private static int size = 0;
    private static int rHead = 0;
    private static int rSize = 0;

    private static final java.util.concurrent.atomic.AtomicLong SEQ =
        new java.util.concurrent.atomic.AtomicLong(0);

    /** DEBUG 是否入环。默认关：正常运行时缓冲里几乎全是 INFO/WARN，容量利用率翻倍。 */
    private static volatile boolean verbose = false;

    private static final ThreadLocal<SimpleDateFormat> TIME =
        new ThreadLocal<SimpleDateFormat>() {
            @Override protected SimpleDateFormat initialValue() {
                return new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
            }
        };

    /** 一次工具调用的上下文：server 层 begin → 业务层 detail → server 层 end。 */
    private static final ThreadLocal<Call> CUR = new ThreadLocal<Call>();

    private static final class Call {
        String tool;
        String session;
        Domain domain = TOOL;
        final StringBuilder raw = new StringBuilder();
        // 不用 final：detail 走 copy-on-write，这样每条日志可以安全地直接引用当前 map，
        // 不必为了"防止后续修改串味"而每次都深拷贝一遍
        Map<String, String> kv = new LinkedHashMap<String, String>();
        boolean fail;
        int exit;
    }

    /** logcat 异步通道：满则丢弃 DEBUG，INFO 以上计数上报，绝不阻塞。 */
    private static final ArrayBlockingQueue<Entry> OUT = new ArrayBlockingQueue<Entry>(1024);
    private static final java.util.concurrent.atomic.AtomicLong DROPPED =
        new java.util.concurrent.atomic.AtomicLong(0);

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "bridge-log-io");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        }
    });

    static {
        IO.execute(new Runnable() {
            @Override public void run() {
                while (true) {
                    try {
                        Entry e = OUT.take();
                        toLogcat(e);
                    } catch (InterruptedException ie) {
                        return;
                    } catch (Throwable ignored) {
                        // 单条写 logcat 失败不能拖垮整条 IO 线程
                    }
                }
            }
        });
    }

    private BridgeLog() {
    }

    // ------------------------------------------------------------ 写入

    /** 兼容旧 add(level,msg,meta,dur)：域从消息推断，仅迁移期使用。 */
    public static void add(Level level, String msg, String meta, long costMs) {
        log(inferDomain(msg, meta), level, msg, meta, costMs, null);
    }

    /** 兼容旧 BridgeLog.add(msg)：等级从消息推断，仅迁移期使用。 */
    public static void add(String msg) {
        log(inferDomain(msg, null), levelOf(msg), msg, null, -1, null);
    }

    public static void d(Domain domain, String msg) {
        log(domain, DEBUG, msg, null, -1, null);
    }

    public static void i(Domain domain, String msg) {
        log(domain, INFO, msg, null, -1, null);
    }

    public static void i(Domain domain, String msg, String meta) {
        log(domain, INFO, msg, meta, -1, null);
    }

    public static void w(Domain domain, String msg) {
        log(domain, WARN, msg, null, -1, null);
    }

    /** 异常必须走这个入口：只留类名 + 首帧，不持有 Throwable 引用（否则跨线程泄漏）。 */
    public static void w(Domain domain, String msg, Throwable t) {
        log(domain, WARN, msg, null, -1, brief(t));
    }

    public static void w(Domain domain, String msg, String meta, Throwable t) {
        log(domain, WARN, msg, meta, -1, brief(t));
    }

    public static void e(Domain domain, String msg) {
        log(domain, ERROR, msg, null, -1, null);
    }

    public static void e(Domain domain, String msg, Throwable t) {
        log(domain, ERROR, msg, null, -1, brief(t));
    }

    public static void e(Domain domain, String msg, String meta, Throwable t) {
        log(domain, ERROR, msg, meta, -1, brief(t));
    }

    public static void log(Domain domain, Level level, String msg,
                           String metaRaw, long costMs, String errText) {
        Map<String, String> kv = null;
        Call c = CUR.get();
        String tool = "";
        String session = "";
        if (c != null) {
            tool = c.tool;
            session = shortId(c.session);
            // 调用上下文里的结构化字段挂到这条日志上，业务层不必重复传
            if (!c.kv.isEmpty()) kv = c.kv;
            if (!c.raw.toString().isEmpty()) {
                metaRaw = metaRaw == null || metaRaw.isEmpty()
                    ? c.raw.toString() : metaRaw + " · " + c.raw.toString();
            }
        }
        emit(domain, level, msg, kv, metaRaw, costMs, errText, tool, session);
    }

    private static void emit(Domain domain, Level level, String msg, Map<String, String> kv,
                             String metaRaw, long costMs, String errText,
                             String tool, String session) {
        if (level == DEBUG && !verbose) return;

        // 格式化与截断放在锁外：它们不参与顺序，占锁会把写日志的成本转嫁给调用线程
        long now = System.currentTimeMillis();
        String time = timeText(now);
        long mono = System.nanoTime() / 1_000_000L;
        String cmsg = clip(msg, 4000);
        String cmeta = clip(metaRaw, 2000);
        String cerr = clip(errText, 4000);

        Entry e;
        // 取号与入环必须在同一把锁内，否则高并发下后取号的线程可能先写进去，
        // 环内 seq 出现逆序，UI 的增量拉取会漏条目、排序也会乱。
        synchronized (LOCK) {
            long seq = SEQ.incrementAndGet();
            e = new Entry(seq, now, mono, time, domain.name(), level.name(), cmsg, kv, cmeta,
                costMs, cerr, tool, session);
            MAIN[head] = e;
            head = (head + 1) % MAIN_CAP;
            if (size < MAIN_CAP) size++;
            if (e.isProblem()) {
                RESERVED[rHead] = e;
                rHead = (rHead + 1) % RESERVED_CAP;
                if (rSize < RESERVED_CAP) rSize++;
            }
        }
        if (!OUT.offer(e)) {
            DROPPED.incrementAndGet();
        }
    }

    // ------------------------------------------------------------ 调用上下文

    public static void beginCall(String tool, String session) {
        Call c = new Call();
        c.tool = tool == null ? "?" : tool;
        c.session = session;
        CUR.set(c);
    }

    /** 旧式自由文本 detail：保留原串，兼容未迁移的调用点。 */
    public static void detail(String text) {
        if (text == null || text.isEmpty()) return;
        Call c = CUR.get();
        if (c == null) {
            // 无调用上下文（GATT 回调、隧道线程、ticker）→ 独立落一条，不再静默丢弃
            i(SYS, text);
            return;
        }
        if (c.raw.length() >= 240) {
            if (!c.raw.toString().endsWith("…")) c.raw.append('…');
            return;
        }
        if (c.raw.length() > 0) c.raw.append(" · ");
        c.raw.append(text);
    }

    /** 新式结构化 detail：key/value 分开存，渲染时不必再 split + indexOf 反解析。 */
    public static void detail(String key, String value) {
        if (key == null || value == null) return;
        Call c = CUR.get();
        if (c == null) {
            i(SYS, key + "=" + value);
            return;
        }
        c.kv = new LinkedHashMap<String, String>(c.kv);
        c.kv.put(key, value);
    }

    public static void detailFail(String reason) {
        Call c = CUR.get();
        if (c == null) {
            w(SYS, reason == null ? "失败" : reason);
            return;
        }
        c.fail = true;
        if (reason != null && !reason.isEmpty()) {
            c.kv = new LinkedHashMap<String, String>(c.kv);
            c.kv.put("fail", reason);
        }
    }

    /** 命令非零退出：不是桥的失败，但要留痕。级别仍 INFO，标题标 exit=N。 */
    public static void exit(int code) {
        if (code == 0) return;
        Call c = CUR.get();
        if (c == null) return;
        c.exit = code;
        c.kv = new LinkedHashMap<String, String>(c.kv);
        c.kv.put("exit", String.valueOf(code));
    }

    public static void endCall(boolean ok, long durationMs) {
        Call c = CUR.get();
        CUR.remove();
        if (c == null) return;
        boolean fail = !ok || c.fail;
        String sess = shortId(c.session);
        String title = "tool " + c.tool + " [" + sess + "] " + (fail ? "FAIL" : "ok");
        Map<String, String> kv = c.kv.isEmpty() ? null : c.kv;
        emit(TOOL, fail ? WARN : INFO, title, kv,
            c.raw.toString(), durationMs, null, c.tool, sess);
        StatsStore.bump(!fail);
    }

    // ------------------------------------------------------------ 读取

    /** 主环快照，时间正序。 */
    public static Entry[] snapshot() {
        synchronized (LOCK) {
            Entry[] out = new Entry[size];
            int start = (head - size + MAIN_CAP) % MAIN_CAP;
            for (int i = 0; i < size; i++) out[i] = MAIN[(start + i) % MAIN_CAP];
            return out;
        }
    }

    /**
     * 直接给 UI 的六字段行：time / level / msg / detail / cost / tsWall。
     * 以前是 snapshot() 拼成 "a\u0001b\u0001c" 再由 UI split 回来，纯属白绕一圈，
     * 热路径（每 400ms 一次）每秒要为此分配 1~2MB 字符串。
     */
    public static String[][] rows() {
        return rowsLast(Integer.MAX_VALUE);
    }

    /**
     * 只格式化最近 n 条（时间正序）。UI 最多显示 200 行，没必要为 2000 条全部拼字符串。
     * 注意：这是"显示窗口"而非统计全量，统计请走 count()/stats。
     */
    public static String[][] rowsLast(int n) {
        if (n <= 0) return new String[0][];
        final Entry[] src;
        synchronized (LOCK) {
            int take = Math.min(size, n);
            src = new Entry[take];
            int start = (head - size + MAIN_CAP) % MAIN_CAP;
            int from = size - take;
            for (int i = 0; i < take; i++) src[i] = MAIN[(start + from + i) % MAIN_CAP];
        }
        String[][] out = new String[src.length][];
        for (int i = 0; i < src.length; i++) {
            Entry e = src[i];
            out[i] = new String[]{e.timeText, e.level, e.msg, e.detailText(),
                String.valueOf(e.costMs), String.valueOf(e.tsWall)};
        }
        return out;
    }

    /**
     * 增量快照：只返回 seq 大于 {@code sinceSeq} 的条目。
     * UI 每 500ms 拉一次，O(n) 比较但没有任何对象分配以外的开销，不再整表重建。
     */
    public static Entry[] snapshotSince(long sinceSeq) {
        synchronized (LOCK) {
            int start = (head - size + MAIN_CAP) % MAIN_CAP;
            int from = 0;
            for (int i = 0; i < size; i++) {
                Entry e = MAIN[(start + i) % MAIN_CAP];
                if (e != null && e.seq > sinceSeq) {
                    from = i;
                    break;
                }
                from = i + 1;
            }
            Entry[] out = new Entry[Math.max(0, size - from)];
            for (int i = from; i < size; i++) out[i - from] = MAIN[(start + i) % MAIN_CAP];
            return out;
        }
    }

    /** 保底环（只含 WARN/ERROR），时间正序。 */
    public static Entry[] reserved() {
        synchronized (LOCK) {
            Entry[] out = new Entry[rSize];
            int start = (rHead - rSize + RESERVED_CAP) % RESERVED_CAP;
            for (int i = 0; i < rSize; i++) out[i] = RESERVED[(start + i) % RESERVED_CAP];
            return out;
        }
    }

    public static int count() {
        synchronized (LOCK) {
            return size;
        }
    }

    public static long dropped() {
        return DROPPED.get();
    }

    public static long lastSeq() {
        return SEQ.get();
    }

    public static boolean verbose() {
        return verbose;
    }

    /** 启动时从偏好恢复，静默设置，不打日志（避免初始化顺序问题）。 */
    public static void initVerbose(boolean on) {
        verbose = on;
    }

    /** 用户切换：写偏好 + 落一条可查的日志。 */
    public static void setVerbose(android.content.Context c, boolean on) {
        verbose = on;
        if (c != null) BridgePrefs.setVerboseLogs(c, on);
        i(SYS, "DEBUG 日志 " + (on ? "已开启" : "已关闭") + "（关闭时 DEBUG 不入缓冲）");
    }

    /** 清空：数组引用必须一并置空，否则 2000 条字符串仍被静态数组强引用着。 */
    public static void clear() {
        synchronized (LOCK) {
            java.util.Arrays.fill(MAIN, null);
            java.util.Arrays.fill(RESERVED, null);
            head = 0;
            size = 0;
            rHead = 0;
            rSize = 0;
        }
    }

    /** 复制 / 导出用：全部条目按行。 */
    public static String join() {
        Entry[] all = snapshot();
        StringBuilder sb = new StringBuilder(all.length * 96);
        for (Entry e : all) sb.append(e.line()).append('\n');
        return sb.toString();
    }

    /** 按过滤条件导出（复制尊重筛选，不再一律抄全量）。 */
    public static String join(boolean onlyProblem, String domain) {
        Entry[] all = snapshot();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Entry e : all) {
            if (onlyProblem && !e.isProblem()) continue;
            if (domain != null && !domain.isEmpty() && !domain.equals(e.domain)) continue;
            sb.append(e.line()).append('\n');
            n++;
        }
        if (n == 0) return "";
        return sb.toString();
    }

    // ------------------------------------------------------------ 兼容旧等级推断

    /** 没写等级时的兜底推断（保留旧行为，避免迁移期语义跳变）。 */
    public static Level levelOf(String message) {
        if (message == null) return INFO;
        if (message.contains("失败") || message.contains("错误") || message.contains("异常")
            || message.contains("429") || message.contains("超时")) return WARN;
        return INFO;
    }

    /** 旧调用点的域推断；新代码应直接写域，不要依赖这里。 */
    public static Domain inferDomain(String message, String meta) {
        String m = message == null ? "" : message;
        String x = meta == null ? "" : meta;
        if (m.startsWith("tool ") || x.startsWith("tool ") || "TOOL".equals(x)) return TOOL;
        if (m.contains("cloudflared") || "quic".equals(x)) return TUNNEL;
        if (m.startsWith("[系统]") || m.contains("监听") || m.contains("隧道")) return SERVER;
        if (m.contains("会话") || m.contains("session")) return SHELL;
        if (m.contains("bluetooth") || m.contains("BLE") || m.contains("GATT")) return BLE;
        return SYS;
    }

    // ------------------------------------------------------------ 内部

    private static String timeText(long ms) {
        return TIME.get().format(new Date(ms));
    }

    /** 单条消息压成一行，超长截断：不允许换行破坏列表布局。 */
    private static String clip(String s, int max) {
        if (s == null) return null;
        String one = s.replace('\r', ' ').replace('\n', ' ');
        if (one.length() <= max) return one;
        return one.substring(0, max) + "…";
    }

    /** 异常摘要：类名 + message + 首个业务帧，绝不整段堆栈（那是 crash 文件的事）。 */
    private static String brief(Throwable t) {
        if (t == null) return null;
        StringBuilder sb = new StringBuilder();
        sb.append(t.getClass().getSimpleName());
        if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 4; i++) {
            StackTraceElement el = st[i];
            if (el.getClassName().startsWith("com.termux")) {
                sb.append(" @").append(el.getMethodName()).append(':').append(el.getLineNumber());
                break;
            }
        }
        return sb.toString();
    }

    private static String shortId(String session) {
        if (session == null || session.isEmpty()) return "-";
        return session.substring(0, Math.min(8, session.length()));
    }

    /** 把一条 Entry 镜像到 logcat，tag 按域分：logcat -s McpBridge:V 或 McpBridge.BLE:V。 */
    private static void toLogcat(Entry e) {
        try {
            int pri = e.level.equals(ERROR.name()) ? android.util.Log.ERROR
                : e.level.equals(WARN.name()) ? android.util.Log.WARN
                : e.level.equals(DEBUG.name()) ? android.util.Log.DEBUG
                : android.util.Log.INFO;
            String tag = e.domain == null || e.domain.isEmpty() || e.domain.equals(SYS.name())
                ? "McpBridge" : "McpBridge." + e.domain;
            String detail = e.detailText();
            android.util.Log.println(pri, tag, e.msg
                + (detail.isEmpty() ? "" : " · " + detail)
                + (e.costMs >= 0 ? " (" + e.costMs + "ms)" : "")
                + (e.errText.isEmpty() ? "" : " ! " + e.errText));
        } catch (Throwable ignored) {
            // JVM 单测环境没有 android.util.Log，静默跳过
        }
    }
}
