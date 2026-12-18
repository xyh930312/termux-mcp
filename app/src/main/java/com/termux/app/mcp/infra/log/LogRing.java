package com.termux.app.mcp.infra.log;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** 日志环形缓冲：主环 2000 条 + 保底环 200 条，读写全部集中在这里。 */
final class LogRing {
    static final int MAIN_CAP = 2000;
    static final int RESERVED_CAP = 200;
    private static final Object LOCK = new Object();
    private static final Entry[] MAIN = new Entry[MAIN_CAP];
    private static final Entry[] RESERVED = new Entry[RESERVED_CAP];
    private static int head = 0, size = 0, rHead = 0, rSize = 0;
    private static final AtomicLong SEQ = new AtomicLong(0);

    private LogRing() {}

    static Entry append(long tsWall, long tsMono, String timeText, String domain, String level,
                        String msg, Map<String, String> kv, String metaRaw, long costMs,
                        String errText, String tool, String session) {
        synchronized (LOCK) {
            long seq = SEQ.incrementAndGet();
            Entry e = new Entry(seq, tsWall, tsMono, timeText, domain, level, msg, kv, metaRaw,
                costMs, errText, tool, session);
            MAIN[head] = e;
            head = (head + 1) % MAIN_CAP;
            if (size < MAIN_CAP) size++;
            if (e.isProblem()) {
                RESERVED[rHead] = e;
                rHead = (rHead + 1) % RESERVED_CAP;
                if (rSize < RESERVED_CAP) rSize++;
            }
            return e;
        }
    }

    static Entry[] snapshot() {
        synchronized (LOCK) {
            Entry[] out = new Entry[size];
            int start = (head - size + MAIN_CAP) % MAIN_CAP;
            for (int i = 0; i < size; i++) out[i] = MAIN[(start + i) % MAIN_CAP];
            return out;
        }
    }

    static String[][] rowsLast(int n) {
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

    static Entry[] snapshotSince(long sinceSeq) {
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

    static Entry[] reserved() {
        synchronized (LOCK) {
            Entry[] out = new Entry[rSize];
            int start = (rHead - rSize + RESERVED_CAP) % RESERVED_CAP;
            for (int i = 0; i < rSize; i++) out[i] = RESERVED[(start + i) % RESERVED_CAP];
            return out;
        }
    }

    static int count() { synchronized (LOCK) { return size; } }
    static long lastSeq() { return SEQ.get(); }
    static void clear() {
        synchronized (LOCK) {
            Arrays.fill(MAIN, null);
            Arrays.fill(RESERVED, null);
            head = size = rHead = rSize = 0;
        }
    }

    static String join(boolean onlyProblem, String domain) {
        Entry[] all = snapshot();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Entry e : all) {
            if (onlyProblem && !e.isProblem()) continue;
            if (domain != null && !domain.isEmpty() && !domain.equals(e.domain)) continue;
            sb.append(e.line()).append('\n');
            n++;
        }
        return n == 0 ? "" : sb.toString();
    }
}
