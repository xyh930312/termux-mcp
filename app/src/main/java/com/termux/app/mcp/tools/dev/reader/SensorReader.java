package com.termux.app.mcp.tools.dev.reader;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;

import com.termux.shared.mcp.McpToolSpec;

import java.util.ArrayList;
import java.util.List;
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
/** 传感器枚举与读取（由 DeviceState 拆分，行为等价）。 */
public final class SensorReader {

    /** 中文/常用词 → 传感器英文名片段。设备厂商上报的名字基本都是英文。 */
    static final String[][] SENSOR_ALIAS = {
        {"加速度", "accel"},
        {"重力", "gravity"},
        {"陀螺", "gyro"},
        {"磁力", "magnetic"}, {"磁场", "magnetic"}, {"磁", "mag"},
        {"气压", "pressure"},
        {"光感", "light"}, {"光线", "light"}, {"光", "light"},
        {"距离", "proximity"}, {"接近", "proximity"},
        {"湿度", "humid"},
        {"温度", "temperature"},
        {"步", "step"},
        {"旋转", "rotation"},
        {"方向", "orientation"},
        {"线性", "linear"},
        {"心率", "heart"},
    };

    public static String sensorList(Context c) throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) throw new McpToolSpec.McpError(-32001, "拿不到 SensorManager", "unsupported");
        List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
        if (all == null || all.isEmpty()) return "没有传感器";
        StringBuilder sb = new StringBuilder("共 " + all.size() + " 个传感器：\n");
        for (Sensor s : all) {
            sb.append("- ").append(s.getName())
              .append("  type=").append(s.getType())
              .append("  vendor=").append(s.getVendor())
              .append("  range=").append(s.getMaximumRange())
              .append("  res=").append(s.getResolution())
              .append("  power=").append(s.getPower()).append("mA");
            if (Build.VERSION.SDK_INT >= 21) {
                sb.append(s.isWakeUpSensor() ? "  wakeup" : "");
                sb.append("  minDelay=").append(s.getMinDelay()).append("us");
            }
            sb.append('\n');
        }
        sb.append("读值用 sensor action=read name=加速度");
        return sb.toString().trim();
    }

    public static String sensorRead(Context c, String name, int type, int ms)
            throws McpToolSpec.McpError {
        if (c == null) throw new McpToolSpec.McpError(-32001, "没有 Context");
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) throw new McpToolSpec.McpError(-32001, "拿不到 SensorManager", "unsupported");
        List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
        if (all == null || all.isEmpty()) return "没有传感器";
        Sensor target = null;
        if (type > 0) {
            target = sm.getDefaultSensor(type);
        }
        if (target == null && name != null && !name.trim().isEmpty()) {
            List<String> keys = new ArrayList<>();
            keys.add(name.trim().toLowerCase(Locale.ROOT));
            // 设备上报的多是英文名（lsm6dsox Accelerometer…），中文关键词先翻成英文片段
            for (String[] kv : SENSOR_ALIAS) {
                for (String cn : kv[0].split("\\|")) {
                    if (!cn.isEmpty() && name.contains(cn)) keys.add(kv[1]);
                }
            }
            for (Sensor s : all) {
                String sn = s.getName() == null ? "" : s.getName().toLowerCase(Locale.ROOT);
                for (String k : keys) {
                    if (sn.contains(k)) { target = s; break; }
                }
                if (target != null) break;
            }
        }
        if (target == null) {
            throw new McpToolSpec.McpError(-32001,
                "找不到传感器「" + (name == null ? "" : name) + "」，先用 sensor action=list 看名字",
                "not_found");
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<float[]> got = new AtomicReference<>();
        final long[] at = new long[]{0};
        final Sensor s0 = target;
        SensorEventListener l = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                got.compareAndSet(null, e.values.clone());
                at[0] = System.currentTimeMillis();
                latch.countDown();
            }
            public void onAccuracyChanged(Sensor s, int accuracy) {}
        };
        int wait = ms > 0 ? Math.min(ms, 5000) : 1000;
        try {
            sm.registerListener(l, s0, SensorManager.SENSOR_DELAY_NORMAL);
            latch.await(wait, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            throw new McpToolSpec.McpError(-32001, "读传感器失败: " + t, "failed");
        } finally {
            try { sm.unregisterListener(l); } catch (Throwable ignored) {}
        }
        float[] v = got.get();
        if (v == null) {
            return "等 " + wait + "ms 没收到「" + s0.getName() + "」的数据（可能被系统限流或不支持）";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(s0.getName()).append("  type=").append(s0.getType()).append('\n');
        sb.append("values: ");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format(Locale.ROOT, "%.4f", v[i]));
        }
        sb.append('\n');
        String unit = null;
        switch (s0.getType()) {
            case Sensor.TYPE_ACCELEROMETER:
            case Sensor.TYPE_LINEAR_ACCELERATION:
                unit = "m/s²"; break;
            case Sensor.TYPE_GYROSCOPE:
                unit = "rad/s"; break;
            case Sensor.TYPE_MAGNETIC_FIELD:
                unit = "μT"; break;
            case Sensor.TYPE_PRESSURE:
                unit = "hPa"; break;
            case Sensor.TYPE_LIGHT:
                unit = "lx"; break;
            case Sensor.TYPE_PROXIMITY:
                unit = "cm"; break;
            case Sensor.TYPE_RELATIVE_HUMIDITY:
                unit = "%"; break;
            case Sensor.TYPE_AMBIENT_TEMPERATURE:
                unit = "℃"; break;
            case Sensor.TYPE_STEP_COUNTER:
                unit = "步"; break;
            default:
                break;
        }
        if (unit != null) sb.append("单位: ").append(unit).append('\n');
        sb.append("精度: ").append(s0.getResolution());
        return sb.toString().trim();
    }
}
