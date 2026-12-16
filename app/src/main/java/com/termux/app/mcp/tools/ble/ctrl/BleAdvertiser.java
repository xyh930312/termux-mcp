package com.termux.app.mcp.tools.ble.ctrl;
import com.termux.app.mcp.tools.ble.BleManager;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.ParcelUuid;
import java.util.*;

/** BleAdvertiser：BleManager 拆出的职责模块，持有 mgr 引用访问共享状态。 */
public final class BleAdvertiser {
    private final BleManager mgr;
    public BleAdvertiser(BleManager mgr) { this.mgr = mgr; }

    private android.bluetooth.le.BluetoothLeAdvertiser advertiser;
    private volatile boolean advertising;
    private String advInfo = "";

    private final android.bluetooth.le.AdvertiseCallback ADV_CB =
        new android.bluetooth.le.AdvertiseCallback() {
            @Override
            public void onStartSuccess(android.bluetooth.le.AdvertiseSettings s) {
                advertising = true;
                advInfo = "广播已启动";
                mgr.log("外设广播已启动");
            }

            @Override
            public void onStartFailure(int code) {
                advertising = false;
                advInfo = "广播启动失败 code=" + code
                    + (code == ADVERTISE_FAILED_DATA_TOO_LARGE ? "（数据太长，去掉设备名或少加服务 UUID）"
                    : code == ADVERTISE_FAILED_FEATURE_UNSUPPORTED ? "（这台手机不支持外设广播）" : "");
                mgr.log(advInfo);
            }
        };

    @SuppressLint("MissingPermission")
    public String advStart(String name, String svcUuid, String manufHex, String mode,
                                  boolean connectable, int timeoutSec) {
        mgr.ensure(null);
        if (mgr.adapter== null) return "没有蓝牙适配器";
        if (!mgr.adapter.isEnabled()) return "蓝牙没开";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (!mgr.adapter.isMultipleAdvertisementSupported()) return "这台手机不支持 BLE 外设广播";
        if (advertising) advStop();
        advertiser = mgr.adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) return "拿不到广播器（可能蓝牙刚关过，重开蓝牙再试）";
        try {
            int m = android.bluetooth.le.AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY;
            String mm = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
            if (mm.equals("balanced") || mm.equals("1"))
                m = android.bluetooth.le.AdvertiseSettings.ADVERTISE_MODE_BALANCED;
            else if (mm.equals("low_power") || mm.equals("low") || mm.equals("2"))
                m = android.bluetooth.le.AdvertiseSettings.ADVERTISE_MODE_LOW_POWER;
            android.bluetooth.le.AdvertiseSettings settings =
                new android.bluetooth.le.AdvertiseSettings.Builder()
                    .setAdvertiseMode(m)
                    .setTxPowerLevel(android.bluetooth.le.AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(connectable)
                    .setTimeout(Math.max(0, Math.min(180, timeoutSec)) * 1000)
                    .build();
            android.bluetooth.le.AdvertiseData.Builder db = new android.bluetooth.le.AdvertiseData.Builder();
            db.setIncludeDeviceName(name != null && !name.trim().isEmpty());
            if (svcUuid != null && !svcUuid.trim().isEmpty()) {
                UUID u = mgr.uuid(svcUuid.trim());
                if (u == null) return "服务 UUID 格式不对";
                db.addServiceUuid(new ParcelUuid(u));
            }
            if (manufHex != null && !manufHex.trim().isEmpty()) {
                byte[] v = mgr.unhex(manufHex.replace(" ", ""));
                if (v == null) return "manufHex 格式不对（示例：4c000215...）";
                db.addManufacturerData(0x004C, v);
            }
            advertiser.startAdvertising(settings, db.build(), ADV_CB);
            advertising = true;
            advInfo = "广播请求已发出";
            return "开始外设广播（可连接=" + connectable + "，超时=" + (timeoutSec <= 0 ? "不限" : timeoutSec + "s")
                + "），用 action=state 看结果";
        } catch (Throwable e) {
            return "启动广播异常: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public String advStop() {
        if (advertiser != null) {
            try {
                advertiser.stopAdvertising(ADV_CB);
            } catch (Throwable ignored) {
            }
        }
        advertising = false;
        advInfo = "广播已停止";
        return "外设广播已停止";
    }

    public String advState() {
        return "外设广播: " + (advertising ? "进行中" : "未开") + (advInfo.isEmpty() ? "" : " · " + advInfo);
    }

    // ------------------------------------------------ 外设：GATT server

}
