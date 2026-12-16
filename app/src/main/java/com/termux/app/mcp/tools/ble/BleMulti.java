package com.termux.app.mcp.tools.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGattService;
import android.os.Build;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** BLE 多连接管理：副连接独立回调与独立 latch，避免主/副连接互相提前放行。 */
final class BleMulti {
    private final BleManager m;
    final LinkedHashMap<String, BluetoothGatt> EXTRA = new LinkedHashMap<>();
    final LinkedHashMap<String, LinkedHashMap<String, BluetoothGattCharacteristic>> EXTRA_CHARS =
        new LinkedHashMap<>();

    BleMulti(BleManager m) { this.m = m; }

    @SuppressLint("MissingPermission")
    String multiConnect(String addr) {
        m.ensure(null);
        if (m.adapter == null) return "没有蓝牙适配器";
        if (!m.hasPerms()) return "缺权限：" + m.grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        String a = addr.trim().toUpperCase(Locale.ROOT);
        if (m.gatt != null && m.device != null && a.equals(m.device.getAddress())) return "这台已经是主连接";
        if (EXTRA.containsKey(a)) return "已经连着 " + a;
        if (m.scanning) m.scanStop();
        final CountDownLatch connLatch = new CountDownLatch(1);
        final CountDownLatch svcLatch = new CountDownLatch(1);
        final BluetoothGatt[] holder = new BluetoothGatt[1];
        try {
            BluetoothDevice d = m.adapter.getRemoteDevice(a);
            BluetoothGattCallback cb = new BluetoothGattCallback() {
                @Override
                public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
                    m.log("副连接 " + a + " state=" + newState + " status=" + status);
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        connLatch.countDown();
                        try { g.discoverServices(); } catch (Throwable e) { m.log("副连接发现服务失败: " + e); }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        if (status != 0) m.log("副连接断开 " + a + " status=" + status);
                        connLatch.countDown();
                        svcLatch.countDown();
                    }
                }
                @Override
                public void onServicesDiscovered(BluetoothGatt g, int status) {
                    synchronized (m.LOCK) {
                        LinkedHashMap<String, BluetoothGattCharacteristic> table = new LinkedHashMap<>();
                        try {
                            List<BluetoothGattService> ss = g.getServices();
                            if (ss != null) for (BluetoothGattService s : ss) {
                                if (s == null) continue;
                                for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                                    table.put(BleUtil.key(s.getUuid(), c.getUuid()), c);
                                }
                            }
                        } catch (Throwable ignored) {}
                        EXTRA_CHARS.put(a, table);
                    }
                    m.log("副连接服务发现 status=" + status + " services=" + (g.getServices() == null ? 0 : g.getServices().size()));
                    svcLatch.countDown();
                }
                @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] v, int s) { m.GATT_CB.onCharacteristicRead(g, ch, v, s); }
                @Override @SuppressWarnings("deprecation") public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, int s) { m.GATT_CB.onCharacteristicRead(g, ch, s); }
                @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int s) { m.GATT_CB.onCharacteristicWrite(g, ch, s); }
                @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] v) { m.GATT_CB.onCharacteristicChanged(g, ch, v); }
                @Override @SuppressWarnings("deprecation") public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) { m.GATT_CB.onCharacteristicChanged(g, ch); }
                @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int s) { m.GATT_CB.onDescriptorWrite(g, d, s); }
                @Override public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int s, byte[] v) { m.GATT_CB.onDescriptorRead(g, d, s, v); }
                @Override @SuppressWarnings("deprecation") public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int s) { m.GATT_CB.onDescriptorRead(g, d, s); }
                @Override public void onReadRemoteRssi(BluetoothGatt g, int rssi, int s) { m.GATT_CB.onReadRemoteRssi(g, rssi, s); }
                @Override public void onMtuChanged(BluetoothGatt g, int mtu, int s) { m.GATT_CB.onMtuChanged(g, mtu, s); }
            };
            BluetoothGatt g = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? d.connectGatt(m.app, false, cb, BluetoothDevice.TRANSPORT_LE)
                : d.connectGatt(m.app, false, cb);
            if (g == null) return "connectGatt 返回 null";
            holder[0] = g;
            EXTRA.put(a, g);
            boolean ok = connLatch.await(12, TimeUnit.SECONDS);
            if (!ok) {
                EXTRA.remove(a);
                EXTRA_CHARS.remove(a);
                try { g.close(); } catch (Throwable ignored) {}
                return "副连接超时（多数手机最多同时 3–4 条 GATT，先断开别的）";
            }
            svcLatch.await(8, TimeUnit.SECONDS);
            return "副连接成功 " + a + "，当前共 " + (EXTRA.size() + (m.gatt != null ? 1 : 0)) + " 条";
        } catch (Throwable e) {
            return "副连接失败: " + e;
        }
    }

    String multiList() {
        m.ensure(null);
        StringBuilder sb = new StringBuilder();
        sb.append("主连接: ").append(m.gatt != null && m.device != null ? m.device.getAddress() : "(无)").append('\n');
        sb.append("副连接: ").append(EXTRA.size()).append(" 条");
        for (String a : EXTRA.keySet()) sb.append("\n  ").append(a);
        return sb.toString();
    }

    @SuppressLint("MissingPermission")
    String multiDisconnect(String addr) {
        m.ensure(null);
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        String a = addr.trim().toUpperCase(Locale.ROOT);
        if (m.gatt != null && m.device != null && a.equals(m.device.getAddress())) return m.disconnect();
        BluetoothGatt g = EXTRA.remove(a);
        EXTRA_CHARS.remove(a);
        if (g == null) return "没有这条副连接: " + a;
        try { g.disconnect(); g.close(); } catch (Throwable ignored) {}
        return "已断开副连接 " + a;
    }
}
