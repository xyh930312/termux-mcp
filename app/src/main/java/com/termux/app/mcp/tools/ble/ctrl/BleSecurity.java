package com.termux.app.mcp.tools.ble.ctrl;
import java.nio.charset.StandardCharsets;
import com.termux.app.mcp.tools.ble.BleManager;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.ParcelUuid;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import android.os.Build;
import android.content.Intent;
import android.content.IntentFilter;

/**
 * BleSecurity：SDP 服务发现、配对确认与扫描扩展。
 * 从 BleManager 按职责拆出，持有 mgr 引用访问共享状态。
 */
public final class BleSecurity {
    private final BleManager mgr;
    public BleSecurity(BleManager mgr) { this.mgr = mgr; }

    public String scanEx(String mode, int ms, String onlyAddr) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (mgr.scanner== null) return "拿不到 BLE 扫描器";
        if (mgr.scanning) mgr.scanStop();
        if (mgr.watching) mgr.watch(false);
        int m;
        String mm = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (mm.equals("balanced") || mm.equals("1")) m = ScanSettings.SCAN_MODE_BALANCED;
        else if (mm.equals("low_power") || mm.equals("low") || mm.equals("2")) m = ScanSettings.SCAN_MODE_LOW_POWER;
        else m = ScanSettings.SCAN_MODE_LOW_LATENCY;
        synchronized (mgr.LOCK) {
            mgr.DEVICES.clear();
        }
        try {
            ScanSettings st = new ScanSettings.Builder().setScanMode(m).setReportDelay(0).build();
            mgr.scanner.startScan(new ArrayList<ScanFilter>(), st, mgr.bleScanner.SCAN_CB);
            mgr.scanning= true;
            Thread.sleep(Math.max(500, Math.min(60000, ms)));
        } catch (Throwable e) {
            mgr.lastError= "扫描失败: " + e;
        } finally {
            try {
                if (mgr.scanner != null) mgr.scanner.stopScan(mgr.bleScanner.SCAN_CB);
            } catch (Throwable ignored) {
            }
            mgr.scanning= false;
        }
        String want = onlyAddr == null ? "" : onlyAddr.trim().toUpperCase(Locale.ROOT);
        if (!want.isEmpty()) {
            synchronized (mgr.LOCK) {
                ScanResult r = mgr.DEVICES.get(want);
                if (r == null) return "这次扫描没看到 " + want + "（共 " + mgr.DEVICES.size() + " 个）";
                return r.getDevice().getAddress() + "  rssi=" + r.getRssi() + "\n" + mgr.advText(r.getScanRecord(), "");
            }
        }
        return mgr.devicesText();
    }

    // ------------------------------------------------ 经典蓝牙：SDP


    /** 走 SDP 拿经典服务 UUID（不只是缓存里的）。 */
    @SuppressLint("MissingPermission")
    public String sdp(String addr) {
        mgr.ensure(null);
        if (mgr.adapter == null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        final String want = addr.trim().toUpperCase(Locale.ROOT);
        BluetoothDevice d;
        try {
            d = mgr.adapter.getRemoteDevice(want);
        } catch (Throwable e) {
            return "地址不对: " + e;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final List<ParcelUuid>[] holder = new List[1];
        final BroadcastReceiver rx = new BroadcastReceiver() {
            @Override
            @SuppressWarnings("unchecked")
            public void onReceive(Context c, Intent i) {
                try {
                    BluetoothDevice dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (dev != null && dev.getAddress() != null
                        && !want.equals(dev.getAddress().toUpperCase(Locale.ROOT))) return;
                    ParcelUuid[] us = (ParcelUuid[]) i.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID);
                    if (us != null) {
                        List<ParcelUuid> list = new ArrayList<>();
                        for (ParcelUuid p : us) if (p != null) list.add(p);
                        holder[0] = list;
                    }
                } catch (Throwable ignored) {
                }
                latch.countDown();
            }
        };
        try {
            IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_UUID);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mgr.app.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
            } else {
                mgr.app.registerReceiver(rx, f);
            }
        } catch (Throwable e) {
            return "注册 SDP 接收器失败: " + e;
        }
        try {
            boolean started = d.fetchUuidsWithSdp();
            if (!started) {
                ParcelUuid[] cached = d.getUuids();
                if (cached == null || cached.length == 0) return "fetchUuidsWithSdp 未能启动，且没有缓存 UUID";
                StringBuilder sb = new StringBuilder("SDP 未启动，返回缓存 ").append(cached.length).append(" 个：");
                for (ParcelUuid p : cached) sb.append("\n  ").append(sdpName(p.getUuid()));
                return sb.toString();
            }
            try {
                if (!latch.await(8, TimeUnit.SECONDS)) return "SDP 超时（8s 没回）";
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return "SDP 等待被中断";
            }
            List<ParcelUuid> us = holder[0];
            if (us == null || us.isEmpty()) return "SDP 回来了，但这台设备没有暴露服务（或已配对缓存为空）";
            StringBuilder sb = new StringBuilder("SDP 共 ").append(us.size()).append(" 个服务：");
            for (ParcelUuid p : us) sb.append("\n  ").append(sdpName(p.getUuid()));
            return sb.toString();
        } finally {
            try { mgr.app.unregisterReceiver(rx); } catch (Throwable ignored) {}
        }
    }

    private String sdpName(UUID u) {
        String s = mgr.uuidFull(u);
        String known = sppKnown(u);
        return known == null ? s : s + "  (" + known + ")";
    }

    /** 常见经典 UUID 的中文备注。 */
    private String sppKnown(UUID u) {
        String s = u.toString().toUpperCase(Locale.ROOT);
        if (s.startsWith("00001101")) return "SPP 串口";
        if (s.startsWith("0000110B")) return "A2DP 音频接收";
        if (s.startsWith("0000110A")) return "A2DP 音频源";
        if (s.startsWith("0000111E")) return "HFP 免提";
        if (s.startsWith("00001108")) return "耳机";
        if (s.startsWith("00001124") || s.startsWith("0000112F")) return "HID";
        if (s.startsWith("00001105")) return "对象推送 OPP";
        if (s.startsWith("00001106")) return "文件传输 FTP";
        if (s.startsWith("0000112D")) return "SIM 访问";
        if (s.startsWith("00001801")) return "GATT 服务变更";
        return null;
    }

    // ------------------------------------------------ 经典蓝牙：SPP 串口

    // ------------------------------------------------ 配对码 / 取消配对

    @SuppressLint("MissingPermission")
    public String pinSet(String addr, String pin) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (pin == null || pin.trim().isEmpty()) return "pin 不能为空";
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            boolean ok = d.setPin(pin.trim().getBytes(StandardCharsets.UTF_8));
            String warn = Build.VERSION.SDK_INT >= 33 ? "\n注意：setPin 在 API 33 起被标记废弃，多数新系统已忽略，改用 bt_bond 走系统弹窗更稳" : "";
            return (ok ? "已提交配对码 " + pin : "setPin 返回 false") + warn;
        } catch (Throwable e) {
            return "设置配对码失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public String pairConfirm(String addr) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            boolean ok = d.setPairingConfirmation(true);
            return ok ? "已自动确认配对（SSP）" : "setPairingConfirmation 返回 false";
        } catch (Throwable e) {
            String m = String.valueOf(e);
            if (m.contains("SecurityException") || m.contains("BLUETOOTH_CONNECT")) {
                return "自动确认失败：缺 BLUETOOTH_CONNECT 运行时权限，先 ble_grant 并在手机弹窗点允许";
            }
            return "自动确认失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public String cancelBond(String addr) {
        mgr.ensure(null);
        if (mgr.adapter == null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        if (!com.termux.app.mcp.tools.ble.BleUtil.validMac(addr)) return "设备地址无效: " + addr;
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            Object r = d.getClass().getMethod("cancelBondProcess").invoke(d);
            return Boolean.TRUE.equals(r) ? "已取消配对流程" : "取消配对流程未执行（可能当前没有进行中的配对）";
        } catch (NoSuchMethodException e) {
            return "当前系统不支持取消配对流程（隐藏 API 不可用）";
        } catch (IllegalArgumentException e) {
            return "设备地址无效: " + addr;
        } catch (Throwable e) {
            return "取消配对失败: " + e.getClass().getSimpleName();
        }
    }

    // ------------------------------------------------ 外设：广播

    // ------------------------------------------------------------ 页面桥

    /** 暴露给 WebView 的 window.ble.*，全部异步丢 mgr.WORKER，页面轮询 state() 拿结果。 */

    String lastCmd = "";

}
