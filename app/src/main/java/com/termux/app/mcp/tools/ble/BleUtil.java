package com.termux.app.mcp.tools.ble;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import java.util.Locale;
import java.util.UUID;

/** BLE UUID、十六进制与属性格式化工具。 */
public final class BleUtil {
    private BleUtil() {}

    /** 蓝牙 MAC 必须是 xx:xx:xx:xx:xx:xx 且不能是全零/全 FF 占位地址。 */
    public static boolean validMac(String addr) {
        if (addr == null) return false;
        String s = addr.trim();
        if (!s.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")) return false;
        String flat = s.replace(":", "").toLowerCase(Locale.ROOT);
        return !flat.equals("000000000000") && !flat.equals("ffffffffffff");
    }

    static String props(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattCharacteristic.PROPERTY_READ) != 0) sb.append("R");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) sb.append("W");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) sb.append("w");
        if ((p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) sb.append("N");
        if ((p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) sb.append("I");
        return sb.length() == 0 ? "-" : sb.toString();
    }

    static boolean loose(UUID u, String want) {
        if (u == null || want == null) return false;
        String flat = u.toString().replace("-", "").toLowerCase(Locale.ROOT);
        String w = want.replace("-", "").toLowerCase(Locale.ROOT);
        if (w.isEmpty()) return false;
        if (flat.startsWith(w)) return true;
        if (w.length() <= 8) {
            StringBuilder z = new StringBuilder();
            for (int i = w.length(); i < 8; i++) z.append('0');
            return flat.startsWith(z + w);
        }
        return false;
    }

    static UUID uuid(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return null;
        if (t.length() == 4) t = "0000" + t + "-0000-1000-8000-00805f9b34fb";
        else if (t.length() == 8) t = t + "-0000-1000-8000-00805f9b34fb";
        try { return UUID.fromString(t); } catch (Throwable e) { return null; }
    }

    static String key(UUID s, UUID c) {
        return (s == null ? "?" : s.toString()) + "/" + (c == null ? "?" : c.toString());
    }

    static String uuidFull(UUID u) {
        return u == null ? "?" : u.toString().toLowerCase(Locale.ROOT);
    }

    static String shortUuid(UUID u) {
        if (u == null) return "?";
        String s = u.toString().toLowerCase(Locale.ROOT);
        if (s.endsWith("-0000-1000-8000-00805f9b34fb")) return s.substring(4, 8);
        return s;
    }

    static String hex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xFF));
        return sb.toString();
    }

    static byte[] unhex(String s) {
        if (s == null) return null;
        String t = s.replaceAll("[^0-9a-fA-F]", "");
        if (t.length() % 2 != 0) return null;
        byte[] out = new byte[t.length() / 2];
        for (int i = 0; i < out.length; i++) {
            try { out[i] = (byte) Integer.parseInt(t.substring(i * 2, i * 2 + 2), 16); }
            catch (Throwable e) { return null; }
        }
        return out;
    }

    static String descPerm(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattDescriptor.PERMISSION_READ) != 0) sb.append('R');
        if ((p & BluetoothGattDescriptor.PERMISSION_WRITE) != 0) sb.append('W');
        return sb.length() == 0 ? "-" : sb.toString();
    }

    static int phyOf(String s) {
        String m = s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty() || m.equals("auto") || m.equals("0")) return BluetoothDevice.PHY_LE_1M;
        if (m.equals("1m") || m.equals("1")) return BluetoothDevice.PHY_LE_1M;
        if (m.equals("2m") || m.equals("2")) return BluetoothDevice.PHY_LE_2M;
        if (m.equals("coded") || m.equals("3")) return 3;
        return -1;
    }

    static String phyName(int p) {
        if (p == BluetoothDevice.PHY_LE_1M) return "1M";
        if (p == BluetoothDevice.PHY_LE_2M) return "2M";
        if (p == 3) return "Coded";
        return "0x" + Integer.toHexString(p);
    }
}
