package com.termux.app.mcp.tools.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.os.Build;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** BLE 主连接生命周期：连接/重试/断开与服务列表展示。 */
final class BleConnection {
    private final BleManager m;
    BleConnection(BleManager m) { this.m = m; }

    @SuppressLint("MissingPermission")
    String connect(String addr) {
        m.ensure(null);
        if (m.adapter == null) return "没有 BLE 适配器";
        if (!m.hasPerms()) return "缺权限：" + m.grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        if (!BleUtil.validMac(addr)) return "设备地址无效（需要 xx:xx:xx:xx:xx:xx 且不是全 0/全 F）: " + addr;
        m.disconnect();
        // 边扫边连在多数手机上直接 status=62，先把扫描停掉再连
        if (m.scanning) {
            m.scanStop();
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            BluetoothDevice d = m.adapter.getRemoteDevice(addr.trim());
            m.device = d;
            m.connLatch = new CountDownLatch(1);
            m.phase = "connecting";
            m.lastError = "";
            m.log("连接 " + addr);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                m.gatt = d.connectGatt(m.app, false, m.GATT_CB, BluetoothDevice.TRANSPORT_LE);
            } else {
                m.gatt = d.connectGatt(m.app, false, m.GATT_CB);
            }
            if (m.gatt == null) {
                m.phase = "error";
                return "connectGatt 返回 null";
            }
            boolean ok = m.connLatch.await(12, TimeUnit.SECONDS);
            // status 62/133 这类瞬断（上一轮 GATT 没释放干净、射频刚切过来）重试一次通常就通
            for (int retry = 0; (!ok || !"connected".equals(m.phase)) && retry < 2; retry++) {
                String why = m.lastError;
                if (!(why.contains("62") || why.contains("133") || why.contains("超时"))) break;
                m.log("重连第 " + (retry + 1) + " 次（上次 " + why + "）");
                try {
                    if (m.gatt != null) m.gatt.close();
                } catch (Throwable ignored) {
                }
                m.gatt = null;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    m.gatt = d.connectGatt(m.app, false, m.GATT_CB, BluetoothDevice.TRANSPORT_LE);
                } else {
                    m.gatt = d.connectGatt(m.app, false, m.GATT_CB);
                }
                if (m.gatt == null) break;
                m.connLatch = new CountDownLatch(1);
                ok = m.connLatch.await(12, TimeUnit.SECONDS);
            }
            if (!ok || !"connected".equals(m.phase)) {
                m.phase = "error";
                m.lastError = m.lastError.isEmpty() ? "连接超时" : m.lastError;
                String msg = "连接失败: " + m.lastError;
                // 连接失败必须把 m.gatt 彻底关掉并置空，否则后续 read/rssi/mtu 会拿到
                // 一个"存在但没连上"的僵尸 m.gatt，卡到超时还读上次的残留值
                try {
                    if (m.gatt != null) {
                        m.gatt.disconnect();
                        m.gatt.close();
                    }
                } catch (Throwable ignored) {
                }
                m.gatt = null;
                m.device = null;
                synchronized (m.LOCK) {
                    m.CHARS.clear();
                }
                return msg;
            }
            m.svcLatch = new CountDownLatch(1);
            boolean sv = m.svcLatch.await(8, TimeUnit.SECONDS);
            if (!sv) return "已连接，但服务发现超时";
            return "已连接 " + addr + "，服务 " + m.serviceCount() + " 个\n" + m.servicesText();
        } catch (Throwable e) {
            m.phase = "error";
            m.lastError = "连接异常: " + e;
            return m.lastError;
        }
    }

    @SuppressLint("MissingPermission")
    String disconnect() {
        m.ensure(null);
        try {
            if (m.gatt != null) {
                m.gatt.disconnect();
                m.gatt.close();
            }
        } catch (Throwable ignored) {
        }
        m.gatt = null;
        m.device = null;
        synchronized (m.LOCK) {
            m.CHARS.clear();
        }
        if (!"m.scanning".equals(m.phase)) m.phase = "idle";
        return "已断开";
    }

String servicesText() {
        return m.servicesAt("");
    }

String servicesAt(String addr) {
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备";
        StringBuilder sb = new StringBuilder();
        try {
            List<BluetoothGattService> ss = g.getServices();
            if (ss == null || ss.isEmpty()) return "没有服务（可能还没发现完）";
            for (BluetoothGattService s : ss) {
                sb.append(m.shortUuid(s.getUuid())).append("  [").append(m.uuidFull(s.getUuid())).append("]\n");
                for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                    sb.append("   └ ").append(m.shortUuid(c.getUuid()))
                        .append("  props=").append(m.props(c.getProperties()))
                        .append("  [").append(m.uuidFull(c.getUuid())).append("]\n");
                    try {
                        List<BluetoothGattDescriptor> ds = c.getDescriptors();
                        if (ds != null) {
                            for (BluetoothGattDescriptor d : ds) {
                                sb.append("      ↳ desc ").append(m.shortUuid(d.getUuid()))
                                    .append("  perm=").append(m.descPerm(d.getPermissions())).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable e) {
            return "读服务失败: " + e;
        }
        return sb.toString().trim();
    }
}
