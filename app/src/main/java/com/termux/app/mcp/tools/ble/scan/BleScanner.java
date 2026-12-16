package com.termux.app.mcp.tools.ble.scan;
import com.termux.app.mcp.tools.ble.BleManager;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.ParcelUuid;
import java.util.*;

/** BleScanner：BleManager 拆出的职责模块，持有 mgr 引用访问共享状态。 */
public final class BleScanner {
    private final BleManager mgr;
    public BleScanner(BleManager mgr) { this.mgr = mgr; }

    public final ScanCallback SCAN_CB = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            put(r);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            if (results != null) for (ScanResult r : results) put(r);
        }

        @Override
        public void onScanFailed(int code) {
            mgr.lastError= "扫描失败 code=" + code;
            mgr.phase= "error";
            mgr.log("scanFailed " + code);
        }
    };

    public void put(ScanResult r) {
        if (r == null || r.getDevice() == null) return;
        synchronized (mgr.LOCK) {
            mgr.DEVICES.put(r.getDevice().getAddress(), r);
        }
    }

    @SuppressLint("MissingPermission")
    public String scanStart() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "这台设备没有 BLE 适配器";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开，先打开蓝牙";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (mgr.scanner== null) return "拿不到 BLE 扫描器";
        if (mgr.scanning) return "已经在扫描";
        synchronized (mgr.LOCK) {
            mgr.DEVICES.clear();
        }
        try {
            ScanSettings st = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setReportDelay(0)
                .build();
            mgr.scanner.startScan(new ArrayList<ScanFilter>(), st, SCAN_CB);
            mgr.scanning= true;
            mgr.phase= "scanning";
            mgr.lastError= "";
            mgr.log("开始扫描");
            return "开始扫描";
        } catch (Throwable e) {
            mgr.lastError= "扫描起不来: " + e;
            mgr.phase= "error";
            return mgr.lastError;
        }
    }

    @SuppressLint("MissingPermission")
    public String scanStop() {
        mgr.ensure(null);
        if (!mgr.scanning) return "没有在扫描";
        try {
            if (mgr.scanner != null) mgr.scanner.stopScan(SCAN_CB);
        } catch (Throwable ignored) {
        }
        mgr.scanning= false;
        if (mgr.phase.equals("scanning")) mgr.phase= "idle";
        mgr.log("停止扫描");
        return "停止扫描，共发现 " + mgr.DEVICES.size() + " 个设备";
    }

    /** 扫描 ms 毫秒后停，返回结果；给 MCP 工具用（阻塞）。 */
    public String scanBlocking(int ms) {
        String r = scanStart();
        if (!r.startsWith("开始扫描")) return r;
        try {
            Thread.sleep(Math.max(300, Math.min(30000, ms)));
        } catch (InterruptedException ignored) {
        }
        scanStop();
        return devicesText();
    }

    public String devicesText() {
        mgr.ensure(null);
        List<String> lines = new ArrayList<>();
        synchronized (mgr.LOCK) {
            for (ScanResult r : mgr.DEVICES.values()) {
                BluetoothDevice d = r.getDevice();
                String name = null;
                try {
                    name = d.getName();
                } catch (Throwable ignored) {
                }
                ScanRecord rec = r.getScanRecord();
                String adv = "";
                if (rec != null) {
                    List<ParcelUuid> uuids = rec.getServiceUuids();
                    if (uuids != null && !uuids.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (ParcelUuid u : uuids) sb.append(mgr.shortUuid(u.getUuid())).append(' ');
                        adv = sb.toString().trim();
                    }
                }
                lines.add(String.format(Locale.ROOT, "%s  rssi=%d  %s%s",
                    d.getAddress(), r.getRssi(),
                    name == null || name.isEmpty() ? "(无名)" : name,
                    adv.isEmpty() ? "" : "  [" + adv + "]"));
            }
            if (mgr.DEVICES.isEmpty()) return "没扫到设备（确认蓝牙已开、附近有 BLE 设备、定位服务已打开）";
        }
        StringBuilder sb = new StringBuilder("共 ").append(lines.size()).append(" 个：\n");
        for (String s : lines) sb.append(s).append('\n');
        return sb.toString().trim();
    }

}
