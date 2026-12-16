package com.termux.app.mcp.tools.ble.gatt;
import com.termux.app.mcp.tools.ble.BleManager;
import android.bluetooth.*;
import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import java.util.*;

/**
 * GATT 服务端模块：本地 GATT Server 的开启、通知推送、关闭与状态。
 * 从 BleManager 按职责拆出，持有 mgr 引用访问适配器与工具方法。
 */
public final class GattServerLink {
    private final BleManager mgr;
    public GattServerLink(BleManager mgr) { this.mgr = mgr; }


    private BluetoothGattServer server;
    private BluetoothGattService serverSvc;
    private BluetoothGattCharacteristic serverChr;
    private final List<BluetoothDevice> serverClients = new ArrayList<>();

    private final android.bluetooth.BluetoothGattServerCallback SRV_CB =
        new android.bluetooth.BluetoothGattServerCallback() {
            @Override
            @SuppressLint("MissingPermission")
            public void onConnectionStateChange(BluetoothDevice d, int status, int newState) {
                synchronized (mgr.LOCK) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        if (!serverClients.contains(d)) serverClients.add(d);
                        mgr.log("外设：客户端接入 " + d.getAddress());
                    } else {
                        serverClients.remove(d);
                        mgr.log("外设：客户端断开 " + d.getAddress());
                    }
                }
            }

            @Override
            @SuppressLint("MissingPermission")
            public void onCharacteristicReadRequest(BluetoothDevice d, int reqId, int offset,
                                                    BluetoothGattCharacteristic ch) {
                byte[] v = null;
                try {
                    v = ch.getValue();
                } catch (Throwable ignored) {
                }
                if (v == null) v = new byte[0];
                try {
                    server.sendResponse(d, reqId, BluetoothGatt.GATT_SUCCESS, offset, v);
                } catch (Throwable ignored) {
                }
            }

            @Override
            @SuppressLint("MissingPermission")
            public void onCharacteristicWriteRequest(BluetoothDevice d, int reqId,
                                                     BluetoothGattCharacteristic ch, boolean prepared,
                                                     boolean noResp, int offset, byte[] value) {
                try {
                    ch.setValue(value);
                } catch (Throwable ignored) {
                }
                synchronized (mgr.LOCK) {
                    mgr.NOTIFY_LOG.addLast(d.getAddress() + "  (写入服务端) " + mgr.shortUuid(ch.getUuid())
                        + " = " + mgr.hex(value));
                    while (mgr.NOTIFY_LOG.size() > mgr.NOTIFY_MAX) mgr.NOTIFY_LOG.removeFirst();
                }
                mgr.lastValueKey = "server " + mgr.shortUuid(ch.getUuid());
                mgr.lastValue = mgr.hex(value);
                mgr.log("外设：收到写入 " + mgr.hex(value));
                if (!noResp) {
                    try {
                        server.sendResponse(d, reqId, BluetoothGatt.GATT_SUCCESS, offset, value);
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            @SuppressLint("MissingPermission")
            public void onDescriptorWriteRequest(BluetoothDevice d, int reqId, BluetoothGattDescriptor desc,
                                                 boolean prepared, boolean noResp, int offset, byte[] value) {
                try {
                    desc.setValue(value);
                } catch (Throwable ignored) {
                }
                if (!noResp) {
                    try {
                        server.sendResponse(d, reqId, BluetoothGatt.GATT_SUCCESS, offset, value);
                    } catch (Throwable ignored) {
                    }
                }
            }
        };

    @SuppressLint("MissingPermission")
    public String serverOpen(String svcUuid, String chrUuid) {
        mgr.ensure(null);
        if (mgr.adapter == null) return "没有蓝牙适配器";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        GattServerLink.this.serverClose();
        UUID su = mgr.uuid(svcUuid == null || svcUuid.trim().isEmpty()
            ? "0000fff0-0000-1000-8000-00805f9b34fb" : svcUuid.trim());
        UUID cu = mgr.uuid(chrUuid == null || chrUuid.trim().isEmpty()
            ? "0000fff1-0000-1000-8000-00805f9b34fb" : chrUuid.trim());
        if (su == null || cu == null) return "UUID 格式不对";
        try {
            BluetoothManager bm = (BluetoothManager) mgr.app.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm == null) return "拿不到 BluetoothManager";
            server = bm.openGattServer(mgr.app, SRV_CB);
            if (server == null) return "openGattServer 返回 null（可能同时开了太多 GATT 连接）";
            serverSvc = new BluetoothGattService(su, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            serverChr = new BluetoothGattCharacteristic(cu,
                BluetoothGattCharacteristic.PROPERTY_READ
                    | BluetoothGattCharacteristic.PROPERTY_WRITE
                    | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
                    | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE);
            BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(
                UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"),
                BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE);
            serverChr.addDescriptor(cccd);
            serverChr.setValue(new byte[]{0x00});
            serverSvc.addCharacteristic(serverChr);
            boolean added = server.addService(serverSvc);
            if (!added) return "addService 返回 false（可能已有同名服务，先 bt_server_close）";
            return "GATT 服务端已开：服务 " + mgr.shortUuid(su) + " 特征 " + mgr.shortUuid(cu)
                + "，用 bt_server_notify 推送";
        } catch (Throwable e) {
            return "开服务端失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public String serverNotify(String hexStr) {
        if (server == null || serverChr == null) return "服务端没开，先 bt_server_open";
        byte[] data = mgr.unhex(hexStr);
        if (data == null) return "hex 格式不对";
        int n = 0;
        synchronized (mgr.LOCK) {
            for (BluetoothDevice d : serverClients) {
                try {
                    serverChr.setValue(data);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (server.notifyCharacteristicChanged(d, serverChr, false, data) == BluetoothGatt.GATT_SUCCESS) n++;
                    } else if (server.notifyCharacteristicChanged(d, serverChr, false)) {
                        n++;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return n == 0 ? "没有已订阅的客户端（先让对方连上并订阅 CCCD）" : "已向 " + n + " 个客户端推送";
    }

    @SuppressLint("MissingPermission")
    public String serverClose() {
        if (server != null) {
            try {
                if (serverSvc != null) server.removeService(serverSvc);
            } catch (Throwable ignored) {
            }
            try {
                server.close();
            } catch (Throwable ignored) {
            }
        }
        server = null;
        serverSvc = null;
        serverChr = null;
        synchronized (mgr.LOCK) {
            serverClients.clear();
        }
        return "GATT 服务端已关";
    }

    public String serverState() {
        if (server == null) return "GATT 服务端: 未开";
        int n;
        synchronized (mgr.LOCK) {
            n = serverClients.size();
        }
        return "GATT 服务端: 已开" + (serverSvc == null ? "" : " · 服务 " + mgr.shortUuid(serverSvc.getUuid())
            + " · 特征 " + mgr.shortUuid(serverChr.getUuid())) + " · 客户端 " + n + " 个";
    }
}
