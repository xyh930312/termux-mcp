package com.termux.app.mcp.tools.ble;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothProfile;
import com.termux.app.mcp.infra.log.BridgeLog;

/** GATT 回调：连接状态、服务发现、读写/描述符/RSSI/MTU 结果回填。 */
final class BleGattCallback extends BluetoothGattCallback {
    private final BleManager m;
    BleGattCallback(BleManager m) { this.m = m; }

    @Override
    public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
        m.log("conn state=" + newState + " status=" + status);
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            m.phase = "connected";
            m.lastError = "";
            if (m.connLatch != null) m.connLatch.countDown();
            try {
                g.discoverServices();
            } catch (Throwable e) {
                m.lastError = "发现服务失败: " + e;
                BridgeLog.w(BridgeLog.BLE, m.lastError, e);
            }
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            m.phase = "idle";
            if (status != 0) m.lastError = "连接断开 status=" + status;
            if (m.connLatch != null) m.connLatch.countDown();
            if (m.svcLatch != null) m.svcLatch.countDown();
        }
    }

    @Override
    public void onServicesDiscovered(BluetoothGatt g, int status) {
        m.lastStatus = status;
        m.indexChars(g);
        m.log("服务发现 status=" + status + " services=" + m.serviceCount());
        if (m.svcLatch != null) m.svcLatch.countDown();
    }

    @Override
    public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value, int status) {
        m.finishOp(status, value, "read " + m.shortUuid(ch.getUuid()), "read");
    }

    @Override
    public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
        m.finishOp(status, null, "write " + m.shortUuid(ch.getUuid()), "write");
    }

    @Override
    public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value) {
        if (value == null) return;
        m.lastValueKey = m.shortUuid(ch.getUuid());
        m.lastValue = m.hex(value);
        m.noteNotify(g, ch);
        m.log("notify " + m.lastValueKey + " = " + m.lastValue);
    }

    @Override
    public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
        m.finishOp(status, null, "descriptor " + m.shortUuid(d.getUuid()), "descriptor");
    }

    @Override
    public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int status, byte[] value) {
        m.finishOp(status, value, "descRead " + m.shortUuid(d.getUuid()), "descRead");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
        byte[] v = null;
        try { v = d.getValue(); } catch (Throwable ignored) {}
        m.finishOp(status, v, "descRead " + m.shortUuid(d.getUuid()), "descRead");
    }

    @Override
    public void onReadRemoteRssi(BluetoothGatt g, int rssi, int status) {
        m.lastRssi = rssi;
        m.finishOp(status, null, "rssi", "rssi");
    }

    @Override
    public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
        m.lastMtu = mtu;
        m.finishOp(status, null, "mtu", "mtu");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
        byte[] v = null;
        try { v = ch.getValue(); } catch (Throwable ignored) {}
        m.finishOp(status, v, "read " + m.shortUuid(ch.getUuid()), "read");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        byte[] v = null;
        try { v = ch.getValue(); } catch (Throwable ignored) {}
        if (v == null) return;
        m.lastValueKey = m.shortUuid(ch.getUuid());
        m.lastValue = m.hex(v);
        m.noteNotify(g, ch);
        m.log("notify " + m.lastValueKey + " = " + m.lastValue);
    }
}
