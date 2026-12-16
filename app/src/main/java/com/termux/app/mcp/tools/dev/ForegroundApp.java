package com.termux.app.mcp.tools.dev;
import com.termux.app.mcp.tools.dev.reader.DevSupport;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import com.termux.shared.mcp.McpToolSpec;
import java.util.Locale;

final class ForegroundApp {
    public String foreground(Context c) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        if (!hasUsageAccess(c)) {
            return "没有「使用情况访问」权限：调 open_settings target=usage 打开后授权，再重试";
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) throw new McpToolSpec.McpError(-32001, "拿不到 UsageStatsManager", "unsupported");
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - 10 * 60 * 1000L, now);
            if (ev == null) return "查不到使用记录";
            String pkg = null;
            long ts = 0;
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                boolean fg = t == UsageEvents.Event.MOVE_TO_FOREGROUND
                    || (Build.VERSION.SDK_INT >= 29 && t == UsageEvents.Event.ACTIVITY_RESUMED);
                if (fg) { pkg = e.getPackageName(); ts = e.getTimeStamp(); }
            }
            if (pkg == null) return "最近 10 分钟没有前台切换记录";
            long ago = (now - ts) / 1000;
            return "当前前台: " + pkg + "（" + (ago < 3 ? "刚刚" : ago + " 秒前切换") + "）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "读取前台应用失败: " + t, "failed");
        }
    }

    boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }
}
