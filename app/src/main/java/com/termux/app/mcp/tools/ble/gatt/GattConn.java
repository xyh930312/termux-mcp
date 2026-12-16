package com.termux.app.mcp.tools.ble.gatt;
import com.termux.app.mcp.tools.ble.BleManager;
import android.content.Context;

/**
 * GATT 连接管理层：连接、发现服务、读写特征、通知、多连接与 SPP。
 *
 * <p>这一层把「连接态能力」和 BleManager 的扫描/广播/配对/经典蓝牙能力分开，
 * 让工具集按职责调用。实现委托到底层 BleManager（进程级单例），行为完全等价。</p>
 */
public final class GattConn {

    private GattConn() {}
    public static void init(Context c) {
        BleManager.get().init(c);
    }
    public static String[] perms() {
        return BleManager.get().perms();
    }
    public static String info() {
        return BleManager.get().info();
    }
    public static String scanStart() {
        return BleManager.get().scanStart();
    }
    public static String scanStop() {
        return BleManager.get().scanStop();
    }
    public static String scanBlocking(int ms) {
        return BleManager.get().scanBlocking(ms);
    }
    public static String devicesText() {
        return BleManager.get().devicesText();
    }
    public static String connect(String addr) {
        return BleManager.get().connect(addr);
    }
    public static String disconnect() {
        return BleManager.get().disconnect();
    }
    public static String servicesAt(String addr) {
        return BleManager.get().servicesAt(addr);
    }
    public static String readAt(String addr, String svc, String chr) {
        return BleManager.get().readAt(addr, svc, chr);
    }
    public static String writeAt(String addr, String svc, String chr, String hexStr, boolean noResp) {
        return BleManager.get().writeAt(addr, svc, chr, hexStr, noResp);
    }
    public static String notifyAt(String addr, String svc, String chr, boolean on) {
        return BleManager.get().notifyAt(addr, svc, chr, on);
    }
    public static String adapterInfo() {
        return BleManager.get().adapterInfo();
    }
    public static String descReadAt(String addr, String svc, String chr, String desc) {
        return BleManager.get().descReadAt(addr, svc, chr, desc);
    }
    public static String descWriteAt(String addr, String svc, String chr, String desc, String hexStr) {
        return BleManager.get().descWriteAt(addr, svc, chr, desc, hexStr);
    }
    public static String notifyLog(boolean clear) {
        return BleManager.get().notifyLog(clear);
    }
    public static String refresh() {
        return BleManager.get().refresh();
    }
    public static String multiConnect(String addr) {
        return BleManager.get().multiConnect(addr);
    }
    public static String multiList() {
        return BleManager.get().multiList();
    }
    public static String multiDisconnect(String addr) {
        return BleManager.get().multiDisconnect(addr);
    }
    public static String priorityAt(String addr, String mode) {
        return BleManager.get().priorityAt(addr, mode);
    }
    public static String phyAt(String addr, String txStr, String rxStr) {
        return BleManager.get().phyAt(addr, txStr, rxStr);
    }
    public static String phyState(String addr) {
        return BleManager.get().phyState(addr);
    }
    public static String rssiAt(String addr) {
        return BleManager.get().rssiAt(addr);
    }
    public static String mtuAt(String addr, int want) {
        return BleManager.get().mtuAt(addr, want);
    }
    public static String writeLongAt(String addr, String svc, String chr, String hexStr) {
        return BleManager.get().writeLongAt(addr, svc, chr, hexStr);
    }
    public static String rssiPoll(String addr, int times, int gapMs) {
        return BleManager.get().rssiPoll(addr, times, gapMs);
    }
    public static String scanEx(String mode, int ms, String onlyAddr) {
        return BleManager.get().scanEx(mode, ms, onlyAddr);
    }
    public static String scanFiltered(int ms, String serviceUuid, String name, int minRssi) {
        return BleManager.get().scanFiltered(ms, serviceUuid, name, minRssi);
    }
    public static String sppConnect(String addr, String uuidStr) {
        return BleManager.get().sppLink.sppConnect(addr, uuidStr);
    }
    public static String sppSend(String text, boolean isHex) {
        return BleManager.get().sppLink.sppSend(text, isHex);
    }
    public static String sppRecv(int ms) {
        return BleManager.get().sppLink.sppRecv(ms);
    }
    public static String sppClose() {
        return BleManager.get().sppLink.sppClose();
    }
    public static String sppState() {
        return BleManager.get().sppLink.sppState();
    }
}
