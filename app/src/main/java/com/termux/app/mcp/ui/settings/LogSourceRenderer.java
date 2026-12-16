package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.SysLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 日志来源切换、DEBUG 开关与实时状态更新。 */
final class LogSourceRenderer {
    private final BridgeSettingsActivity owner;
    private final LogScreen screen;
    LogSourceRenderer(BridgeSettingsActivity owner, LogScreen screen) {
        this.owner = owner; this.screen = screen;
    }

    void renderSourceChips() {
        if (owner.logSourceRow == null) return;
        owner.logSourceRow.removeAllViews();
        int sceneCount = CrashFiles.count(owner);
        boolean adbOff = Boolean.FALSE.equals(SysLog.adbKnown());
        for (final String base : new String[]{"桥", "系统", "现场"}) {
            String label = base;
            if ("现场".equals(base) && sceneCount > 0) label = "现场 " + sceneCount;
            if ("系统".equals(base) && adbOff) label = "系统 · 未启用";
            TextView ch = BridgeUi.chip(owner, label, base.equals(owner.logSource));
            if ("系统".equals(base) && adbOff) ch.setTextColor(BridgeUi.TX4);
            ch.setOnClickListener(v -> {
                if ("系统".equals(base) && adbOff) {
                    owner.toast("无线调试未连接：Termux 里 adb connect 127.0.0.1:5555");
                    return;
                }
                if (base.equals(owner.logSource)) return;
                owner.logSource = base;
                // 换数据源就把旧关键字丢掉：从"桥"搜 tool 切到"系统"却满屏只有 tool，
                // 看着像系统只打了这些日志
                owner.searchKey = "";
                owner.lastRenderedSeq = -1;
                screen.rebuildLogsPage();
            });
            // 连上无线调试后不用重启应用：长按"系统"重新探一次
            if ("系统".equals(base)) {
                ch.setOnLongClickListener(v -> {
                    SysLog.resetProbe();
                    SysLog.probeAdb(() -> owner.runOnUiThread(() -> {
                        if (owner.isFinishing() || owner.isDestroyed()) return;
                        screen.renderSourceChips();
                        owner.toast(Boolean.TRUE.equals(SysLog.adbKnown())
                            ? "无线调试已连接" : "仍未连接，检查 adb connect");
                    }));
                    owner.toast("重新探测无线调试…");
                    return true;
                });
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = owner.dp(8);
            owner.logSourceRow.addView(ch, lp);
        }
        TextView dbg = BridgeUi.chip(owner, BridgeLog.verbose() ? "DEBUG 开" : "DEBUG 关",
            BridgeLog.verbose());
        dbg.setOnClickListener(v -> {
            BridgeLog.setVerbose(owner, !BridgeLog.verbose());
            screen.renderSourceChips();
            owner.lastRenderedSeq = -1;
            screen.renderLogRows();
        });
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp2.leftMargin = owner.dp(4);
        owner.logSourceRow.addView(dbg, dp2);
    }

    /**
     * ticker 每秒调一次，但只在真有新条目时才重建——以前这里是每秒无条件
     * removeAllViews + 重建 300 行（约 3000 个 View），主线程根本跑不完。
     */
    void maybeRenderLogs() {
        long now = System.currentTimeMillis();
        // 现场是文件列表，变化不频繁；按时间间隔刷就够，不用比对 seq
        if ("现场".equals(owner.logSource)) {
            if (now - owner.lastRenderAt < 1500L) return;
            screen.renderLogRows();
            return;
        }
        // 系统来源不是从 BridgeLog 来的，seq 永远不变：读后台快照，按时间间隔刷
        if ("系统".equals(owner.logSource)) {
            SysLog.refreshAsync();
            if (now - owner.lastRenderAt < 1200L) return;
            screen.renderLogRows();
            return;
        }
        long seq = BridgeLog.lastSeq();
        if (seq == owner.lastRenderedSeq) return;
        if (now - owner.lastRenderAt < 400L) return;
        screen.renderLogRows();
    }


    void updateLogLive() {
        if (owner.logsLive == null) return;
        // "现场"是磁盘上的文件快照，不是实时流，别写"实时"骗人
        if ("现场".equals(owner.logSource)) {
            owner.logsLive.setText("快照");
            owner.logsLive.setTextColor(BridgeUi.TX3);
            if (owner.logsDot != null) owner.logsDot.setAlpha(0.4f);
            return;
        }
        long dropped = BridgeLog.dropped();
        if (dropped > 0) {
            // logcat 异步队列溢出会丢日志：必须让用户看见，否则排障时以为没发生
            owner.logsLive.setText("丢 " + dropped);
            owner.logsLive.setTextColor(BridgeUi.RED);
        } else {
            owner.logsLive.setText(owner.paused ? "已暂停" : "实时");
            owner.logsLive.setTextColor(owner.paused ? BridgeUi.AMBER : BridgeUi.G2);
        }
        if (owner.logsDot != null) owner.logsDot.setAlpha(owner.paused ? 0.35f : 1f);
    }

    /** logcat threadtime：12-11 08:40:05.169 10683 10726 I com.termux: message */
}
