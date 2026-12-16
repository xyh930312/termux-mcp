package com.termux.app.mcp;
import com.termux.app.mcp.server.ToolStats;
import org.junit.Before;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * ToolStats 单测：统计从全局静态变量收敛到实例对象后的行为正确性。
 * 纯 JVM 运行，不依赖 Android。
 */
public class ToolStatsTest {

    private ToolStats stats;

    @Before
    public void setUp() {
        stats = ToolStats.get();
        stats.clear();
        stats.lastCount = 0;
    }

    @Test
    public void record_countsCallsAndCosts() {
        stats.record("fs_read", 100);
        stats.record("fs_read", 300);
        stats.record("web_show", 50);

        assertEquals(2, stats.callsOf("fs_read"));
        assertEquals(1, stats.callsOf("web_show"));
        assertEquals(0, stats.callsOf("never_called"));
        assertEquals(200, stats.avgOf("fs_read"));
        assertEquals(3, stats.totalCalls());
        assertEquals(150, stats.totalAvg());
    }

    @Test
    public void recordFail_tracksFailureCountAndTotalErrors() {
        stats.record("fs_read", 10);
        stats.recordFail("fs_read");
        stats.recordFail("adb_connect");

        assertEquals(1, stats.errorsOf("fs_read"));
        assertEquals(2, stats.totalErrors());
        assertEquals(2, stats.failsSnapshot().size());
    }

    @Test
    public void snapshots_areCopies() {
        stats.record("fs_read", 10);
        Map<String, Integer> snap = stats.callsSnapshot();
        snap.put("injected", 999);

        assertEquals(0, stats.callsOf("injected"));
        assertTrue(snap.containsKey("injected"));
    }

    @Test
    public void clear_resetsEverything() {
        stats.record("fs_read", 100);
        stats.recordFail("fs_read");
        stats.lastCount = 42;

        stats.clear();

        assertEquals(0, stats.totalCalls());
        assertEquals(0, stats.totalErrors());
        assertTrue(stats.callsSnapshot().isEmpty());

        // clear() 语义：只清本次运行计数，不动 lastCount（工具清单数由 listTools 维护）
        assertEquals(42, stats.lastCount);
    }
}
