package com.termux.app.mcp.tools.ble;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.tools.ble.bridge.BleBridge;
import com.termux.app.mcp.tools.ble.ctrl.BleAdvertiser;
import com.termux.app.mcp.tools.ble.ctrl.BlePairing;
import com.termux.app.mcp.tools.ble.ctrl.BleSecurity;
import com.termux.app.mcp.tools.ble.gatt.GattServerLink;
import com.termux.app.mcp.tools.ble.gatt.SppLink;
import com.termux.app.mcp.tools.ble.scan.BleDiscovery;
import com.termux.app.mcp.tools.ble.scan.BleScanner;
import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 原生 BLE：扫描 / 连接 / 发现服务 / 读写 / 订阅。
 * WebView 没有 Web Bluetooth，所以这条能力由 App 自己提供，页面通过 window.ble.* 调。
 */
public final class BleManager {

    public final GattServerLink gattServer = new GattServerLink(this);
    public final SppLink sppLink = new SppLink(this);
    public volatile boolean watching;
    public String lastCmd = "";
    public volatile BroadcastReceiver sdpRx;
    public volatile List<ParcelUuid> sdpUuids;
    public volatile CountDownLatch sdpLatch;
    final BleSecurity security = new BleSecurity(this);
    public final BleBridge bridge = new BleBridge(this);
    final BleDiscovery discovery = new BleDiscovery(this);
    public final BleScanner bleScanner = new BleScanner(this);
    final BlePairing pairing = new BlePairing(this);
    final BleAdvertiser adv = new BleAdvertiser(this);
    private static final BleManager INSTANCE = new BleManager();

    /** 进程级单例访问器：BLE 适配器是全局唯一资源。 */
    public static BleManager get() { return INSTANCE; }


    // ---- 委托到 BlePairing（配对/经典蓝牙） ----
    public String adapterInfo() { return pairing.adapterInfo(); }
    public String paired() { return pairing.paired(); }
    public String bond(String addr) { return pairing.bond(addr); }
    public String unbond(String addr) { return pairing.unbond(addr); }
    public String classicStart() { return pairing.classicStart(); }
    public String classicStop() { return pairing.classicStop(); }
    public String classicText() { return pairing.classicText(); }
    public String profiles() { return pairing.profiles(); }
    public String classOf(String addr) { return pairing.classOf(addr); }
    public String advText(android.bluetooth.le.ScanRecord rec, String indent) { return pairing.advText(rec, indent); }
    public String classText(android.bluetooth.BluetoothDevice d) { return pairing.classText(d); }

    // ---- 委托到 BleScanner ----
    public String scanStart() { return bleScanner.scanStart(); }
    public String scanStop() { return bleScanner.scanStop(); }
    public String scanBlocking(int ms) { return bleScanner.scanBlocking(ms); }
    public String devicesText() { return bleScanner.devicesText(); }
    public void put(android.bluetooth.le.ScanResult r) { bleScanner.put(r); }

    // ---- 委托到 BleSecurity ----
    public String scanEx(String mode, int ms, String addr) { return security.scanEx(mode, ms, addr); }
    public String sdp(String addr) { return security.sdp(addr); }
    public String pinSet(String addr, String pin) { return security.pinSet(addr, pin); }
    public String pairConfirm(String addr) { return security.pairConfirm(addr); }
    public String cancelBond(String addr) { return security.cancelBond(addr); }

    // ---- 委托到 BleDiscovery ----
    public String watch(boolean on) { return discovery.watch(on); }
    public String beacons() { return discovery.beacons(); }
    public String scanFiltered(int ms, String serviceUuid, String name, int minRssi) { return discovery.scanFiltered(ms, serviceUuid, name, minRssi); }

    // ---- 委托到职责模块 ----
    public String advStart(String name, String svcUuid, String manufHex, String mode,
                           boolean connectable, int timeoutSec) {
        return adv.advStart(name, svcUuid, manufHex, mode, connectable, timeoutSec);
    }
    public String advStop() { return adv.advStop(); }
    public String advState() { return adv.advState(); }



    public Context app;
    public BluetoothAdapter adapter;
    public BluetoothLeScanner scanner;
    public BluetoothGatt gatt;
    public BluetoothDevice device;

    /** 扫码结果 addr -> ScanResult，保序方便页面列表稳定。 */
    public final LinkedHashMap<String, ScanResult> DEVICES = new LinkedHashMap<>();
    /** 已连接设备的 characteristic： "svc/chr" -> char。 */
    final LinkedHashMap<String, BluetoothGattCharacteristic> CHARS = new LinkedHashMap<>();
    public final ArrayDeque<String> LOG = new ArrayDeque<>();
    private final int LOG_MAX = 120;

    public final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    public final Object LOCK = new Object();

    public volatile String phase = "idle";
    public volatile String lastError = "";
    public volatile String lastValue = "";
    public volatile String lastValueKey = "";
    public volatile boolean scanning;
    public volatile int lastRssi = -999;
    public volatile int lastMtu = 0;
    /** 通知记录：最近 N 条 "特征 = hex @时间"。 */
    public final ArrayDeque<String> NOTIFY_LOG = new ArrayDeque<>();
    public final int NOTIFY_MAX = 100;

    CountDownLatch connLatch;
    CountDownLatch svcLatch;
    CountDownLatch opLatch;
    /** 当前正在等待的操作类型：read / write / descriptor / descRead / rssi / mtu。
     *  回调只在类型匹配时生效，避免迟到的旧回调把新一次的等待提前放行。 */
    volatile String opKind;
    volatile int opSeq;
    volatile int lastStatus;
    volatile byte[] opValue;

    private final BleGattOps ops = new BleGattOps(this);
    final BleMulti multi = new BleMulti(this);
    private final BleConnection connection = new BleConnection(this);

    private BleManager() { }

    // ------------------------------------------------------------ 初始化 / 状态

    public void ensure(Context c) {
        if (app == null && c != null) app = c.getApplicationContext();
        if (adapter == null && app != null) {
            try {
                BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
                if (bm != null) adapter = bm.getAdapter();
            } catch (Throwable ignored) {
            }
        }
        if (adapter != null && scanner == null) {
            try {
                scanner = adapter.getBluetoothLeScanner();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 由工具宿主在构造时注入 App Context；没有它 adapter/scanner 都建不起来。 */
    public void init(Context c) {
        ensure(c);
    }

    public void log(String s) {
        synchronized (LOCK) {
            LOG.addLast(s);
            while (LOG.size() > LOG_MAX) LOG.removeFirst();
        }
        // 这些事件（连接、断开、服务发现、订阅、写失败）本来就低频且关键，
        // 以前只躺在私有队列里给 ble_notify_log 读，日志页完全看不到。
        // 但 notify 内容是高频率的（设备每秒可能推几十帧），只走 DEBUG，
        // 否则一开通知就把 2000 条缓冲刷干净。
        if (s.startsWith("notify ")) {
            BridgeLog.d(BridgeLog.BLE, s);
        } else {
            BridgeLog.i(BridgeLog.BLE, s);
        }
    }

    /** 扫描/连接要的运行时权限：Android 12+ 是 SCAN/CONNECT，之前是定位。 */
    public String[] perms() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.ACCESS_FINE_LOCATION};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION};
    }

    public String grantedState() {
        ensure(null);
        if (app == null) return "无 context";
        StringBuilder sb = new StringBuilder();
        for (String p : perms()) {
            String n = p.substring(p.lastIndexOf('.') + 1);
            boolean ok = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
            sb.append(n).append('=').append(ok ? "granted" : "denied").append(' ');
        }
        return sb.toString().trim();
    }

    public boolean hasPerms() {
        if (app == null) return false;
        for (String p : perms()) {
            if (app.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    public String info() {
        ensure(null);
        StringBuilder sb = new StringBuilder();
        sb.append("supported: ").append(adapter != null);
        if (adapter != null) {
            String enabled = "unknown";
            try { if (hasPerms()) enabled = String.valueOf(adapter.isEnabled()); } catch (Throwable ignored) {}
            sb.append("\nenabled: ").append(enabled);
            sb.append("\nble: ").append(app != null
                && app.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE));
        }
        sb.append("\nphase: ").append(phase);
        sb.append("\nscanning: ").append(scanning);
        sb.append("\npermissions: ").append(grantedState());
        if (device != null) sb.append("\ndevice: ").append(device.getAddress());
        if (!lastError.isEmpty()) sb.append("\nlastError: ").append(lastError);
        if (!lastValue.isEmpty()) sb.append("\nlastValue: ").append(lastValue);
        sb.append("\nservices: ").append(CHARS.isEmpty() ? "(无)" : String.valueOf(serviceCount()));
        sb.append("\nlogLines: ").append(LOG.size());
        return sb.toString();
    }

    int serviceCount() {
        if (gatt == null) return 0;
        try {
            List<BluetoothGattService> s = gatt.getServices();
            return s == null ? 0 : s.size();
        } catch (Throwable e) {
            return 0;
        }
    }

    // ------------------------------------------------------------ 扫描

    // ------------------------------------------------------------ GATT 回调

    final BleGattCallback GATT_CB = new BleGattCallback(this);

    /** 开一次操作：类型绑定 + 独立 latch，避免旧回调把新等待提前放行。 */
    CountDownLatch beginOp(String kind) {
        opKind = kind;
        opSeq++;
        opValue = null;
        lastStatus = -1;      // -1 表示本次还没有结果
        opLatch = new CountDownLatch(1);
        return opLatch;
    }

    /** 收尾：只清掉属于自己的类型，防止覆盖后续操作。 */
    void endOp(String kind) {
        if (kind.equals(opKind)) opKind = null;
    }

    void finishOp(int status, byte[] value, String what, String kind) {
        // 类型不匹配 = 上一次操作的迟到回调，直接丢掉，不参与本次结果
        if (!kind.equals(opKind)) {
            log("忽略迟到回调 " + what + "（当前等 " + (opKind == null ? "无" : opKind) + "）");
            return;
        }
        lastStatus = status;
        if (status == 0) {
            if (value != null) {
                opValue = value;
                lastValue = hex(value);
                lastValueKey = what;
            }
            log("ok " + what + (value == null ? "" : " = " + hex(value)));
        } else {
            lastError = what + " 失败 status=" + status;
            log("fail " + what + " status=" + status);
        }
        opKind = null;
        if (opLatch != null) opLatch.countDown();
    }

    void indexChars(BluetoothGatt g) {
        synchronized (LOCK) {
            if (g == null) return;
            String self = null;
            try {
                self = g.getDevice() == null ? null : g.getDevice().getAddress();
            } catch (Throwable ignored) {
            }
            boolean isExtra = self != null && multi.EXTRA.containsKey(self);
            if (!isExtra && gatt != null && g != gatt) isExtra = true;
            LinkedHashMap<String, BluetoothGattCharacteristic> table =
                isExtra ? new LinkedHashMap<String, BluetoothGattCharacteristic>() : CHARS;
            table.clear();
            try {
                List<BluetoothGattService> ss = g.getServices();
                if (ss == null) return;
                for (BluetoothGattService s : ss) {
                    for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                        table.put(key(s.getUuid(), c.getUuid()), c);
                    }
                }
            } catch (Throwable ignored) {
            }
            if (table != CHARS) {
                if (self == null) {
                    try {
                        self = g.getDevice() == null ? null : g.getDevice().getAddress();
                    } catch (Throwable ignored) {
                    }
                }
                if (self != null) multi.EXTRA_CHARS.put(self, table);
            }
        }
    }

    // ------------------------------------------------------------ 连接



    
    
    public String props(int p) { return BleUtil.props(p); }

    public String connect(String addr) { return connection.connect(addr); }
    public String disconnect() { return connection.disconnect(); }
    public String servicesText() { return connection.servicesText(); }
    public String servicesAt(String addr) { return connection.servicesAt(addr); }

    // ------------------------------------------------------------ 读写订阅

    boolean loose(UUID u, String want) { return BleUtil.loose(u, want); }

    BluetoothGattCharacteristic find(String svc, String chr) {
        return find(CHARS, svc, chr);
    }

    BluetoothGattCharacteristic find(Map<String, BluetoothGattCharacteristic> table,
                                                    String svc, String chr) {
        synchronized (LOCK) {
            if (chr == null || chr.trim().isEmpty()) return null;
            String cs = chr.trim();
            String ss = (svc == null || svc.trim().isEmpty()) ? null : svc.trim();
            // 1) 精确命中（service + characteristic）
            BluetoothGattCharacteristic c = table.get(key(uuid(ss), uuid(cs)));
            if (c != null) return c;
            // 2) 宽松命中：给了 service 就只在该 service 里找，没给才要求全表唯一
            BluetoothGattCharacteristic hit = null;
            int n = 0;
            for (Map.Entry<String, BluetoothGattCharacteristic> e : table.entrySet()) {
                String k = e.getKey();
                int cut = k.indexOf('/');
                if (ss != null && cut > 0) {
                    UUID su;
                    try {
                        su = UUID.fromString(k.substring(0, cut));
                    } catch (Throwable t) {
                        continue;
                    }
                    if (!loose(su, ss)) continue;
                }
                if (loose(e.getValue().getUuid(), cs)) {
                    hit = e.getValue();
                    n++;
                }
            }
            return n == 1 ? hit : null;
        }
    }

    @SuppressLint("MissingPermission")
    public String read(String svc, String chr) {
        return readAt("", svc, chr);
    }


    @SuppressLint("MissingPermission")
    public String write(String svc, String chr, String hexStr, boolean noResp) {
        return writeAt("", svc, chr, hexStr, noResp);
    }


    @SuppressLint("MissingPermission")
    public String notify(String svc, String chr, boolean on) {
        return notifyAt("", svc, chr, on);
    }


    // ------------------------------------------------------------ 工具函数（委托 BleUtil）

    public UUID uuid(String s) { return BleUtil.uuid(s); }
    private String key(UUID s, UUID c) { return BleUtil.key(s, c); }
    public String uuidFull(UUID u) { return BleUtil.uuidFull(u); }
    public String shortUuid(UUID u) { return BleUtil.shortUuid(u); }
    public String hex(byte[] b) { return BleUtil.hex(b); }
    public byte[] unhex(String s) { return BleUtil.unhex(s); }

    // ------------------------------------------------------------ 扩展：适配器 / 配对 / 经典蓝牙

    /** 经典蓝牙发现结果：addr -> "name|rssi|class"。 */
    public final LinkedHashMap<String, String> CLASSIC = new LinkedHashMap<>();
    public android.content.BroadcastReceiver discRx;
    public volatile boolean discovering;

    void noteNotify(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        synchronized (LOCK) {
            String who = "";
            try {
                who = g == null || g.getDevice() == null ? "" : g.getDevice().getAddress() + "  ";
            } catch (Throwable ignored) {
            }
            NOTIFY_LOG.addLast(who + shortUuid(ch.getUuid()) + " = " + hex(ch.getValue()));
            while (NOTIFY_LOG.size() > NOTIFY_MAX) NOTIFY_LOG.removeFirst();
        }
    }

    @SuppressLint("MissingPermission")
    public String adv(String addr) {
        ensure(null);
        synchronized (LOCK) {
            if (DEVICES.isEmpty()) return "没有广播缓存，先 ble_scan";
            if (addr != null && !addr.trim().isEmpty()) {
                ScanResult r = DEVICES.get(addr.trim().toUpperCase(Locale.ROOT));
                if (r == null) return "缓存里没有 " + addr + "，先 ble_scan";
                return r.getDevice().getAddress() + "  rssi=" + r.getRssi() + "\n" + advText(r.getScanRecord(), "");
            }
            StringBuilder sb = new StringBuilder();
            for (ScanResult r : DEVICES.values()) {
                sb.append(r.getDevice().getAddress()).append("  rssi=").append(r.getRssi()).append('\n');
                sb.append(advText(r.getScanRecord(), "  "));
            }
            return sb.toString().trim();
        }
    }

    



    @SuppressLint("MissingPermission")
    private BluetoothGattDescriptor findDesc(String svc, String chr, String desc) { return ops.findDesc("", svc, chr, desc); }
    public String descRead(String svc, String chr, String desc) {
        return descReadAt("", svc, chr, desc);
    }

    
    @SuppressLint("MissingPermission")
    public String descWrite(String svc, String chr, String desc, String hexStr) {
        return descWriteAt("", svc, chr, desc, hexStr);
    }

    
    
    /** 清 GATT 缓存：外设固件更新后服务表变了，不刷新读到的还是旧的。 */

    public String readAt(String addr, String svc, String chr) { return ops.readAt(addr, svc, chr); }

    public String writeAt(String addr, String svc, String chr, String hexStr, boolean noResp) { return ops.writeAt(addr, svc, chr, hexStr, noResp); }

    public String notifyAt(String addr, String svc, String chr, boolean on) { return ops.notifyAt(addr, svc, chr, on); }

    public String rssi() { return ops.rssi(); }

    public String mtu(int want) { return ops.mtu(want); }

    public String descReadAt(String addr, String svc, String chr, String desc) { return ops.descReadAt(addr, svc, chr, desc); }

    public String descWriteAt(String addr, String svc, String chr, String desc, String hexStr) { return ops.descWriteAt(addr, svc, chr, desc, hexStr); }

    public String notifyLog(boolean clear) { return ops.notifyLog(clear); }

    public String refresh() { return ops.refresh(); }

    public String priorityAt(String addr, String mode) { return ops.priorityAt(addr, mode); }

    public String phyAt(String addr, String txStr, String rxStr) { return ops.phyAt(addr, txStr, rxStr); }

    public String phyState(String addr) { return ops.phyState(addr); }

    public String rssiAt(String addr) { return ops.rssiAt(addr); }

    public String mtuAt(String addr, int want) { return ops.mtuAt(addr, want); }

    public String writeLongAt(String addr, String svc, String chr, String hexStr) { return ops.writeLongAt(addr, svc, chr, hexStr); }

    public String rssiPoll(String addr, int times, int gapMs) { return ops.rssiPoll(addr, times, gapMs); }

    // ------------------------------------------------------------ 扩展：多连接


    BluetoothGatt gattOf(String addr) {
        if (addr == null || addr.trim().isEmpty()) return gatt;
        String a = addr.trim().toUpperCase(Locale.ROOT);
        // 先认主连接：以前这里只查 EXTRA，带地址调用时主连接永远匹配不上
        try {
            if (gatt != null && gatt.getDevice() != null
                && a.equals(gatt.getDevice().getAddress().toUpperCase(Locale.ROOT))) return gatt;
        } catch (Throwable ignored) {
        }
        return multi.EXTRA.get(a);
    }

    LinkedHashMap<String, BluetoothGattCharacteristic> charsOf(String addr) {
        if (addr == null || addr.trim().isEmpty()) return CHARS;
        String a = addr.trim().toUpperCase(Locale.ROOT);
        try {
            if (device != null && a.equals(device.getAddress().toUpperCase(Locale.ROOT))) return CHARS;
        } catch (Throwable ignored) {
        }
        LinkedHashMap<String, BluetoothGattCharacteristic> m = multi.EXTRA_CHARS.get(a);
        return m == null ? new LinkedHashMap<String, BluetoothGattCharacteristic>() : m;
    }

    public String multiConnect(String addr) { return multi.multiConnect(addr); }
    public String multiList() { return multi.multiList(); }
    public String multiDisconnect(String addr) { return multi.multiDisconnect(addr); }

    // ------------------------------------------------------------ 扩展三：补齐全部缺口

    public String descPerm(int p) { return BleUtil.descPerm(p); }

    // ------------------------------------------------ 连接调优


    private int phyOf(String s) { return BleUtil.phyOf(s); }
    private String phyName(int p) { return BleUtil.phyName(p); }


    /** 读实际 PHY：优先公开的 BluetoothGatt.getConnectionPhy()，再退回 BluetoothDevice.getPhy() 反射。 */



    /** 按 MTU 自动分包长写，逐包等 GATT 回调。 */


    /** 连续采样 RSSI，返回一串趋势。 */

}
