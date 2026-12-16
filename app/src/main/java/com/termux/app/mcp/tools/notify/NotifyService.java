package com.termux.app.mcp.tools.notify;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import com.termux.shared.mcp.McpToolSpec;

import java.util.List;
import java.util.Locale;

/**
 * 通知读取服务 + 通知发送 + 媒体控制。
 *
 * <p>读取必须由系统绑定一个 {@link NotificationListenerService} 才能拿到
 * {@code getActiveNotifications()}；服务本身不常驻逻辑，只做实例登记。
 * 媒体控制依赖同一份「通知使用权」：{@code getActiveSessions} 要求调用方是
 * 已授权的监听器，直接调 {@code AudioManager.dispatchMediaKeyEvent} 对普通
 * 应用是静默失败的。</p>
 */
public final class NotifyService extends NotificationListenerService {

    private static volatile NotifyService inst;

    static final String CHANNEL_ID = "mcp_msg";
    static final String CHANNEL_NAME = "MCP 消息";

    @Override
    public void onListenerConnected() {
        inst = this;
    }

    @Override
    public void onDestroy() {
        if (inst == this) inst = null;
        super.onDestroy();
    }

    static StatusBarNotification[] active() {
        NotifyService s = inst;
        if (s == null) return null;
        try {
            return s.getActiveNotifications();
        } catch (SecurityException e) {
            return null;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 是否已经在系统设置里授权了通知读取。 */
    public static boolean granted(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            return nm.isNotificationListenerAccessGranted(new ComponentName(c, NotifyService.class));
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== notify ====================

    public static String notifyAction(Context c, String action, int id, String title, String body)
            throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        String a = action == null ? "list" : action.trim().toLowerCase(Locale.ROOT);
        switch (a) {
            case "list": return list(c);
            case "send": return send(c, id, title, body);
            case "cancel": return cancel(c, id);
            default:
                throw new McpToolSpec.McpError(-32602,
                    "action 只能是 list / send / cancel", "invalid_argument");
        }
    }

    static String list(Context c) throws McpToolSpec.McpError {
        if (!granted(c)) {
            return "没有通知读取权限：调 open_settings target=notification_listener 打开开关后重试";
        }
        StatusBarNotification[] arr = active();
        if (arr == null) {
            return "服务还没被系统绑定（授权后可能要等几秒，或重启一次应用）";
        }
        if (arr.length == 0) return "当前没有通知";
        StringBuilder sb = new StringBuilder("共 " + arr.length + " 条：\n");
        int shown = 0;
        for (StatusBarNotification sbn : arr) {
            if (shown >= 30) { sb.append("…还有 ").append(arr.length - shown).append(" 条\n"); break; }
            Notification n = sbn.getNotification();
            Bundle ex = n == null ? null : n.extras;
            String title = ex == null ? null : ex.getString(Notification.EXTRA_TITLE);
            String text = ex == null ? null : ex.getString(Notification.EXTRA_TEXT);
            if (text == null && ex != null) text = ex.getCharSequence(Notification.EXTRA_TEXT) == null
                ? null : ex.getCharSequence(Notification.EXTRA_TEXT).toString();
            long age = (System.currentTimeMillis() - sbn.getPostTime()) / 1000;
            sb.append("- [").append(sbn.getPackageName()).append("] ");
            if (title != null && !title.isEmpty()) sb.append(title);
            if (text != null && !text.isEmpty()) sb.append("：").append(oneLine(text, 80));
            sb.append("  (").append(age < 60 ? age + "s" : (age / 60) + "min").append("前)\n");
            shown++;
        }
        return sb.toString().trim();
    }

    static String send(Context c, int id, String title, String body) throws McpToolSpec.McpError {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) throw new McpToolSpec.McpError(-32001, "拿不到 NotificationManager", "unsupported");
        if (title == null || title.isEmpty()) title = "MCP";
        if (body == null) body = "";
        try {
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("通过 MCP 发出的提示");
                nm.createNotificationChannel(ch);
                b = new Notification.Builder(c, CHANNEL_ID);
            } else {
                b = new Notification.Builder(c);
            }
            b.setSmallIcon(android.R.drawable.stat_notify_chat)
             .setContentTitle(title)
             .setContentText(body)
             .setStyle(new Notification.BigTextStyle().bigText(body))
             .setAutoCancel(true);
            nm.notify(id, b.build());
            return "已发送通知 id=" + id + "（" + title + "）";
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001,
                "发通知失败（Android 13+ 需要 POST_NOTIFICATIONS）: " + t, "failed");
        }
    }

    static String cancel(Context c, int id) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return "拿不到 NotificationManager";
        nm.cancel(id);
        return "已撤回通知 id=" + id;
    }

    // ==================== media ====================

    public static String media(Context c, String action) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        String a = action == null ? "state" : action.trim().toLowerCase(Locale.ROOT);
        if (!granted(c)) {
            return "媒体控制需要通知使用权：调 open_settings target=notification_listener 授权后重试";
        }
        List<MediaController> list;
        try {
            MediaSessionManager msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) throw new McpToolSpec.McpError(-32001, "拿不到 MediaSessionManager", "unsupported");
            list = msm.getActiveSessions(new ComponentName(c, NotifyService.class));
        } catch (SecurityException se) {
            throw new McpToolSpec.McpError(-32001,
                "没有读取媒体会话的权限：先在系统里开启本应用的通知使用权", "permission_denied");
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "查媒体会话失败: " + t, "failed");
        }
        if (list == null || list.isEmpty()) return "当前没有活跃的媒体会话（先打开一个音乐/视频 App）";
        MediaController mc = list.get(0);
        MediaController.TransportControls tc = mc.getTransportControls();
        switch (a) {
            case "play": tc.play(); break;
            case "pause": tc.pause(); break;
            case "next": tc.skipToNext(); break;
            case "prev": tc.skipToPrevious(); break;
            case "stop": tc.stop(); break;
            case "state": break;
            default:
                throw new McpToolSpec.McpError(-32602,
                    "action 只能是 play / pause / next / prev / stop / state", "invalid_argument");
        }
        return describe(mc, a);
    }

    static String describe(MediaController mc, String acted) {
        StringBuilder sb = new StringBuilder();
        if (!"state".equals(acted)) sb.append("已执行 ").append(acted).append('\n');
        PlaybackState ps = mc.getPlaybackState();
        sb.append("状态: ").append(ps == null ? "未知" : playText(ps.getState())).append('\n');
        MediaMetadata md = mc.getMetadata();
        if (md != null) {
            String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
            String album = md.getString(MediaMetadata.METADATA_KEY_ALBUM);
            if (title != null) sb.append("标题: ").append(title).append('\n');
            if (artist != null) sb.append("艺术家: ").append(artist).append('\n');
            if (album != null) sb.append("专辑: ").append(album).append('\n');
            long dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (dur > 0) sb.append("时长: ").append(dur / 1000).append(" 秒\n");
        }
        if (ps != null && ps.getPosition() > 0) {
            sb.append("进度: ").append(ps.getPosition() / 1000).append(" 秒\n");
        }
        sb.append("来源: ").append(mc.getPackageName());
        return sb.toString().trim();
    }

    static String playText(int st) {
        switch (st) {
            case PlaybackState.STATE_PLAYING: return "播放中";
            case PlaybackState.STATE_PAUSED: return "已暂停";
            case PlaybackState.STATE_STOPPED: return "已停止";
            case PlaybackState.STATE_BUFFERING: return "缓冲中";
            case PlaybackState.STATE_NONE: return "空闲";
            case PlaybackState.STATE_ERROR: return "出错";
            default: return "状态 " + st;
        }
    }

    static String oneLine(String s, int max) {
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}