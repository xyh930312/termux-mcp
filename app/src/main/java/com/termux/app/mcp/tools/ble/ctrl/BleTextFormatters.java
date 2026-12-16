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

final class BleTextFormatters {
    private final BleManager mgr;
    BleTextFormatters(BleManager mgr) { this.mgr = mgr; }
    String bondName(int s) {
        if (s == BluetoothDevice.BOND_BONDED) return "已配对";
        if (s == BluetoothDevice.BOND_BONDING) return "配对中";
        return "未配对";
    }

    String typeName(int t) {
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
