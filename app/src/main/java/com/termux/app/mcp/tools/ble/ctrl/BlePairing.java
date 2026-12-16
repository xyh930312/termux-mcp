package com.termux.app.mcp.tools.ble.ctrl;
import com.termux.app.mcp.tools.ble.BleManager;
import android.content.Context;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.SparseArray;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.ParcelUuid;
import java.util.*;

/** BlePairing：BleManager 拆出的职责模块，持有 mgr 引用访问共享状态。 */
public final class BlePairing {
    private final BleManager mgr;
    public BlePairing(BleManager mgr) { this.mgr = mgr; }

    public String adapterInfo() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "这台设备没有蓝牙适配器";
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
                .append("  bond=").append(bondName(d.getBondState()));
            try {
                sb.append("  类型=").append(typeName(d.getType()));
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

    private String bondName(int s) {
        if (s == BluetoothDevice.BOND_BONDED) return "已配对";
        if (s == BluetoothDevice.BOND_BONDING) return "配对中";
        return "未配对";
    }

    private String typeName(int t) {
        if (t == BluetoothDevice.DEVICE_TYPE_CLASSIC) return "经典";
        if (t == BluetoothDevice.DEVICE_TYPE_LE) return "BLE";
        if (t == BluetoothDevice.DEVICE_TYPE_DUAL) return "双模";
        return "未知";
    }

    /** 设备类别 → 可读描述，耳机/音箱/键鼠这些一眼能看出来。 */
    public String classText(BluetoothDevice d) {
        try {
            BluetoothClass bc = d.getBluetoothClass();
            if (bc == null) return "";
            int dc = bc.getDeviceClass();
            int major = dc & 0x1F00;
            String kind;
            switch (major) {
                case BluetoothClass.Device.Major.AUDIO_VIDEO: kind = "音频"; break;
                case BluetoothClass.Device.Major.COMPUTER: kind = "电脑"; break;
                case BluetoothClass.Device.Major.PHONE: kind = "手机"; break;
                case BluetoothClass.Device.Major.PERIPHERAL: kind = "外设"; break;
                case BluetoothClass.Device.Major.WEARABLE: kind = "穿戴"; break;
                case BluetoothClass.Device.Major.HEALTH: kind = "健康"; break;
                case BluetoothClass.Device.Major.IMAGING: kind = "影像"; break;
                case BluetoothClass.Device.Major.NETWORKING: kind = "网络"; break;
                case BluetoothClass.Device.Major.TOY: kind = "玩具"; break;
                default: kind = "其它";
            }
            String sub;
            switch (dc) {
                case BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES: sub = "头戴耳机"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET: sub = "耳机"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER: sub = "音箱"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE: sub = "免提"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_MICROPHONE: sub = "麦克风"; break;
                case BluetoothClass.Device.PERIPHERAL_KEYBOARD: sub = "键盘"; break;
                case BluetoothClass.Device.PERIPHERAL_POINTING: sub = "鼠标"; break;
                case BluetoothClass.Device.PERIPHERAL_KEYBOARD_POINTING: sub = "键鼠"; break;
                default: sub = "";
            }
            return "class=" + kind + (sub.isEmpty() ? "" : "/" + sub) + "(0x" + Integer.toHexString(dc) + ")";
        } catch (Throwable e) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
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
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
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
    public String classicStart() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开，先打开蓝牙";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (mgr.discovering) return "已经在发现中";
        try {
            synchronized (mgr.LOCK) {
                mgr.CLASSIC.clear();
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
            if (!ok) return "startDiscovery 返回 false（可能正在发现中）";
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
            + "|" + typeName(d.getType()) + "|" + classText(d);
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

    @SuppressLint("MissingPermission")
    public String profiles() {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        StringBuilder sb = new StringBuilder();
        int[] ps = {BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.GATT,
            BluetoothProfile.GATT_SERVER, 4 /* HID_HOST，隐藏常量 */};
        String[] names = {"A2DP(音频播放)", "HFP(通话)", "GATT(BLE)", "GATT 服务端", "HID(键鼠)"};
        for (int i = 0; i < ps.length; i++) {
            try {
                int st = mgr.adapter.getProfileConnectionState(ps[i]);
                sb.append(names[i]).append(": ").append(profileState(st)).append('\n');
            } catch (Throwable e) {
                sb.append(names[i]).append(": (读不到)\n");
            }
        }
        return sb.toString().trim();
    }

    private String profileState(int s) {
        if (s == BluetoothProfile.STATE_CONNECTED) return "已连接";
        if (s == BluetoothProfile.STATE_CONNECTING) return "连接中";
        if (s == BluetoothProfile.STATE_DISCONNECTING) return "断开中";
        return "未连接";
    }

    @SuppressLint("MissingPermission")
    public String classOf(String addr) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim());
            String name;
            try {
                name = d.getName();
            } catch (Throwable e) {
                name = null;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("addr: ").append(d.getAddress()).append('\n');
            sb.append("name: ").append(name == null ? "(无名)" : name).append('\n');
            sb.append("type: ").append(typeName(d.getType())).append('\n');
            sb.append("bond: ").append(bondName(d.getBondState())).append('\n');
            String c = classText(d);
            sb.append("class: ").append(c.isEmpty() ? "(无)" : c);
            return sb.toString();
        } catch (Throwable e) {
            return "读取失败: " + e;
        }
    }

    // ------------------------------------------------------------ 扩展：广播原始数据 / 信标

    public String advText(ScanRecord rec, String indent) {
        if (rec == null) return indent + "无广播数据";
        StringBuilder sb = new StringBuilder();
        byte[] raw = rec.getBytes();
        if (raw != null) sb.append(indent).append("raw: ").append(mgr.hex(raw)).append('\n');
        SparseArray<byte[]> man = rec.getManufacturerSpecificData();
        if (man != null) {
            for (int i = 0; i < man.size(); i++) {
                int id = man.keyAt(i);
                byte[] v = man.valueAt(i);
                sb.append(indent).append("厂商 0x").append(String.format(Locale.ROOT, "%04X", id))
                    .append(": ").append(mgr.hex(v));
                if (id == 0x004C && v != null && v.length >= 23 && (v[0] & 0xFF) == 0x02 && (v[1] & 0xFF) == 0x15) {
                    sb.append("  (iBeacon)");
                }
                sb.append('\n');
            }
        }
        Map<ParcelUuid, byte[]> sd = rec.getServiceData();
        if (sd != null) {
            for (Map.Entry<ParcelUuid, byte[]> e : sd.entrySet()) {
                sb.append(indent).append("服务数据 ").append(mgr.shortUuid(e.getKey().getUuid()))
                    .append(": ").append(mgr.hex(e.getValue())).append('\n');
            }
        }
        List<ParcelUuid> uuids = rec.getServiceUuids();
        if (uuids != null && !uuids.isEmpty()) {
            sb.append(indent).append("服务 UUID: ");
            for (ParcelUuid u : uuids) sb.append(mgr.uuidFull(u.getUuid())).append(' ');
            sb.append('\n');
        }
        if (rec.getDeviceName() != null) sb.append(indent).append("广播名: ").append(rec.getDeviceName()).append('\n');
        if (rec.getTxPowerLevel() != Integer.MIN_VALUE)
            sb.append(indent).append("发射功率: ").append(rec.getTxPowerLevel()).append(" dBm\n");
        return sb.toString();
    }

}
