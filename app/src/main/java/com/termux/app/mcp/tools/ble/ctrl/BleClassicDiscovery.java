package com.termux.app.mcp.tools.ble.ctrl;
import com.termux.app.mcp.tools.ble.BleManager;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.SparseArray;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.ParcelUuid;
import java.util.*;

final class BleClassicDiscovery {
    private final BleManager mgr;
    private final BleTextFormatters texts;
    BleClassicDiscovery(BleManager mgr, BleTextFormatters texts) { this.mgr = mgr; this.texts = texts; }
    public String classicStart() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开，先打开蓝牙";
        if (mgr.discovering) return "已经在发现中";
        try {
            synchronized (mgr.LOCK) {
                mgr.CLASSIC.clear();
            }
            if (mgr.discRx != null) {
                try { mgr.app.unregisterReceiver(mgr.discRx); } catch (Throwable ignored) {}
                mgr.discRx = null;
            }
            if (mgr.discRx== null) {
                mgr.discRx= new android.content.BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        try {
                            String act = i.getAction();
                            if (BluetoothDevice.ACTION_FOUND.equals(act)) {
                                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                                short rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, (short) -999);
                                if (d != null) recordClassic(d, rssi);
                            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(act)) {
                                mgr.discovering= false;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                };
            }
            android.content.IntentFilter f = new android.content.IntentFilter();
            f.addAction(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            try {
                mgr.app.registerReceiver(mgr.discRx, f);
            } catch (Throwable ignored) {
            }
            boolean ok = mgr.adapter.startDiscovery();
            if (!ok) {
                try { mgr.app.unregisterReceiver(mgr.discRx); } catch (Throwable ignored) {}
                mgr.discRx = null;
                return "startDiscovery 返回 false（可能正在发现中）";
            }
            mgr.discovering= true;
            mgr.log("开始经典蓝牙发现");
            return "开始经典蓝牙发现，约 12 秒后自动结束；action=cancel 提前停";
        } catch (Throwable e) {
            return "启动失败: " + e;
        }
    }

    private void recordClassic(BluetoothDevice d, int rssi) {
        String name;
        try {
            name = d.getName();
        } catch (Throwable e) {
            name = null;
        }
        String line = (name == null || name.isEmpty() ? "(无名)" : name) + "|rssi=" + rssi
            + "|" + texts.typeName(d.getType()) + "|" + texts.classText(d);
        synchronized (mgr.LOCK) {
            mgr.CLASSIC.put(d.getAddress(), line);
        }
    }

    @SuppressLint("MissingPermission")
    public String classicStop() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        try {
            mgr.adapter.cancelDiscovery();
        } catch (Throwable ignored) {
        }
        mgr.discovering= false;
        try {
            if (mgr.discRx != null && mgr.app != null) mgr.app.unregisterReceiver(mgr.discRx);
        } catch (Throwable ignored) {
        }
        mgr.discRx = null;
        StringBuilder sb = new StringBuilder();
        synchronized (mgr.LOCK) {
            sb.append("经典蓝牙共 ").append(mgr.CLASSIC.size()).append(" 个：\n");
            for (Map.Entry<String, String> e : mgr.CLASSIC.entrySet()) {
                sb.append(e.getKey()).append("  ").append(e.getValue()).append('\n');
            }
        }
        return sb.toString().trim();
    }

    public String classicText() {
        synchronized (mgr.LOCK) {
            if (mgr.CLASSIC.isEmpty()) return "还没有经典蓝牙结果（先 bt_discover）";
            StringBuilder sb = new StringBuilder("经典蓝牙共 ").append(mgr.CLASSIC.size()).append(" 个：\n");
            for (Map.Entry<String, String> e : mgr.CLASSIC.entrySet()) {
                sb.append(e.getKey()).append("  ").append(e.getValue()).append('\n');
            }
            return sb.toString().trim();
        }
    }

}
