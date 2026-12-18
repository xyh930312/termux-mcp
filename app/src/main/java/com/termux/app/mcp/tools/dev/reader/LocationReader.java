package com.termux.app.mcp.tools.dev.reader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Arrays;
import android.content.Context;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import com.termux.shared.mcp.McpToolSpec;

import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 设备自身能力：状态读取、音视频外设控制、传感器、剪贴板、定位、前台应用。
 *
 * <p>与 Ble/Usb 不同，这些全是 Android 框架调用，不依赖外部进程；除亮度、前台应用
 * 需要特殊授权外，其余只要 manifest 声明过的 normal 权限就能用。</p>
 */
/** 定位与 GNSS（含 gnss 星历/星座格式化）（由 DeviceState 拆分，行为等价）。 */
public final class LocationReader {

    public static String location(Context c, String action, String provider, int ms)
            throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) throw new McpToolSpec.McpError(-32001, "拿不到 LocationManager", "unsupported");
        String a = action == null ? "last" : action.trim().toLowerCase(Locale.ROOT);
        if (a.equals("gnss") || a.equals("sat") || a.equals("satellites")) return gnss(c, ms);
        String prov = provider == null ? "" : provider.trim();
        if (prov.isEmpty()) {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) prov = LocationManager.GPS_PROVIDER;
            else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) prov = LocationManager.NETWORK_PROVIDER;
            else return "定位服务没开（GPS 和网络定位都关闭）";
        }
        boolean gps = LocationManager.GPS_PROVIDER.equals(prov);
        if (!lm.isProviderEnabled(prov)) {
            return "定位服务没开（" + prov + " 不可用）";
        }
        if (a.equals("last")) {
            Location l = null;
            try { l = lm.getLastKnownLocation(prov); } catch (Throwable ignored) {}
            if (l == null) return "没有缓存位置（" + prov + "），用 action=once 现取一次";
            return DevSupport.format(l, prov, "缓存");
        }
        int wait = ms > 0 ? Math.min(ms, 30000) : 12000;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Location> got = new AtomicReference<>();
        LocationListener listener = new LocationListener() {
            public void onLocationChanged(Location l) { got.compareAndSet(null, l); latch.countDown(); }
            public void onStatusChanged(String p, int st, Bundle b) {}
            public void onProviderEnabled(String p) {}
            public void onProviderDisabled(String p) {}
        };
        try {
            lm.requestSingleUpdate(prov, listener, Looper.getMainLooper());
            latch.await(wait, TimeUnit.MILLISECONDS);
        } catch (SecurityException se) {
            throw new McpToolSpec.McpError(-32001,
                "没有定位权限：先 ble_grant 或系统设置里给 ACCESS_FINE_LOCATION", "permission_denied");
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "取定位失败: " + t, "failed");
        } finally {
            try { lm.removeUpdates(listener); } catch (Throwable ignored) {}
        }
        Location l = got.get();
        if (l == null) {
            // GPS 室内无结果，换网络定位兜底
            if (gps) {
                Location n = null;
                try { n = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER); } catch (Throwable ignored) {}
                if (n != null) return DevSupport.format(n, LocationManager.NETWORK_PROVIDER, "GPS 超时，回退网络缓存");
            }
            return "等 " + wait + "ms 没拿到定位（室内 GPS 常无结果，试试 provider=network）";
        }
        return DevSupport.format(l, prov, "实时");
    }

    public static String gnss(Context c, int ms) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        if (Build.VERSION.SDK_INT < 24) return "Android 7 以下没有 GnssStatus，读不到卫星信息";
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) throw new McpToolSpec.McpError(-32001, "拿不到 LocationManager", "unsupported");
        final int wait = ms > 0 ? Math.min(ms, 10000) : 3000;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<GnssStatus> got = new AtomicReference<>();
        GnssStatus.Callback cb = new GnssStatus.Callback() {
            @Override public void onSatelliteStatusChanged(GnssStatus status) {
                got.set(status);                 // 每帧都更新，超时时取最新一帧
                if (hasFix(status)) latch.countDown();   // 等到有卫星参与定位才提前返回
            }
        };
        final LocationListener kick = new LocationListener() {
            public void onLocationChanged(Location l) {}
            public void onStatusChanged(String p, int st, Bundle b) {}
            public void onProviderEnabled(String p) {}
            public void onProviderDisabled(String p) {}
        };
        try {
            boolean ok;
            if (Build.VERSION.SDK_INT >= 30) ok = lm.registerGnssStatusCallback(cb, new Handler(Looper.getMainLooper()));
            else ok = lm.registerGnssStatusCallback(cb);
            if (!ok) return "注册 GNSS 回调失败：可能没有定位权限（先给 ACCESS_FINE_LOCATION）";
            // 很多机型不主动推 GnssStatus：先发起一次 GPS 定位把 GNSS 引擎叫醒
            try { lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, kick, Looper.getMainLooper()); } catch (Throwable ignored) {}
            try { latch.await(wait, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        } catch (SecurityException se) {
            throw new McpToolSpec.McpError(-32001, "没有定位权限：先给 ACCESS_FINE_LOCATION", "permission_denied");
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "读卫星状态失败: " + t, "failed");
        } finally {
            try { lm.removeUpdates(kick); } catch (Throwable ignored) {}
            try { lm.unregisterGnssStatusCallback(cb); } catch (Throwable ignored) {}
        }
        GnssStatus s = got.get();
        if (s == null) return "等 " + wait + "ms 没收到卫星状态（室内常见，去窗边或室外再试；也可先 location provider=gps 预热一下）";
        if (!hasFix(s)) return formatGnss(s) + "\n（等了 " + wait + "ms 仍没锁定：以上是最新一帧，参与定位 0 颗）";
        return formatGnss(s);
    }

    static String formatGnss(GnssStatus s) {
        int n = s.getSatelliteCount();
        int used = 0;
        for (int i = 0; i < n; i++) if (s.usedInFix(i)) used++;
        StringBuilder sb = new StringBuilder();
        sb.append("卫星: 共 ").append(n).append(" 颗，参与定位 ").append(used).append(" 颗\n");

        LinkedHashMap<Integer, int[]> cnt = new LinkedHashMap<>();
        LinkedHashMap<Integer, double[]> snr = new LinkedHashMap<>();
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
            int ct = s.getConstellationType(i);
            int[] a = cnt.get(ct);
            if (a == null) { a = new int[2]; cnt.put(ct, a); }
            a[0]++;
            if (s.usedInFix(i)) a[1]++;
            double[] b = snr.get(ct);
            if (b == null) { b = new double[3]; snr.put(ct, b); }
            float cn = s.getCn0DbHz(i);
            if (cn > 0) { b[0] += cn; b[1] = Math.max(b[1], cn); b[2]++; }
        }
        for (Map.Entry<Integer, int[]> e : cnt.entrySet()) {
            int ct = e.getKey();
            int[] a = e.getValue();
            double[] b = snr.get(ct);
            sb.append("  ").append(DevSupport.constellationName(ct)).append(": ").append(a[0]).append(" 颗（定位 ").append(a[1]).append("）");
            if (b != null && b[2] > 0) {
                sb.append(String.format(Locale.ROOT, "，信噪比均 %.1f / 最高 %.1f dB-Hz", b[0] / b[2], b[1]));
            }
            sb.append('\n');
        }
        // 信噪比最高的 5 颗
        Arrays.sort(order, new Comparator<Integer>() {
            public int compare(Integer x, Integer y) {
                return Float.compare(s.getCn0DbHz(y), s.getCn0DbHz(x));
            }
        });
        sb.append("最强 5 颗: ");
        int shown = 0;
        for (int k = 0; k < n && shown < 5; k++) {
            int i = order[k];
            if (s.getCn0DbHz(i) <= 0) continue;
            if (shown > 0) sb.append("，");
            sb.append(DevSupport.constellationShort(s.getConstellationType(i))).append(s.getSvid(i))
              .append(String.format(Locale.ROOT, " %.0fdB", s.getCn0DbHz(i)))
              .append(s.usedInFix(i) ? "✓" : "");
            shown++;
        }
        if (shown == 0) sb.append("无有效信号");
        return sb.toString();
    }

    static boolean hasFix(GnssStatus s) {
        int n = s.getSatelliteCount();
        for (int i = 0; i < n; i++) if (s.usedInFix(i)) return true;
        return false;
    }
}
