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

/** 蓝牙适配器/配对门面：文本格式化与经典发现分别委托给子模块。 */
public final class BlePairing {
    private final BleManager mgr;
    private final BleTextFormatters texts;
    private final BleClassicDiscovery classic;
    public BlePairing(BleManager mgr) {
        this.mgr = mgr;
        this.texts = new BleTextFormatters(mgr);
        this.classic = new BleClassicDiscovery(mgr, texts);
    }

    public String adapterInfo() {
        mgr.ensure(null);
        if (mgr.adapter == null) return "这台设备没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("name: ").append(mgr.adapter.getName()).append('\n');
            sb.append("address: ").append(localAddressText()).append('\n');
            sb.append("enabled: ").append(mgr.adapter.isEnabled()).append('\n');
            int mode = mgr.adapter.getScanMode();
            String m = mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE ? "可被发现"
                : mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE ? "可被连接" : "不可见";
            sb.append("scanMode: ").append(m).append(" (").append(mode).append(")\n");
            sb.append("state: ").append(mgr.adapter.getState()).append('\n');
            java.util.Set<BluetoothDevice> b = mgr.adapter.getBondedDevices();
            sb.append("bonded: ").append(b == null ? 0 : b.size()).append('\n');
            sb.append("discovering: ").append(mgr.adapter.isDiscovering()).append('\n');
            boolean le = mgr.app != null && mgr.app.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
            sb.append("ble: ").append(le).append('\n');
            sb.append("permissions: ").append(mgr.grantedState());
        } catch (Throwable e) {
            return "读适配器失败: " + e;
        }
        return sb.toString().trim();
    }

    @SuppressLint("MissingPermission")
    public String paired() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        java.util.Set<BluetoothDevice> set;
        try {
            set = mgr.adapter.getBondedDevices();
        } catch (Throwable e) {
            return "读已配对失败: " + e;
        }
        if (set == null || set.isEmpty()) return "没有已配对设备";
        StringBuilder sb = new StringBuilder("已配对 ").append(set.size()).append(" 个：\n");
        for (BluetoothDevice d : set) {
            String name;
            try {
                name = d.getName();
            } catch (Throwable e) {
                name = null;
            }
            sb.append(d.getAddress()).append("  ")
                .append(name == null || name.isEmpty() ? "(无名)" : name)
                .append("  bond=").append(texts.bondName(d.getBondState()));
            try {
                sb.append("  类型=").append(texts.typeName(d.getType()));
            } catch (Throwable ignored) {
            }
            String c = classText(d);
            if (!c.isEmpty()) sb.append("  ").append(c);
            try {
                if (d.getType() == BluetoothDevice.DEVICE_TYPE_DUAL) {
                    sb.append("  （双模：BLE 连接要用扫描到的 BLE 地址，经典/SPP 才用上面的配对地址）");
                }
            } catch (Throwable ignored) {
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    /** Android 12+ 普通应用拿不到本机蓝牙 MAC（恒返回 02:00:00:00:00:00），先试反射，再如实说明。 */
    private String localAddressText() {
        try {
            String a = mgr.adapter.getAddress();
            if (a != null && !a.startsWith("02:00:00:00:00:00")) return a;
        } catch (Throwable ignored) {
        }
        try {
            java.lang.reflect.Field f = BluetoothAdapter.class.getDeclaredField("mService");
            f.setAccessible(true);
            Object svc = f.get(mgr.adapter);
            if (svc != null) {
                Object a = svc.getClass().getMethod("getAddress").invoke(svc);
                if (a instanceof String && !((String) a).startsWith("02:00:00:00:00:00")) return (String) a;
            }
        } catch (Throwable ignored) {
        }
        return "系统隐藏（Android 12+ 普通应用拿不到本机 MAC）";
    }


    public String bond(String addr) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim());
            boolean ok = d.createBond();
            return ok ? "已发起配对 " + d.getAddress() + "，手机上会弹确认框" : "createBond 返回 false";
        } catch (Throwable e) {
            return "配对失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public String unbond(String addr) {
        mgr.ensure(null);
        if (mgr.adapter == null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开";
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim());
            java.lang.reflect.Method m = d.getClass().getMethod("removeBond");
            Object r = m.invoke(d);
            return Boolean.TRUE.equals(r) ? "已解除配对 " + d.getAddress() : "removeBond 返回 " + r;
        } catch (Throwable e) {
            return "解除配对失败: " + e;
        }
    }

    /** 经典蓝牙发现：耳机、音箱这类只有 BR/EDR 才有名字和设备类别。 */
    @SuppressLint("MissingPermission")

    public String classText(BluetoothDevice d) { return texts.classText(d); }
    public String classicStart() { return classic.classicStart(); }
    public String classicStop() { return classic.classicStop(); }
    public String classicText() { return classic.classicText(); }
    public String profiles() { return texts.profiles(); }
    public String classOf(String addr) { return texts.classOf(addr); }
    public String advText(ScanRecord rec, String indent) { return texts.advText(rec, indent); }
}
