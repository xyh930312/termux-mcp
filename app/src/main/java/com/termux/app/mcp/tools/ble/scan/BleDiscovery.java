package com.termux.app.mcp.tools.ble.scan;
import com.termux.app.mcp.tools.ble.BleManager;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.ParcelUuid;
import java.util.*;
import android.util.SparseArray;

/** BleDiscovery：BleManager 拆出的职责模块，持有 mgr 引用访问共享状态。 */
public final class BleDiscovery {
    private final BleManager mgr;
    public BleDiscovery(BleManager mgr) { this.mgr = mgr; }

    private final ScanCallback WATCH_CB = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            mgr.put(r);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            if (results != null) for (ScanResult r : results) mgr.put(r);
        }
    };

    @SuppressLint("MissingPermission")
    public String watch(boolean on) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开";
        if (mgr.scanner== null) return "拿不到 BLE 扫描器";
        if (on) {
            if (mgr.watching) return "已经在收集广播";
            try {
                ScanSettings st = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0)
                    .build();
                mgr.scanner.startScan(new ArrayList<ScanFilter>(), st, WATCH_CB);
                mgr.watching= true;
                mgr.log("开始收集广播");
                return "开始持续收集广播，用 ble_adv_stop 停并取结果";
            } catch (Throwable e) {
                return "启动失败: " + e;
            }
        }
        try {
            if (mgr.scanner != null) mgr.scanner.stopScan(WATCH_CB);
        } catch (Throwable ignored) {
        }
        mgr.watching= false;
        return "已停止收集，缓存 " + mgr.DEVICES.size() + " 个";
    }

    /** 解析缓存里的 iBeacon / Eddystone。 */
    public String beacons() {
        mgr.ensure(null);
        List<String> out = new ArrayList<>();
        synchronized (mgr.LOCK) {
            for (ScanResult r : mgr.DEVICES.values()) {
                ScanRecord rec = r.getScanRecord();
                if (rec == null) continue;
                String addr = r.getDevice().getAddress();
                SparseArray<byte[]> man = rec.getManufacturerSpecificData();
                if (man != null && man.size() > 0) {
                    for (int i = 0; i < man.size(); i++) {
                        int id = man.keyAt(i);
                        byte[] v = man.valueAt(i);
                        if (id != 0x004C || v == null || v.length < 23) continue;
                        if ((v[0] & 0xFF) != 0x02 || (v[1] & 0xFF) != 0x15) continue;
                        StringBuilder u = new StringBuilder();
                        for (int k = 2; k < 18; k++) {
                            u.append(String.format(Locale.ROOT, "%02x", v[k] & 0xFF));
                            if (k == 5 || k == 7 || k == 9) u.append('-');
                        }
                        int major = ((v[18] & 0xFF) << 8) | (v[19] & 0xFF);
                        int minor = ((v[20] & 0xFF) << 8) | (v[21] & 0xFF);
                        int tx = v[22];
                        out.add(String.format(Locale.ROOT, "iBeacon %s  UUID=%s major=%d minor=%d tx=%ddBm rssi=%d",
                            addr, u, major, minor, tx, r.getRssi()));
                    }
                }
                Map<ParcelUuid, byte[]> sd = rec.getServiceData();
                if (sd != null) {
                    byte[] v = sd.get(ParcelUuid.fromString("0000feaa-0000-1000-8000-00805f9b34fb"));
                    if (v != null && v.length > 2) {
                        int t = v[0] & 0xFF;
                        if (t == 0x10 && v.length >= 18) {
                            StringBuilder ns = new StringBuilder();
                            for (int k = 2; k < 12; k++) ns.append(String.format(Locale.ROOT, "%02x", v[k] & 0xFF));
                            StringBuilder ins = new StringBuilder();
                            for (int k = 12; k < 18; k++) ins.append(String.format(Locale.ROOT, "%02x", v[k] & 0xFF));
                            out.add(String.format(Locale.ROOT, "Eddystone-UID %s  ns=%s inst=%s rssi=%d",
                                addr, ns, ins, r.getRssi()));
                        } else if (t == 0x20) {
                            out.add(String.format(Locale.ROOT, "Eddystone-URL %s  data=%s rssi=%d",
                                addr, mgr.hex(v), r.getRssi()));
                        } else if (t == 0x30) {
                            out.add(String.format(Locale.ROOT, "Eddystone-TLM %s  data=%s rssi=%d",
                                addr, mgr.hex(v), r.getRssi()));
                        }
                    }
                }
            }
        }
        if (out.isEmpty()) return "缓存里没有 iBeacon / Eddystone（先 ble_scan 或 ble_adv_watch）";
        StringBuilder sb = new StringBuilder("共 ").append(out.size()).append(" 个信标：\n");
        for (String s : out) sb.append(s).append('\n');
        return sb.toString().trim();
    }

    /** 带过滤的扫描：按服务 UUID / 名字 / RSSI 下限。 */
    @SuppressLint("MissingPermission")
    public String scanFiltered(int ms, String serviceUuid, String name, int minRssi) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (mgr.scanner== null) return "拿不到 BLE 扫描器";
        if (mgr.scanning) mgr.scanStop();
        List<ScanFilter> filters = new ArrayList<>();
        ScanFilter.Builder fb = new ScanFilter.Builder();
        boolean any = false;
        if (serviceUuid != null && !serviceUuid.trim().isEmpty()) {
            UUID u = mgr.uuid(serviceUuid);
            if (u != null) {
                fb.setServiceUuid(new ParcelUuid(u));
                any = true;
            }
        }
        if (name != null && !name.trim().isEmpty()) {
            fb.setDeviceName(name.trim());
            any = true;
        }
        if (any) filters.add(fb.build());
        synchronized (mgr.LOCK) {
            mgr.DEVICES.clear();
        }
        try {
            ScanSettings st = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
            mgr.scanner.startScan(filters, st, mgr.bleScanner.SCAN_CB);
            mgr.scanning= true;
            Thread.sleep(Math.max(500, Math.min(30000, ms)));
        } catch (Throwable e) {
            mgr.lastError= "过滤扫描失败: " + e;
        } finally {
            try {
                if (mgr.scanner != null) mgr.scanner.stopScan(mgr.bleScanner.SCAN_CB);
            } catch (Throwable ignored) {
            }
            mgr.scanning= false;
        }
        if (minRssi > -900) {
            synchronized (mgr.LOCK) {
                Iterator<Map.Entry<String, ScanResult>> it = mgr.DEVICES.entrySet().iterator();
                while (it.hasNext()) {
                    if (it.next().getValue().getRssi() < minRssi) it.remove();
                }
            }
        }
        return mgr.devicesText();
    }

}
