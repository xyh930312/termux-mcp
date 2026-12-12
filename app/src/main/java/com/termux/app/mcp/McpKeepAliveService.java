package com.termux.app.mcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * 常驻前台服务：它活着，MCP 的 HTTP 服务和隧道就活着。
 *
 * 三条续命路径：
 *  1) START_STICKY —— 被系统回收后由系统重建；
 *  2) McpReviveReceiver —— 开机、应用被替换后主动拉起；
 *  3) McpBootstrap.ensureService —— App 任意入口起来时顺带补一脚。
 *
 * 注意：这里只调 TermuxMcpServer.start，不再回头调 McpBootstrap，避免自我循环。
 */
public class McpKeepAliveService extends Service {

    private static final String CHANNEL_ID = "mcp_keepalive";
    private static final int NOTIFICATION_ID = 0x4d43; // 'MC'

    /** 幂等拉起；后台启动前台服务受限时静默失败，不抛给调用方。 */
    public static void ensure(Context context) {
        try {
            Intent i = new Intent(context, McpKeepAliveService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
            else context.startService(i);
        } catch (Throwable ignored) {
            // Android 12+ 后台启动前台服务受限，交给 START_STICKY / 下次前台时机
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, buildNotification());
        bootMcp();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, buildNotification());
        bootMcp();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void bootMcp() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            try {
                TermuxMcpServer.start(app);
            } catch (Throwable ignored) {
            }
        }, "mcp-keepalive").start();
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "MCP 服务",
                NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ch.setDescription("保持 MCP 控制通道在线");
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("MCP 服务运行中")
            .setContentText("本地 8765 · 公网隧道后台维护")
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(Notification.PRIORITY_MIN);
        return b.build();
    }
}
