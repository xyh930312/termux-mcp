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

final class ClipboardTool {
    public String clip(Context c, String action, String text) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) throw new McpToolSpec.McpError(-32001, "拿不到 ClipboardManager", "unsupported");
        String a = action == null ? "get" : action.trim().toLowerCase(Locale.ROOT);
        if (a.equals("set")) {
            if (text == null || text.isEmpty()) {
                throw new McpToolSpec.McpError(-32602, "action=set 需要 text", "invalid_argument");
            }
            try {
                cm.setPrimaryClip(ClipData.newPlainText("mcp", text));
                return "已写入剪贴板（" + text.length() + " 字符）";
            } catch (Throwable t) {
                throw new McpToolSpec.McpError(-32001, "写剪贴板失败: " + t, "failed");
            }
        }
        // get：Android 10+ 只允许有焦点的应用读，后台调用大概率拿不到
        try {
            if (!cm.hasPrimaryClip()) {
                return "读不到剪贴板内容（Android 10+ 限制后台应用；返回空不代表真的空，"
                    + "把 Termux 切到前台再调用，或走 adb_shell）";
            }
            ClipData d = cm.getPrimaryClip();
            if (d == null || d.getItemCount() == 0) {
                return "读不到内容（Android 10+ 限制后台应用读剪贴板；"
                    + "把 Termux 切到前台再试，或用 adb_shell 读）";
            }
            ClipData.Item item = d.getItemAt(0);
            CharSequence cs = item.coerceToText(c);
            if (cs == null) return "剪贴板里不是文本";
            String s = cs.toString();
            if (s.length() > 4000) s = s.substring(0, 4000) + "…";
            return s;
        } catch (Throwable t) {
            return "读剪贴板失败（后台限制）: " + t;
        }
    }

}
