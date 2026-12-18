package com.termux.app.mcp.tools.ble;

import android.content.Context;
import java.util.LinkedHashMap;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.os.Build;
import com.termux.app.mcp.infra.log.BridgeLog;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** GATT 读写、订阅、描述符、RSSI/MTU/PHY、长写与轮询操作。 */
final class BleGattOps {
    private final BleManager m;
    BleGattOps(BleManager m) { this.m = m; }

    private void ensure(Context c) { m.ensure(c); }
    private BluetoothGatt gattOf(String a) { return m.gattOf(a); }
    private LinkedHashMap<String, BluetoothGattCharacteristic> charsOf(String a) { return m.charsOf(a); }
    private BluetoothGattCharacteristic find(LinkedHashMap<String, BluetoothGattCharacteristic> t, String s, String c) { return m.find(t, s, c); }
    private void beginOp(String k) { m.beginOp(k); }
    private void endOp(String k) { m.endOp(k); }
    private void log(String s) { m.log(s); }
    private String hex(byte[] b) { return m.hex(b); }
    private byte[] unhex(String s) { return m.unhex(s); }
    private String props(int p) { return m.props(p); }
    private String shortUuid(UUID u) { return m.shortUuid(u); }
    private int phyOf(String s) { return BleUtil.phyOf(s); }
    private String phyName(int p) { return BleUtil.phyName(p); }

    private BluetoothGattDescriptor findDesc(String svc, String chr, String desc) {
        return findDesc("", svc, chr, desc);
    }

    BluetoothGattDescriptor findDesc(String addr, String svc, String chr, String desc) {
        BluetoothGattCharacteristic c = find(m.charsOf(addr), svc, chr);
        if (c == null) return null;
        try {
            List<BluetoothGattDescriptor> ds = c.getDescriptors();
            if (ds == null || ds.isEmpty()) return null;
            if (desc == null || desc.trim().isEmpty()) return ds.get(0);
            for (BluetoothGattDescriptor d : ds) {
                if (m.loose(d.getUuid(), desc.trim())) return d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    private String writeOnce(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] data, boolean noResp) {
        if (!noResp) m.beginOp("write");
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int type = noResp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                int r = g.writeCharacteristic(c, data, type);
                if (r != BluetoothGatt.GATT_SUCCESS) {
                    if (!noResp) m.endOp("write");
                    return "writeCharacteristic 返回 " + r;
                }
            } else {
                c.setWriteType(noResp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                c.setValue(data);
                if (!g.writeCharacteristic(c)) {
                    if (!noResp) m.endOp("write");
                    return "writeCharacteristic 返回 false";
                }
            }
            if (!noResp) {
                if (!m.opLatch.await(5, TimeUnit.SECONDS)) {
                    m.endOp("write");
                    return "写超时";
                }
                if (m.lastStatus != 0) {
                    m.endOp("write");
                    return "写失败 status=" + m.lastStatus;
                }
            }
        } catch (Throwable e) {
            if (!noResp) m.endOp("write");
            return "写异常: " + e;
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    public String readAt(String addr, String svc, String chr) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(m.charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr + "（用 ble_services 看可用的）";
        m.beginOp("read");
        m.opValue = null;
        try {
            boolean r = g.readCharacteristic(c);
            if (!r) return "readCharacteristic 返回 false";
            if (!m.opLatch.await(6, TimeUnit.SECONDS)) { m.endOp("read"); return "读超时"; }
        } catch (Throwable e) {
            return "读异常: " + e;
        }
        if (m.lastStatus != 0) return "读失败 status=" + m.lastStatus;
        return m.opValue == null ? "(空)" : m.hex(m.opValue);
    }

    @SuppressLint("MissingPermission")
    public String writeAt(String addr, String svc, String chr, String hexStr, boolean noResp) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(m.charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr;
        byte[] data = m.unhex(hexStr);
        if (data == null) return "hex 格式不对（示例：0102ff）";
        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
            && (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) == 0) {
            return "该特征不支持写入（props=" + m.props(c.getProperties()) + "），换一个带 W 或 w 的特征";
        }
        m.beginOp("write");
        try {
            int type = noResp
                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            boolean ok;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ok = g.writeCharacteristic(c, data, type) == BluetoothGatt.GATT_SUCCESS;
            } else {
                c.setWriteType(type);
                c.setValue(data);
                ok = g.writeCharacteristic(c);
            }
            if (!ok) return "writeCharacteristic 返回 false";
            if (noResp) return "已发送（无响应）" + m.hex(data);
            if (!m.opLatch.await(6, TimeUnit.SECONDS)) { m.endOp("write"); return "写超时"; }
        } catch (Throwable e) {
            BridgeLog.w(BridgeLog.BLE, "写特征异常 " + svc + "/" + chr, e);
            return "写异常: " + e;
        }
        return m.lastStatus == 0 ? "已写入 " + m.hex(data) : "写失败 status=" + m.lastStatus;
    }

    @SuppressLint("MissingPermission")
    public String notifyAt(String addr, String svc, String chr, boolean on) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(m.charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr;
        try {
            boolean ok = g.setCharacteristicNotification(c, on);
            if (!ok) return "setCharacteristicNotification 失败";
            BluetoothGattDescriptor d = c.getDescriptor(
                UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
            if (d != null) {
                byte[] v = on
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
                m.beginOp("descriptor");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(d, v);
                } else {
                    d.setValue(v);
                    g.writeDescriptor(d);
                }
                m.opLatch.await(5, TimeUnit.SECONDS);
                m.endOp("descriptor");
            }
            m.log((on ? "订阅 " : "取消订阅 ") + m.shortUuid(c.getUuid()));
            return on ? "已订阅 " + m.shortUuid(c.getUuid()) : "已取消订阅";
        } catch (Throwable e) {
            BridgeLog.w(BridgeLog.BLE, "订阅异常 " + svc + "/" + chr, e);
            return "订阅异常: " + e;
        }
    }

public String rssi() {
        m.ensure(null);
        if (m.gatt == null) return "没有连接设备，先 ble_connect";
        m.beginOp("rssi");
        try {
            if (!m.gatt.readRemoteRssi()) return "readRemoteRssi 返回 false";
            if (!m.opLatch.await(4, TimeUnit.SECONDS)) { m.endOp("rssi"); return "读 RSSI 超时"; }
        } catch (Throwable e) {
            return "读 RSSI 异常: " + e;
        }
        return m.lastStatus == 0 ? ("RSSI " + m.lastRssi + " dBm") : ("失败 status=" + m.lastStatus);
    }

    @SuppressLint("MissingPermission")
    public String mtu(int want) {
        m.ensure(null);
        if (m.gatt == null) return "没有连接设备，先 ble_connect";
        int mtuVal = Math.max(23, Math.min(517, want));
        m.beginOp("mtu");
        try {
            if (!m.gatt.requestMtu(mtuVal)) return "requestMtu 返回 false";
            if (!m.opLatch.await(5, TimeUnit.SECONDS)) { m.endOp("mtu"); return "MTU 协商超时"; }
        } catch (Throwable e) {
            return "MTU 异常: " + e;
        }
        return m.lastStatus == 0 ? ("MTU 已协商为 " + m.lastMtu + "（单包可写 " + (m.lastMtu - 3) + " 字节）")
            : ("失败 status=" + m.lastStatus);
    }

public String descReadAt(String addr, String svc, String chr, String desc) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattDescriptor d = findDesc(addr, svc, chr, desc);
        if (d == null) return "找不到描述符 " + desc + "（服务/特征：" + svc + "/" + chr + "）";
        m.beginOp("descRead");
        m.opValue = null;
        try {
            if (!g.readDescriptor(d)) return "readDescriptor 返回 false";
            if (!m.opLatch.await(5, TimeUnit.SECONDS)) { m.endOp("descRead"); return "读描述符超时"; }
        } catch (Throwable e) {
            return "读描述符异常: " + e;
        }
        if (m.lastStatus != 0) return "读失败 status=" + m.lastStatus;
        return m.opValue == null ? "(空)" : m.hex(m.opValue);
    }

public String descWriteAt(String addr, String svc, String chr, String desc, String hexStr) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattDescriptor d = findDesc(addr, svc, chr, desc);
        if (d == null) return "找不到描述符 " + desc;
        byte[] data = m.unhex(hexStr);
        if (data == null) return "hex 格式不对（示例：0100）";
        m.beginOp("descriptor");
        try {
            boolean ok;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ok = g.writeDescriptor(d, data) == BluetoothGatt.GATT_SUCCESS;
            } else {
                d.setValue(data);
                ok = g.writeDescriptor(d);
            }
            if (!ok) return "writeDescriptor 返回 false";
            if (!m.opLatch.await(5, TimeUnit.SECONDS)) { m.endOp("descriptor"); return "写描述符超时"; }
        } catch (Throwable e) {
            return "写描述符异常: " + e;
        }
        return m.lastStatus == 0 ? ("已写入描述符 " + m.hex(data)) : ("写失败 status=" + m.lastStatus);
    }

public String notifyLog(boolean clear) {
        synchronized (m.LOCK) {
            if (m.NOTIFY_LOG.isEmpty()) return "还没有收到通知（先 ble_notify 订阅）";
            StringBuilder sb = new StringBuilder();
            for (String s : m.NOTIFY_LOG) sb.append(s).append('\n');
            if (clear) m.NOTIFY_LOG.clear();
            return sb.toString().trim();
        }
    }

    @SuppressLint("MissingPermission")
    public String refresh() {
        m.ensure(null);
        if (m.gatt == null) return "没有连接设备，先 ble_connect";
        try {
            java.lang.reflect.Method meth = m.gatt.getClass().getMethod("refresh");
            meth.setAccessible(true);
            Object r = meth.invoke(m.gatt);
            return "已请求刷新 GATT 缓存（" + r + "），建议断开重连后再读服务";
        } catch (Throwable e) {
            return "刷新失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public String priorityAt(String addr, String mode) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        int p;
        String modeStr = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (modeStr.isEmpty() || modeStr.equals("balanced") || modeStr.equals("0")) {
            p = BluetoothGatt.CONNECTION_PRIORITY_BALANCED;
            modeStr = "balanced";
        } else if (modeStr.equals("high") || modeStr.equals("1")) {
            p = BluetoothGatt.CONNECTION_PRIORITY_HIGH;
            modeStr = "high";
        } else if (modeStr.equals("low") || modeStr.equals("low_power") || modeStr.equals("2")) {
            p = BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER;
            modeStr = "low_power";
        } else {
            return "mode 只认 balanced / high / low_power";
        }
        boolean ok = g.requestConnectionPriority(p);
        return (ok ? "已请求" : "请求被拒") + " 连接优先级 " + modeStr;
    }

    @SuppressLint("MissingPermission")
    public String phyAt(String addr, String txStr, String rxStr) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return "需要 Android 8.0+";
        int tx = phyOf(txStr);
        int rx = phyOf(rxStr);
        if (tx < 0 || rx < 0) return "phy 只认 1m / 2m / coded";
        try {
            g.setPreferredPhy(tx, rx, BluetoothDevice.PHY_OPTION_NO_PREFERRED);
        } catch (Throwable e) {
            return "设置 PHY 失败: " + e;
        }
        return "已请求 TX=" + phyName(tx) + " RX=" + phyName(rx) + "（用 gatt_phy 看实际值）";
    }

    @SuppressLint("MissingPermission")
    public String phyState(String addr) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        // 1) Android 14+ 公开 API
        try {
            Object phy = g.getClass().getMethod("getConnectionPhy").invoke(g);
            if (phy != null) {
                Object tx = phy.getClass().getMethod("getTxPhy").invoke(phy);
                Object rx = phy.getClass().getMethod("getRxPhy").invoke(phy);
                return "当前 PHY: TX=" + phyName(((Integer) tx) & 0xFF)
                    + " RX=" + phyName(((Integer) rx) & 0xFF) + "（BluetoothGatt.getConnectionPhy）";
            }
        } catch (Throwable ignored) {
        }
        // 2) 退回 BluetoothDevice.getPhy()（要在父类上找，实现类的 getMethod 找不到）
        try {
            java.lang.reflect.Method meth = BluetoothDevice.class.getDeclaredMethod("getPhy");
            meth.setAccessible(true);
            int p = (Integer) meth.invoke(g.getDevice());
            return "当前 PHY: " + phyName(p & 0xFF) + "（raw=0x" + Integer.toHexString(p) + "）";
        } catch (Throwable ignored) {
        }
        // 3) 拿不到就给出请求值，别报假
        return "系统不暴露实际 PHY（Android " + Build.VERSION.RELEASE + " 上两个入口都不可用）；"
            + "最近一次请求值可从 gatt_phy 的返回确认";
    }

    @SuppressLint("MissingPermission")
    public String rssiAt(String addr) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        m.beginOp("rssi");
        try {
            if (!g.readRemoteRssi()) return "readRemoteRssi 返回 false";
            if (!m.opLatch.await(4, TimeUnit.SECONDS)) { m.endOp("rssi"); return "读 RSSI 超时"; }
        } catch (Throwable e) {
            return "读 RSSI 异常: " + e;
        }
        return m.lastStatus == 0 ? ("RSSI " + m.lastRssi + " dBm") : ("失败 status=" + m.lastStatus);
    }

    @SuppressLint("MissingPermission")
    public String mtuAt(String addr, int want) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        int mtuVal = Math.max(23, Math.min(517, want));
        m.beginOp("mtu");
        try {
            if (!g.requestMtu(mtuVal)) return "requestMtu 返回 false";
            if (!m.opLatch.await(5, TimeUnit.SECONDS)) { m.endOp("mtu"); return "MTU 协商超时"; }
        } catch (Throwable e) {
            return "MTU 异常: " + e;
        }
        return m.lastStatus == 0 ? ("MTU 已协商为 " + m.lastMtu + "（单包可写 " + (m.lastMtu - 3) + " 字节）")
            : ("失败 status=" + m.lastStatus);
    }

    @SuppressLint("MissingPermission")
    public String writeLongAt(String addr, String svc, String chr, String hexStr) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(m.charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr;
        byte[] data = m.unhex(hexStr);
        if (data == null) return "hex 格式不对（示例：0102ff）";
        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
            && (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) == 0) {
            return "该特征不支持写入（props=" + m.props(c.getProperties()) + "），换带 W 或 w 的特征";
        }
        int chunk = Math.max(20, (m.lastMtu <= 0 ? 23 : m.lastMtu) - 3);
        int sent = 0;
        int packets = 0;
        while (sent < data.length) {
            int n = Math.min(chunk, data.length - sent);
            byte[] part = new byte[n];
            System.arraycopy(data, sent, part, 0, n);
            boolean waitAck = (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
            String err = writeOnce(g, c, part, !waitAck);
            if (err != null) return "第 " + (packets + 1) + " 包失败: " + err;
            if (!waitAck) {
                try { Thread.sleep(8); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }
            sent += n;
            packets++;
        }
        return "长写完成：" + data.length + " 字节 / " + packets + " 包（每包 " + chunk + " 字节）";
    }

    @SuppressLint("MissingPermission")
    public String rssiPoll(String addr, int times, int gapMs) {
        m.ensure(null);
        BluetoothGatt g = m.gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        int n = Math.max(1, Math.min(50, times));
        int gap = Math.max(100, Math.min(3000, gapMs));
        StringBuilder sb = new StringBuilder("RSSI 采样 x").append(n).append("：");
        for (int i = 0; i < n; i++) {
            m.beginOp("rssi");
            String v;
            try {
                if (!g.readRemoteRssi()) {
                    m.endOp("rssi");
                    v = "err";
                } else if (!m.opLatch.await(3, TimeUnit.SECONDS)) {
                    m.endOp("rssi");
                    v = "timeout";
                } else {
                    v = m.lastRssi == -999 ? "err" : String.valueOf(m.lastRssi);
                }
            } catch (Throwable e) {
                m.endOp("rssi");
                v = "err";
            }
            sb.append(' ').append(v);
            if (i < n - 1) {
                try {
                    Thread.sleep(gap);
                } catch (InterruptedException ignored) {
                }
            }
        }
        return sb.append(" dBm").toString();
    }

}
