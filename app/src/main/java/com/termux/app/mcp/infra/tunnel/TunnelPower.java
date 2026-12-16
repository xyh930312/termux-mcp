package com.termux.app.mcp.infra.tunnel;
import android.content.Context;
import android.os.PowerManager;

/** 隧道运行期间的唤醒锁管理。 */
final class TunnelPower {
    private PowerManager.WakeLock wakeLock;

    void keepAwake(Context c) {
        if (c == null) return;
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                if (pm == null) return;
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "termux:mcp-tunnel");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(60_000L);
        } catch (Throwable ignored) {
        }
    }

    void release() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {
        }
    }

}
