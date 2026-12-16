package com.termux.app.mcp.ui.service;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.tunnel.TunnelManager;
import com.termux.app.mcp.server.TermuxMcpServer;
import com.termux.app.mcp.ui.settings.BridgeSettingsActivity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 常驻前台服务：它活着，MCP 的 HTTP 服务和隧道就活着。
 *
 * <p>三条续命路径：</p>
 * <ol>
 *   <li>START_STICKY —— 被系统回收后由系统重建；</li>
 *   <li>ReviveReceiver —— 开机、应用被替换后主动拉起；</li>
 *   <li>Bootstrap.ensureService —— App 任意入口起来时顺带补一脚。</li>
 * </ol>
 *
 * <p>通知承担两件事：点一下进服务面板（contentIntent），以及实时反映隧道状态
 * （3 秒一轮，文本没变就不 notify，避免撞系统的更新节流）。</p>
 *
 * <p>注意：这里只调 TermuxMcpServer.start，不再回头调 Bootstrap，避免自我循环。</p>
 */
public class KeepAliveService extends Service {

    /** 渠道属性创建后不可修改，所以换了个 id；旧的会在首次启动时删掉。 */
    private static final String CHANNEL_ID = "mcp_keepalive_v2";
    private static final String CHANNEL_ID_OLD = "mcp_keepalive";
    private static final int NOTIFICATION_ID = 0x4d43; // 'MC'
    private static final long TICK_MS = 3000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private String lastText;

    /** 幂等拉起；后台启动前台服务受限时静默失败，不抛给调用方。 */
    public static void ensure(Context context) {
        try {
            Intent i = new Intent(context, KeepAliveService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
            else context.startService(i);
        } catch (Throwable ignored) {
            // Android 12+ 后台启动前台服务受限，交给 START_STICKY / 下次前台时机
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                refresh();
            } catch (Throwable ignored) {
            } finally {
                handler.postDelayed(this, TICK_MS);   // 单次失败不影响下一轮
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        startForeground(NOTIFICATION_ID, buildNotification());
        handler.postDelayed(tick, TICK_MS);
        bootMcp();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, buildNotification());
        bootMcp();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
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

    // ------------------------------------------------------------ 通知

    /** 只在文本真的变了才更新；同一条通知反复 notify 会撞系统节流。 */
    private void refresh() {
        String text = fullText();
        if (text.equals(lastText)) return;
        try {
            if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification());
            lastText = text;               // 只有推成功才记账，失败下轮还能补
        } catch (Throwable ignored) {
        }
    }

    /** 标题 + 副标题整体比较：只看域名会漏掉状态词的变化。 */
    private String fullText() {
        return BridgePrefs.getPort(this) + "|" + stateWord() + "|" + statusLine();
    }

    /** 副标题：拿到域名就显示域名，没拿到给出当前动作。 */
    private String statusLine() {
        String url = BridgePrefs.getTunnelUrl(this);
        if (url != null && !url.isEmpty()) return url.replace("https://", "");
        switch (com.termux.app.TermuxApplication.mcpDependencies().tunnel().state()) {
            case STARTING: return "正在建立隧道…";
            case BACKOFF:  return "隧道重试中…";
            case STOPPED:  return "隧道未启动";
            default:       return "等待域名…";
        }
    }

    /** 标题里的状态词：通知栏只有一行，用四态粗粒度，和 HTTP 一样以能不能用为准。 */
    private String stateWord() {
        switch (com.termux.app.TermuxApplication.mcpDependencies().tunnel().state()) {
            case UP:       return "已连接";
            case STARTING: return "连接中";
            case BACKOFF:  return "等待重试";
            default:       return "未启动";
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26 || nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "MCP 服务",
            NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setDescription("保持 MCP 控制通道在线");
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
        try {
            nm.deleteNotificationChannel(CHANNEL_ID_OLD);
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification() {
        ensureChannel();
        int port = BridgePrefs.getPort(this);

        Intent i = new Intent(this, BridgeSettingsActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                 | Intent.FLAG_ACTIVITY_CLEAR_TOP
                 | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int pf = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) pf |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, pf);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("MCP " + port + " · " + stateWord())
            .setContentText(statusLine())
            .setContentIntent(pi)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }
}
