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
    private final LinkedHashMap<String, BluetoothGattCharacteristic> CHARS = new LinkedHashMap<>();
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

    private CountDownLatch connLatch;
    private CountDownLatch svcLatch;
    private CountDownLatch opLatch;
    /** 当前正在等待的操作类型：read / write / descriptor / descRead / rssi / mtu。
     *  回调只在类型匹配时生效，避免迟到的旧回调把新一次的等待提前放行。 */
    private volatile String opKind;
    private volatile int opSeq;
    private volatile int lastStatus;
    private volatile byte[] opValue;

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
            sb.append("\nenabled: ").append(adapter.isEnabled());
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

    private int serviceCount() {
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

    private final BluetoothGattCallback GATT_CB = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("conn state=" + newState + " status=" + status);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                phase = "connected";
                lastError = "";
                if (connLatch != null) connLatch.countDown();
                try {
                    g.discoverServices();
                } catch (Throwable e) {
                    lastError = "发现服务失败: " + e;
                    BridgeLog.w(BridgeLog.BLE, lastError, e);
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                phase = "idle";
                if (status != 0) lastError = "连接断开 status=" + status;
                if (connLatch != null) connLatch.countDown();
                if (svcLatch != null) svcLatch.countDown();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            lastStatus = status;
            indexChars(g);
            log("服务发现 status=" + status + " services=" + serviceCount());
            if (svcLatch != null) svcLatch.countDown();
        }

        // API 33+
        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch,
                                         byte[] value, int status) {
            finishOp(status, value, "read " + shortUuid(ch.getUuid()), "read");
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            finishOp(status, null, "write " + shortUuid(ch.getUuid()), "write");
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value) {
            if (value == null) return;
            lastValueKey = shortUuid(ch.getUuid());
            lastValue = hex(value);
            noteNotify(g, ch);
            log("notify " + lastValueKey + " = " + lastValue);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            finishOp(status, null, "descriptor " + shortUuid(d.getUuid()), "descriptor");
        }

        // API 33+ 的描述符读回调（带 value）
        @Override
        public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int status, byte[] value) {
            finishOp(status, value, "descRead " + shortUuid(d.getUuid()), "descRead");
        }

        // 老系统走这一组
        @Override
        @SuppressWarnings("deprecation")
        public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            byte[] v = null;
            try {
                v = d.getValue();
            } catch (Throwable ignored) {
            }
            finishOp(status, v, "descRead " + shortUuid(d.getUuid()), "descRead");
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt g, int rssi, int status) {
            lastRssi = rssi;
            finishOp(status, null, "rssi", "rssi");
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            lastMtu = mtu;
            finishOp(status, null, "mtu", "mtu");
        }

        // 老系统（API < 33）走这一组
        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            byte[] v = null;
            try {
                v = ch.getValue();
            } catch (Throwable ignored) {
            }
            finishOp(status, v, "read " + shortUuid(ch.getUuid()), "read");
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = null;
            try {
                v = ch.getValue();
            } catch (Throwable ignored) {
            }
            if (v == null) return;
            lastValueKey = shortUuid(ch.getUuid());
            lastValue = hex(v);
            noteNotify(g, ch);
            log("notify " + lastValueKey + " = " + lastValue);
        }
    };

    /** 开一次操作：类型绑定 + 独立 latch，避免旧回调把新等待提前放行。 */
    private CountDownLatch beginOp(String kind) {
        opKind = kind;
        opSeq++;
        opValue = null;
        lastStatus = -1;      // -1 表示本次还没有结果
        opLatch = new CountDownLatch(1);
        return opLatch;
    }

    /** 收尾：只清掉属于自己的类型，防止覆盖后续操作。 */
    private void endOp(String kind) {
        if (kind.equals(opKind)) opKind = null;
    }

    private void finishOp(int status, byte[] value, String what, String kind) {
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

    private void indexChars(BluetoothGatt g) {
        synchronized (LOCK) {
            if (g == null) return;
            String self = null;
            try {
                self = g.getDevice() == null ? null : g.getDevice().getAddress();
            } catch (Throwable ignored) {
            }
            boolean isExtra = self != null && EXTRA.containsKey(self);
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
                if (self != null) EXTRA_CHARS.put(self, table);
            }
        }
    }

    // ------------------------------------------------------------ 连接

    @SuppressLint("MissingPermission")
    public String connect(String addr) {
        ensure(null);
        if (adapter == null) return "没有 BLE 适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        disconnect();
        // 边扫边连在多数手机上直接 status=62，先把扫描停掉再连
        if (scanning) {
            scanStop();
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim());
            device = d;
            connLatch = new CountDownLatch(1);
            phase = "connecting";
            lastError = "";
            log("连接 " + addr);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                gatt = d.connectGatt(app, false, GATT_CB, BluetoothDevice.TRANSPORT_LE);
            } else {
                gatt = d.connectGatt(app, false, GATT_CB);
            }
            if (gatt == null) {
                phase = "error";
                return "connectGatt 返回 null";
            }
            boolean ok = connLatch.await(12, TimeUnit.SECONDS);
            // status 62/133 这类瞬断（上一轮 GATT 没释放干净、射频刚切过来）重试一次通常就通
            for (int retry = 0; (!ok || !"connected".equals(phase)) && retry < 2; retry++) {
                String why = lastError;
                if (!(why.contains("62") || why.contains("133") || why.contains("超时"))) break;
                log("重连第 " + (retry + 1) + " 次（上次 " + why + "）");
                try {
                    if (gatt != null) gatt.close();
                } catch (Throwable ignored) {
                }
                gatt = null;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    gatt = d.connectGatt(app, false, GATT_CB, BluetoothDevice.TRANSPORT_LE);
                } else {
                    gatt = d.connectGatt(app, false, GATT_CB);
                }
                if (gatt == null) break;
                connLatch = new CountDownLatch(1);
                ok = connLatch.await(12, TimeUnit.SECONDS);
            }
            if (!ok || !"connected".equals(phase)) {
                phase = "error";
                lastError = lastError.isEmpty() ? "连接超时" : lastError;
                String msg = "连接失败: " + lastError;
                // 连接失败必须把 gatt 彻底关掉并置空，否则后续 read/rssi/mtu 会拿到
                // 一个"存在但没连上"的僵尸 gatt，卡到超时还读上次的残留值
                try {
                    if (gatt != null) {
                        gatt.disconnect();
                        gatt.close();
                    }
                } catch (Throwable ignored) {
                }
                gatt = null;
                device = null;
                synchronized (LOCK) {
                    CHARS.clear();
                }
                return msg;
            }
            svcLatch = new CountDownLatch(1);
            boolean sv = svcLatch.await(8, TimeUnit.SECONDS);
            if (!sv) return "已连接，但服务发现超时";
            return "已连接 " + addr + "，服务 " + serviceCount() + " 个\n" + servicesText();
        } catch (Throwable e) {
            phase = "error";
            lastError = "连接异常: " + e;
            return lastError;
        }
    }

    @SuppressLint("MissingPermission")
    public String disconnect() {
        ensure(null);
        try {
            if (gatt != null) {
                gatt.disconnect();
                gatt.close();
            }
        } catch (Throwable ignored) {
        }
        gatt = null;
        device = null;
        synchronized (LOCK) {
            CHARS.clear();
        }
        if (!"scanning".equals(phase)) phase = "idle";
        return "已断开";
    }

    public String servicesText() {
        return servicesAt("");
    }

    public String servicesAt(String addr) {
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备";
        StringBuilder sb = new StringBuilder();
        try {
            List<BluetoothGattService> ss = g.getServices();
            if (ss == null || ss.isEmpty()) return "没有服务（可能还没发现完）";
            for (BluetoothGattService s : ss) {
                sb.append(shortUuid(s.getUuid())).append("  [").append(uuidFull(s.getUuid())).append("]\n");
                for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                    sb.append("   └ ").append(shortUuid(c.getUuid()))
                        .append("  props=").append(props(c.getProperties()))
                        .append("  [").append(uuidFull(c.getUuid())).append("]\n");
                    try {
                        List<BluetoothGattDescriptor> ds = c.getDescriptors();
                        if (ds != null) {
                            for (BluetoothGattDescriptor d : ds) {
                                sb.append("      ↳ desc ").append(shortUuid(d.getUuid()))
                                    .append("  perm=").append(descPerm(d.getPermissions())).append('\n');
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

    public String props(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattCharacteristic.PROPERTY_READ) != 0) sb.append("R");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) sb.append("W");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) sb.append("w");
        if ((p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) sb.append("N");
        if ((p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) sb.append("I");
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // ------------------------------------------------------------ 读写订阅

    /** 短码（2a19 / 6e400003）或任意前缀能对上全量 UUID；标准 base 补零也认。 */
    private boolean loose(UUID u, String want) {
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

    private BluetoothGattCharacteristic find(String svc, String chr) {
        return find(CHARS, svc, chr);
    }

    private BluetoothGattCharacteristic find(Map<String, BluetoothGattCharacteristic> table,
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
    public String readAt(String addr, String svc, String chr) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr + "（用 ble_services 看可用的）";
        beginOp("read");
        opValue = null;
        try {
            boolean r = g.readCharacteristic(c);
            if (!r) return "readCharacteristic 返回 false";
            if (!opLatch.await(6, TimeUnit.SECONDS)) { endOp("read"); return "读超时"; }
        } catch (Throwable e) {
            return "读异常: " + e;
        }
        if (lastStatus != 0) return "读失败 status=" + lastStatus;
        return opValue == null ? "(空)" : hex(opValue);
    }

    @SuppressLint("MissingPermission")
    public String write(String svc, String chr, String hexStr, boolean noResp) {
        return writeAt("", svc, chr, hexStr, noResp);
    }

    @SuppressLint("MissingPermission")
    public String writeAt(String addr, String svc, String chr, String hexStr, boolean noResp) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr;
        byte[] data = unhex(hexStr);
        if (data == null) return "hex 格式不对（示例：0102ff）";
        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
            && (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) == 0) {
            return "该特征不支持写入（props=" + props(c.getProperties()) + "），换一个带 W 或 w 的特征";
        }
        beginOp("write");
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
            if (noResp) return "已发送（无响应）" + hex(data);
            if (!opLatch.await(6, TimeUnit.SECONDS)) { endOp("write"); return "写超时"; }
        } catch (Throwable e) {
            BridgeLog.w(BridgeLog.BLE, "写特征异常 " + svc + "/" + chr, e);
            return "写异常: " + e;
        }
        return lastStatus == 0 ? "已写入 " + hex(data) : "写失败 status=" + lastStatus;
    }

    @SuppressLint("MissingPermission")
    public String notify(String svc, String chr, boolean on) {
        return notifyAt("", svc, chr, on);
    }

    @SuppressLint("MissingPermission")
    public String notifyAt(String addr, String svc, String chr, boolean on) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(charsOf(addr), svc, chr);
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
                beginOp("descriptor");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(d, v);
                } else {
                    d.setValue(v);
                    g.writeDescriptor(d);
                }
                opLatch.await(5, TimeUnit.SECONDS);
                endOp("descriptor");
            }
            log((on ? "订阅 " : "取消订阅 ") + shortUuid(c.getUuid()));
            return on ? "已订阅 " + shortUuid(c.getUuid()) : "已取消订阅";
        } catch (Throwable e) {
            BridgeLog.w(BridgeLog.BLE, "订阅异常 " + svc + "/" + chr, e);
            return "订阅异常: " + e;
        }
    }

    // ------------------------------------------------------------ 工具函数

    public UUID uuid(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return null;
        if (t.length() == 4) t = "0000" + t + "-0000-1000-8000-00805f9b34fb";
        else if (t.length() == 8) t = t + "-0000-1000-8000-00805f9b34fb";
        try {
            return UUID.fromString(t);
        } catch (Throwable e) {
            return null;
        }
    }

    private String key(UUID s, UUID c) {
        return (s == null ? "?" : s.toString()) + "/" + (c == null ? "?" : c.toString());
    }

    public String uuidFull(UUID u) {
        return u == null ? "?" : u.toString().toLowerCase(Locale.ROOT);
    }

    /** 标准 base UUID 显示成 16 位短写，其余显示全长。 */
    public String shortUuid(UUID u) {
        if (u == null) return "?";
        String s = u.toString().toLowerCase(Locale.ROOT);
        if (s.endsWith("-0000-1000-8000-00805f9b34fb")) return s.substring(4, 8);
        return s;
    }

    public String hex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xFF));
        return sb.toString();
    }

    public byte[] unhex(String s) {
        if (s == null) return null;
        String t = s.replaceAll("[^0-9a-fA-F]", "");
        if (t.length() % 2 != 0) return null;
        byte[] out = new byte[t.length() / 2];
        for (int i = 0; i < out.length; i++) {
            try {
                out[i] = (byte) Integer.parseInt(t.substring(i * 2, i * 2 + 2), 16);
            } catch (Throwable e) {
                return null;
            }
        }
        return out;
    }

    // ------------------------------------------------------------ 扩展：适配器 / 配对 / 经典蓝牙

    /** 经典蓝牙发现结果：addr -> "name|rssi|class"。 */
    public final LinkedHashMap<String, String> CLASSIC = new LinkedHashMap<>();
    public android.content.BroadcastReceiver discRx;
    public volatile boolean discovering;

    private void noteNotify(BluetoothGatt g, BluetoothGattCharacteristic ch) {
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

    public String rssi() {
        ensure(null);
        if (gatt == null) return "没有连接设备，先 ble_connect";
        beginOp("rssi");
        try {
            if (!gatt.readRemoteRssi()) return "readRemoteRssi 返回 false";
            if (!opLatch.await(4, TimeUnit.SECONDS)) { endOp("rssi"); return "读 RSSI 超时"; }
        } catch (Throwable e) {
            return "读 RSSI 异常: " + e;
        }
        return lastStatus == 0 ? ("RSSI " + lastRssi + " dBm") : ("失败 status=" + lastStatus);
    }

    @SuppressLint("MissingPermission")
    public String mtu(int want) {
        ensure(null);
        if (gatt == null) return "没有连接设备，先 ble_connect";
        int m = Math.max(23, Math.min(517, want));
        beginOp("mtu");
        try {
            if (!gatt.requestMtu(m)) return "requestMtu 返回 false";
            if (!opLatch.await(5, TimeUnit.SECONDS)) { endOp("mtu"); return "MTU 协商超时"; }
        } catch (Throwable e) {
            return "MTU 异常: " + e;
        }
        return lastStatus == 0 ? ("MTU 已协商为 " + lastMtu + "（单包可写 " + (lastMtu - 3) + " 字节）")
            : ("失败 status=" + lastStatus);
    }

    private BluetoothGattDescriptor findDesc(String svc, String chr, String desc) {
        return findDesc("", svc, chr, desc);
    }

    private BluetoothGattDescriptor findDesc(String addr, String svc, String chr, String desc) {
        BluetoothGattCharacteristic c = find(charsOf(addr), svc, chr);
        if (c == null) return null;
        try {
            List<BluetoothGattDescriptor> ds = c.getDescriptors();
            if (ds == null || ds.isEmpty()) return null;
            if (desc == null || desc.trim().isEmpty()) return ds.get(0);
            for (BluetoothGattDescriptor d : ds) {
                if (loose(d.getUuid(), desc.trim())) return d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    public String descRead(String svc, String chr, String desc) {
        return descReadAt("", svc, chr, desc);
    }

    public String descReadAt(String addr, String svc, String chr, String desc) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattDescriptor d = findDesc(addr, svc, chr, desc);
        if (d == null) return "找不到描述符 " + desc + "（服务/特征：" + svc + "/" + chr + "）";
        beginOp("descRead");
        opValue = null;
        try {
            if (!g.readDescriptor(d)) return "readDescriptor 返回 false";
            if (!opLatch.await(5, TimeUnit.SECONDS)) { endOp("descRead"); return "读描述符超时"; }
        } catch (Throwable e) {
            return "读描述符异常: " + e;
        }
        if (lastStatus != 0) return "读失败 status=" + lastStatus;
        return opValue == null ? "(空)" : hex(opValue);
    }

    @SuppressLint("MissingPermission")
    public String descWrite(String svc, String chr, String desc, String hexStr) {
        return descWriteAt("", svc, chr, desc, hexStr);
    }

    public String descWriteAt(String addr, String svc, String chr, String desc, String hexStr) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattDescriptor d = findDesc(addr, svc, chr, desc);
        if (d == null) return "找不到描述符 " + desc;
        byte[] data = unhex(hexStr);
        if (data == null) return "hex 格式不对（示例：0100）";
        beginOp("descriptor");
        try {
            boolean ok;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ok = g.writeDescriptor(d, data) == BluetoothGatt.GATT_SUCCESS;
            } else {
                d.setValue(data);
                ok = g.writeDescriptor(d);
            }
            if (!ok) return "writeDescriptor 返回 false";
            if (!opLatch.await(5, TimeUnit.SECONDS)) { endOp("descriptor"); return "写描述符超时"; }
        } catch (Throwable e) {
            return "写描述符异常: " + e;
        }
        return lastStatus == 0 ? ("已写入描述符 " + hex(data)) : ("写失败 status=" + lastStatus);
    }

    public String notifyLog(boolean clear) {
        synchronized (LOCK) {
            if (NOTIFY_LOG.isEmpty()) return "还没有收到通知（先 ble_notify 订阅）";
            StringBuilder sb = new StringBuilder();
            for (String s : NOTIFY_LOG) sb.append(s).append('\n');
            if (clear) NOTIFY_LOG.clear();
            return sb.toString().trim();
        }
    }

    /** 清 GATT 缓存：外设固件更新后服务表变了，不刷新读到的还是旧的。 */
    @SuppressLint("MissingPermission")
    public String refresh() {
        ensure(null);
        if (gatt == null) return "没有连接设备，先 ble_connect";
        try {
            java.lang.reflect.Method m = gatt.getClass().getMethod("refresh");
            m.setAccessible(true);
            Object r = m.invoke(gatt);
            return "已请求刷新 GATT 缓存（" + r + "），建议断开重连后再读服务";
        } catch (Throwable e) {
            return "刷新失败: " + e;
        }
    }

    // ------------------------------------------------------------ 扩展：多连接

    private final LinkedHashMap<String, BluetoothGatt> EXTRA = new LinkedHashMap<>();
    private final LinkedHashMap<String, LinkedHashMap<String, BluetoothGattCharacteristic>> EXTRA_CHARS =
        new LinkedHashMap<>();

    private BluetoothGatt gattOf(String addr) {
        if (addr == null || addr.trim().isEmpty()) return gatt;
        String a = addr.trim().toUpperCase(Locale.ROOT);
        // 先认主连接：以前这里只查 EXTRA，带地址调用时主连接永远匹配不上
        try {
            if (gatt != null && gatt.getDevice() != null
                && a.equals(gatt.getDevice().getAddress().toUpperCase(Locale.ROOT))) return gatt;
        } catch (Throwable ignored) {
        }
        return EXTRA.get(a);
    }

    private LinkedHashMap<String, BluetoothGattCharacteristic> charsOf(String addr) {
        if (addr == null || addr.trim().isEmpty()) return CHARS;
        String a = addr.trim().toUpperCase(Locale.ROOT);
        try {
            if (device != null && a.equals(device.getAddress().toUpperCase(Locale.ROOT))) return CHARS;
        } catch (Throwable ignored) {
        }
        LinkedHashMap<String, BluetoothGattCharacteristic> m = EXTRA_CHARS.get(a);
        return m == null ? new LinkedHashMap<String, BluetoothGattCharacteristic>() : m;
    }

    @SuppressLint("MissingPermission")
    public String multiConnect(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        String a = addr.trim().toUpperCase(Locale.ROOT);
        if (gatt != null && device != null && a.equals(device.getAddress())) return "这台已经是主连接";
        if (EXTRA.containsKey(a)) return "已经连着 " + a;
        if (scanning) scanStop();
        try {
            BluetoothDevice d = adapter.getRemoteDevice(a);
            connLatch = new CountDownLatch(1);
            BluetoothGatt g = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? d.connectGatt(app, false, GATT_CB, BluetoothDevice.TRANSPORT_LE)
                : d.connectGatt(app, false, GATT_CB);
            if (g == null) return "connectGatt 返回 null";
            EXTRA.put(a, g);
            boolean ok = connLatch.await(12, TimeUnit.SECONDS);
            if (!ok) {
                EXTRA.remove(a);
                try {
                    g.close();
                } catch (Throwable ignored) {
                }
                return "副连接超时（多数手机最多同时 3–4 条 GATT，先断开别的）";
            }
            svcLatch = new CountDownLatch(1);
            svcLatch.await(8, TimeUnit.SECONDS);
            return "副连接成功 " + a + "，当前共 " + (EXTRA.size() + (gatt != null ? 1 : 0)) + " 条";
        } catch (Throwable e) {
            return "副连接失败: " + e;
        }
    }

    public String multiList() {
        ensure(null);
        StringBuilder sb = new StringBuilder();
        sb.append("主连接: ").append(gatt != null && device != null ? device.getAddress() : "(无)").append('\n');
        sb.append("副连接: ").append(EXTRA.size()).append(" 条");
        for (String a : EXTRA.keySet()) sb.append("\n  ").append(a);
        return sb.toString();
    }

    @SuppressLint("MissingPermission")
    public String multiDisconnect(String addr) {
        ensure(null);
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        String a = addr.trim().toUpperCase(Locale.ROOT);
        if (gatt != null && device != null && a.equals(device.getAddress())) return disconnect();
        BluetoothGatt g = EXTRA.remove(a);
        EXTRA_CHARS.remove(a);
        if (g == null) return "没有这条副连接: " + a;
        try {
            g.disconnect();
            g.close();
        } catch (Throwable ignored) {
        }
        return "已断开副连接 " + a;
    }

    // ------------------------------------------------------------ 扩展三：补齐全部缺口

    public String descPerm(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattDescriptor.PERMISSION_READ) != 0) sb.append('R');
        if ((p & BluetoothGattDescriptor.PERMISSION_WRITE) != 0) sb.append('W');
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // ------------------------------------------------ 连接调优

    @SuppressLint("MissingPermission")
    public String priorityAt(String addr, String mode) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        int p;
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty() || m.equals("balanced") || m.equals("0")) {
            p = BluetoothGatt.CONNECTION_PRIORITY_BALANCED;
            m = "balanced";
        } else if (m.equals("high") || m.equals("1")) {
            p = BluetoothGatt.CONNECTION_PRIORITY_HIGH;
            m = "high";
        } else if (m.equals("low") || m.equals("low_power") || m.equals("2")) {
            p = BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER;
            m = "low_power";
        } else {
            return "mode 只认 balanced / high / low_power";
        }
        boolean ok = g.requestConnectionPriority(p);
        return (ok ? "已请求" : "请求被拒") + " 连接优先级 " + m;
    }

    private int phyOf(String s) {
        String m = s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty() || m.equals("auto") || m.equals("0")) return BluetoothDevice.PHY_LE_1M;
        if (m.equals("1m") || m.equals("1")) return BluetoothDevice.PHY_LE_1M;
        if (m.equals("2m") || m.equals("2")) return BluetoothDevice.PHY_LE_2M;
        if (m.equals("coded") || m.equals("3")) return 3;
        return -1;
    }

    private String phyName(int p) {
        if (p == BluetoothDevice.PHY_LE_1M) return "1M";
        if (p == BluetoothDevice.PHY_LE_2M) return "2M";
        if (p == 3) return "Coded";
        return "0x" + Integer.toHexString(p);
    }

    @SuppressLint("MissingPermission")
    public String phyAt(String addr, String txStr, String rxStr) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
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

    /** 读实际 PHY：优先公开的 BluetoothGatt.getConnectionPhy()，再退回 BluetoothDevice.getPhy() 反射。 */
    @SuppressLint("MissingPermission")
    public String phyState(String addr) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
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
            java.lang.reflect.Method m = BluetoothDevice.class.getDeclaredMethod("getPhy");
            m.setAccessible(true);
            int p = (Integer) m.invoke(g.getDevice());
            return "当前 PHY: " + phyName(p & 0xFF) + "（raw=0x" + Integer.toHexString(p) + "）";
        } catch (Throwable ignored) {
        }
        // 3) 拿不到就给出请求值，别报假
        return "系统不暴露实际 PHY（Android " + Build.VERSION.RELEASE + " 上两个入口都不可用）；"
            + "最近一次请求值可从 gatt_phy 的返回确认";
    }

    @SuppressLint("MissingPermission")
    public String rssiAt(String addr) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        beginOp("rssi");
        try {
            if (!g.readRemoteRssi()) return "readRemoteRssi 返回 false";
            if (!opLatch.await(4, TimeUnit.SECONDS)) { endOp("rssi"); return "读 RSSI 超时"; }
        } catch (Throwable e) {
            return "读 RSSI 异常: " + e;
        }
        return lastStatus == 0 ? ("RSSI " + lastRssi + " dBm") : ("失败 status=" + lastStatus);
    }

    @SuppressLint("MissingPermission")
    public String mtuAt(String addr, int want) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        int m = Math.max(23, Math.min(517, want));
        beginOp("mtu");
        try {
            if (!g.requestMtu(m)) return "requestMtu 返回 false";
            if (!opLatch.await(5, TimeUnit.SECONDS)) { endOp("mtu"); return "MTU 协商超时"; }
        } catch (Throwable e) {
            return "MTU 异常: " + e;
        }
        return lastStatus == 0 ? ("MTU 已协商为 " + lastMtu + "（单包可写 " + (lastMtu - 3) + " 字节）")
            : ("失败 status=" + lastStatus);
    }

    /** 按 MTU 自动分包长写，逐包等 GATT 回调。 */
    @SuppressLint("MissingPermission")
    public String writeLongAt(String addr, String svc, String chr, String hexStr) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        BluetoothGattCharacteristic c = find(charsOf(addr), svc, chr);
        if (c == null) return "找不到特征 " + svc + "/" + chr;
        byte[] data = unhex(hexStr);
        if (data == null) return "hex 格式不对（示例：0102ff）";
        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
            && (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) == 0) {
            return "该特征不支持写入（props=" + props(c.getProperties()) + "），换带 W 或 w 的特征";
        }
        int chunk = Math.max(20, (lastMtu <= 0 ? 23 : lastMtu) - 3);
        int sent = 0;
        int packets = 0;
        while (sent < data.length) {
            int n = Math.min(chunk, data.length - sent);
            byte[] part = new byte[n];
            System.arraycopy(data, sent, part, 0, n);
            String err = writeOnce(g, c, part, true);
            if (err != null) return "第 " + (packets + 1) + " 包失败: " + err;
            sent += n;
            packets++;
        }
        return "长写完成：" + data.length + " 字节 / " + packets + " 包（每包 " + chunk + " 字节）";
    }

    @SuppressLint("MissingPermission")
    private String writeOnce(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] data, boolean noResp) {
        beginOp("write");
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int type = noResp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                int r = g.writeCharacteristic(c, data, type);
                if (r != BluetoothGatt.GATT_SUCCESS) return "writeCharacteristic 返回 " + r;
            } else {
                c.setWriteType(noResp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                c.setValue(data);
                if (!g.writeCharacteristic(c)) return "writeCharacteristic 返回 false";
            }
            if (!noResp && !opLatch.await(5, TimeUnit.SECONDS)) return "写超时";
        } catch (Throwable e) {
            return "写异常: " + e;
        }
        return null;
    }

    /** 连续采样 RSSI，返回一串趋势。 */
    @SuppressLint("MissingPermission")
    public String rssiPoll(String addr, int times, int gapMs) {
        ensure(null);
        BluetoothGatt g = gattOf(addr);
        if (g == null) return "没有连接设备，先 ble_connect";
        int n = Math.max(1, Math.min(50, times));
        int gap = Math.max(100, Math.min(3000, gapMs));
        StringBuilder sb = new StringBuilder("RSSI 采样 x").append(n).append("：");
        for (int i = 0; i < n; i++) {
            beginOp("rssi");
            String v;
            try {
                if (!g.readRemoteRssi()) {
                    endOp("rssi");
                    v = "err";
                } else if (!opLatch.await(3, TimeUnit.SECONDS)) {
                    endOp("rssi");
                    v = "timeout";
                } else {
                    v = lastRssi == -999 ? "err" : String.valueOf(lastRssi);
                }
            } catch (Throwable e) {
                endOp("rssi");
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
