package com.termux.app.mcp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;
import android.util.SparseArray;
import android.webkit.JavascriptInterface;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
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
public final class McpBle {

    private static Context app;
    private static BluetoothAdapter adapter;
    private static BluetoothLeScanner scanner;
    private static BluetoothGatt gatt;
    private static BluetoothDevice device;

    /** 扫码结果 addr -> ScanResult，保序方便页面列表稳定。 */
    private static final LinkedHashMap<String, ScanResult> DEVICES = new LinkedHashMap<>();
    /** 已连接设备的 characteristic： "svc/chr" -> char。 */
    private static final LinkedHashMap<String, BluetoothGattCharacteristic> CHARS = new LinkedHashMap<>();
    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final int LOG_MAX = 120;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Object LOCK = new Object();

    private static volatile String phase = "idle";
    private static volatile String lastError = "";
    private static volatile String lastValue = "";
    private static volatile String lastValueKey = "";
    private static volatile boolean scanning;
    private static volatile int lastRssi = -999;
    private static volatile int lastMtu = 0;
    /** 通知记录：最近 N 条 "特征 = hex @时间"。 */
    private static final ArrayDeque<String> NOTIFY_LOG = new ArrayDeque<>();
    private static final int NOTIFY_MAX = 100;

    private static CountDownLatch connLatch;
    private static CountDownLatch svcLatch;
    private static CountDownLatch opLatch;
    /** 当前正在等待的操作类型：read / write / descriptor / descRead / rssi / mtu。
     *  回调只在类型匹配时生效，避免迟到的旧回调把新一次的等待提前放行。 */
    private static volatile String opKind;
    private static volatile int opSeq;
    private static volatile int lastStatus;
    private static volatile byte[] opValue;

    private McpBle() { }

    // ------------------------------------------------------------ 初始化 / 状态

    private static void ensure(Context c) {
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
    public static void init(Context c) {
        ensure(c);
    }

    private static void log(String s) {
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
    public static String[] perms() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.ACCESS_FINE_LOCATION};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION};
    }

    public static String grantedState() {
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

    private static boolean hasPerms() {
        if (app == null) return false;
        for (String p : perms()) {
            if (app.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    public static String info() {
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

    private static int serviceCount() {
        if (gatt == null) return 0;
        try {
            List<BluetoothGattService> s = gatt.getServices();
            return s == null ? 0 : s.size();
        } catch (Throwable e) {
            return 0;
        }
    }

    // ------------------------------------------------------------ 扫描

    private static final ScanCallback SCAN_CB = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            put(r);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            if (results != null) for (ScanResult r : results) put(r);
        }

        @Override
        public void onScanFailed(int code) {
            lastError = "扫描失败 code=" + code;
            phase = "error";
            log("scanFailed " + code);
        }
    };

    private static void put(ScanResult r) {
        if (r == null || r.getDevice() == null) return;
        synchronized (LOCK) {
            DEVICES.put(r.getDevice().getAddress(), r);
        }
    }

    @SuppressLint("MissingPermission")
    public static String scanStart() {
        ensure(null);
        if (adapter == null) return "这台设备没有 BLE 适配器";
        if (!adapter.isEnabled()) return "蓝牙没开，先打开蓝牙";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (scanner == null) return "拿不到 BLE 扫描器";
        if (scanning) return "已经在扫描";
        synchronized (LOCK) {
            DEVICES.clear();
        }
        try {
            ScanSettings st = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setReportDelay(0)
                .build();
            scanner.startScan(new ArrayList<ScanFilter>(), st, SCAN_CB);
            scanning = true;
            phase = "scanning";
            lastError = "";
            log("开始扫描");
            return "开始扫描";
        } catch (Throwable e) {
            lastError = "扫描起不来: " + e;
            phase = "error";
            return lastError;
        }
    }

    @SuppressLint("MissingPermission")
    public static String scanStop() {
        ensure(null);
        if (!scanning) return "没有在扫描";
        try {
            if (scanner != null) scanner.stopScan(SCAN_CB);
        } catch (Throwable ignored) {
        }
        scanning = false;
        if (phase.equals("scanning")) phase = "idle";
        log("停止扫描");
        return "停止扫描，共发现 " + DEVICES.size() + " 个设备";
    }

    /** 扫描 ms 毫秒后停，返回结果；给 MCP 工具用（阻塞）。 */
    public static String scanBlocking(int ms) {
        String r = scanStart();
        if (!r.startsWith("开始扫描")) return r;
        try {
            Thread.sleep(Math.max(300, Math.min(30000, ms)));
        } catch (InterruptedException ignored) {
        }
        scanStop();
        return devicesText();
    }

    public static String devicesText() {
        ensure(null);
        List<String> lines = new ArrayList<>();
        synchronized (LOCK) {
            for (ScanResult r : DEVICES.values()) {
                BluetoothDevice d = r.getDevice();
                String name = null;
                try {
                    name = d.getName();
                } catch (Throwable ignored) {
                }
                ScanRecord rec = r.getScanRecord();
                String adv = "";
                if (rec != null) {
                    List<ParcelUuid> uuids = rec.getServiceUuids();
                    if (uuids != null && !uuids.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (ParcelUuid u : uuids) sb.append(shortUuid(u.getUuid())).append(' ');
                        adv = sb.toString().trim();
                    }
                }
                lines.add(String.format(Locale.ROOT, "%s  rssi=%d  %s%s",
                    d.getAddress(), r.getRssi(),
                    name == null || name.isEmpty() ? "(无名)" : name,
                    adv.isEmpty() ? "" : "  [" + adv + "]"));
            }
            if (DEVICES.isEmpty()) return "没扫到设备（确认蓝牙已开、附近有 BLE 设备、定位服务已打开）";
        }
        StringBuilder sb = new StringBuilder("共 ").append(lines.size()).append(" 个：\n");
        for (String s : lines) sb.append(s).append('\n');
        return sb.toString().trim();
    }

    // ------------------------------------------------------------ GATT 回调

    private static final BluetoothGattCallback GATT_CB = new BluetoothGattCallback() {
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
    private static CountDownLatch beginOp(String kind) {
        opKind = kind;
        opSeq++;
        opValue = null;
        lastStatus = -1;      // -1 表示本次还没有结果
        opLatch = new CountDownLatch(1);
        return opLatch;
    }

    /** 收尾：只清掉属于自己的类型，防止覆盖后续操作。 */
    private static void endOp(String kind) {
        if (kind.equals(opKind)) opKind = null;
    }

    private static void finishOp(int status, byte[] value, String what, String kind) {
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

    private static void indexChars(BluetoothGatt g) {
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
    public static String connect(String addr) {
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
    public static String disconnect() {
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

    public static String servicesText() {
        return servicesAt("");
    }

    public static String servicesAt(String addr) {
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

    private static String props(int p) {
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
    private static boolean loose(UUID u, String want) {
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

    private static BluetoothGattCharacteristic find(String svc, String chr) {
        return find(CHARS, svc, chr);
    }

    private static BluetoothGattCharacteristic find(Map<String, BluetoothGattCharacteristic> table,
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
    public static String read(String svc, String chr) {
        return readAt("", svc, chr);
    }

    @SuppressLint("MissingPermission")
    public static String readAt(String addr, String svc, String chr) {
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
    public static String write(String svc, String chr, String hexStr, boolean noResp) {
        return writeAt("", svc, chr, hexStr, noResp);
    }

    @SuppressLint("MissingPermission")
    public static String writeAt(String addr, String svc, String chr, String hexStr, boolean noResp) {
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
    public static String notify(String svc, String chr, boolean on) {
        return notifyAt("", svc, chr, on);
    }

    @SuppressLint("MissingPermission")
    public static String notifyAt(String addr, String svc, String chr, boolean on) {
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

    static UUID uuid(String s) {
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

    private static String key(UUID s, UUID c) {
        return (s == null ? "?" : s.toString()) + "/" + (c == null ? "?" : c.toString());
    }

    static String uuidFull(UUID u) {
        return u == null ? "?" : u.toString().toLowerCase(Locale.ROOT);
    }

    /** 标准 base UUID 显示成 16 位短写，其余显示全长。 */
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
    private static final LinkedHashMap<String, String> CLASSIC = new LinkedHashMap<>();
    private static android.content.BroadcastReceiver discRx;
    private static volatile boolean discovering;

    private static void noteNotify(BluetoothGatt g, BluetoothGattCharacteristic ch) {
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
    public static String adapterInfo() {
        ensure(null);
        if (adapter == null) return "这台设备没有蓝牙适配器";
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("name: ").append(adapter.getName()).append('\n');
            sb.append("address: ").append(localAddressText()).append('\n');
            sb.append("enabled: ").append(adapter.isEnabled()).append('\n');
            int mode = adapter.getScanMode();
            String m = mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE ? "可被发现"
                : mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE ? "可被连接" : "不可见";
            sb.append("scanMode: ").append(m).append(" (").append(mode).append(")\n");
            sb.append("state: ").append(adapter.getState()).append('\n');
            java.util.Set<BluetoothDevice> b = adapter.getBondedDevices();
            sb.append("bonded: ").append(b == null ? 0 : b.size()).append('\n');
            sb.append("discovering: ").append(adapter.isDiscovering()).append('\n');
            boolean le = app != null && app.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
            sb.append("ble: ").append(le).append('\n');
            sb.append("permissions: ").append(grantedState());
        } catch (Throwable e) {
            return "读适配器失败: " + e;
        }
        return sb.toString().trim();
    }

    @SuppressLint("MissingPermission")
    public static String paired() {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        java.util.Set<BluetoothDevice> set;
        try {
            set = adapter.getBondedDevices();
        } catch (Throwable e) {
            return "读已配对失败: " + e;
        }
        if (set == null || set.isEmpty()) return "没有已配对设备";
        StringBuilder sb = new StringBuilder("已配对 ").append(set.size()).append(" 个：\n");
        for (BluetoothDevice d : set) {
            String name;
            try {
                name = d.getName();
            } catch (Throwable e) {
                name = null;
            }
            sb.append(d.getAddress()).append("  ")
                .append(name == null || name.isEmpty() ? "(无名)" : name)
                .append("  bond=").append(bondName(d.getBondState()));
            try {
                sb.append("  类型=").append(typeName(d.getType()));
            } catch (Throwable ignored) {
            }
            String c = classText(d);
            if (!c.isEmpty()) sb.append("  ").append(c);
            try {
                if (d.getType() == BluetoothDevice.DEVICE_TYPE_DUAL) {
                    sb.append("  （双模：BLE 连接要用扫描到的 BLE 地址，经典/SPP 才用上面的配对地址）");
                }
            } catch (Throwable ignored) {
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    /** Android 12+ 普通应用拿不到本机蓝牙 MAC（恒返回 02:00:00:00:00:00），先试反射，再如实说明。 */
    private static String localAddressText() {
        try {
            String a = adapter.getAddress();
            if (a != null && !a.startsWith("02:00:00:00:00:00")) return a;
        } catch (Throwable ignored) {
        }
        try {
            java.lang.reflect.Field f = BluetoothAdapter.class.getDeclaredField("mService");
            f.setAccessible(true);
            Object svc = f.get(adapter);
            if (svc != null) {
                Object a = svc.getClass().getMethod("getAddress").invoke(svc);
                if (a instanceof String && !((String) a).startsWith("02:00:00:00:00:00")) return (String) a;
            }
        } catch (Throwable ignored) {
        }
        return "系统隐藏（Android 12+ 普通应用拿不到本机 MAC）";
    }

    private static String bondName(int s) {
        if (s == BluetoothDevice.BOND_BONDED) return "已配对";
        if (s == BluetoothDevice.BOND_BONDING) return "配对中";
        return "未配对";
    }

    private static String typeName(int t) {
        if (t == BluetoothDevice.DEVICE_TYPE_CLASSIC) return "经典";
        if (t == BluetoothDevice.DEVICE_TYPE_LE) return "BLE";
        if (t == BluetoothDevice.DEVICE_TYPE_DUAL) return "双模";
        return "未知";
    }

    /** 设备类别 → 可读描述，耳机/音箱/键鼠这些一眼能看出来。 */
    static String classText(BluetoothDevice d) {
        try {
            BluetoothClass bc = d.getBluetoothClass();
            if (bc == null) return "";
            int dc = bc.getDeviceClass();
            int major = dc & 0x1F00;
            String kind;
            switch (major) {
                case BluetoothClass.Device.Major.AUDIO_VIDEO: kind = "音频"; break;
                case BluetoothClass.Device.Major.COMPUTER: kind = "电脑"; break;
                case BluetoothClass.Device.Major.PHONE: kind = "手机"; break;
                case BluetoothClass.Device.Major.PERIPHERAL: kind = "外设"; break;
                case BluetoothClass.Device.Major.WEARABLE: kind = "穿戴"; break;
                case BluetoothClass.Device.Major.HEALTH: kind = "健康"; break;
                case BluetoothClass.Device.Major.IMAGING: kind = "影像"; break;
                case BluetoothClass.Device.Major.NETWORKING: kind = "网络"; break;
                case BluetoothClass.Device.Major.TOY: kind = "玩具"; break;
                default: kind = "其它";
            }
            String sub;
            switch (dc) {
                case BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES: sub = "头戴耳机"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET: sub = "耳机"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER: sub = "音箱"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE: sub = "免提"; break;
                case BluetoothClass.Device.AUDIO_VIDEO_MICROPHONE: sub = "麦克风"; break;
                case BluetoothClass.Device.PERIPHERAL_KEYBOARD: sub = "键盘"; break;
                case BluetoothClass.Device.PERIPHERAL_POINTING: sub = "鼠标"; break;
                case BluetoothClass.Device.PERIPHERAL_KEYBOARD_POINTING: sub = "键鼠"; break;
                default: sub = "";
            }
            return "class=" + kind + (sub.isEmpty() ? "" : "/" + sub) + "(0x" + Integer.toHexString(dc) + ")";
        } catch (Throwable e) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    public static String bond(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim());
            boolean ok = d.createBond();
            return ok ? "已发起配对 " + d.getAddress() + "，手机上会弹确认框" : "createBond 返回 false";
        } catch (Throwable e) {
            return "配对失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public static String unbond(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        if (!adapter.isEnabled()) return "蓝牙没开";
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim());
            java.lang.reflect.Method m = d.getClass().getMethod("removeBond");
            Object r = m.invoke(d);
            return Boolean.TRUE.equals(r) ? "已解除配对 " + d.getAddress() : "removeBond 返回 " + r;
        } catch (Throwable e) {
            return "解除配对失败: " + e;
        }
    }

    /** 经典蓝牙发现：耳机、音箱这类只有 BR/EDR 才有名字和设备类别。 */
    @SuppressLint("MissingPermission")
    public static String classicStart() {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!adapter.isEnabled()) return "蓝牙没开，先打开蓝牙";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (discovering) return "已经在发现中";
        try {
            synchronized (LOCK) {
                CLASSIC.clear();
            }
            if (discRx == null) {
                discRx = new android.content.BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        try {
                            String act = i.getAction();
                            if (BluetoothDevice.ACTION_FOUND.equals(act)) {
                                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                                short rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, (short) -999);
                                if (d != null) recordClassic(d, rssi);
                            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(act)) {
                                discovering = false;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                };
            }
            android.content.IntentFilter f = new android.content.IntentFilter();
            f.addAction(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            try {
                app.registerReceiver(discRx, f);
            } catch (Throwable ignored) {
            }
            boolean ok = adapter.startDiscovery();
            if (!ok) return "startDiscovery 返回 false（可能正在发现中）";
            discovering = true;
            log("开始经典蓝牙发现");
            return "开始经典蓝牙发现，约 12 秒后自动结束；用 bt_discover_cancel 提前停";
        } catch (Throwable e) {
            return "启动失败: " + e;
        }
    }

    private static void recordClassic(BluetoothDevice d, int rssi) {
        String name;
        try {
            name = d.getName();
        } catch (Throwable e) {
            name = null;
        }
        String line = (name == null || name.isEmpty() ? "(无名)" : name) + "|rssi=" + rssi
            + "|" + typeName(d.getType()) + "|" + classText(d);
        synchronized (LOCK) {
            CLASSIC.put(d.getAddress(), line);
        }
    }

    @SuppressLint("MissingPermission")
    public static String classicStop() {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        try {
            adapter.cancelDiscovery();
        } catch (Throwable ignored) {
        }
        discovering = false;
        try {
            if (discRx != null && app != null) app.unregisterReceiver(discRx);
        } catch (Throwable ignored) {
        }
        StringBuilder sb = new StringBuilder();
        synchronized (LOCK) {
            sb.append("经典蓝牙共 ").append(CLASSIC.size()).append(" 个：\n");
            for (Map.Entry<String, String> e : CLASSIC.entrySet()) {
                sb.append(e.getKey()).append("  ").append(e.getValue()).append('\n');
            }
        }
        return sb.toString().trim();
    }

    public static String classicText() {
        synchronized (LOCK) {
            if (CLASSIC.isEmpty()) return "还没有经典蓝牙结果（先 bt_discover）";
            StringBuilder sb = new StringBuilder("经典蓝牙共 ").append(CLASSIC.size()).append(" 个：\n");
            for (Map.Entry<String, String> e : CLASSIC.entrySet()) {
                sb.append(e.getKey()).append("  ").append(e.getValue()).append('\n');
            }
            return sb.toString().trim();
        }
    }

    @SuppressLint("MissingPermission")
    public static String profiles() {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        StringBuilder sb = new StringBuilder();
        int[] ps = {BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.GATT,
            BluetoothProfile.GATT_SERVER, 4 /* HID_HOST，隐藏常量 */};
        String[] names = {"A2DP(音频播放)", "HFP(通话)", "GATT(BLE)", "GATT 服务端", "HID(键鼠)"};
        for (int i = 0; i < ps.length; i++) {
            try {
                int st = adapter.getProfileConnectionState(ps[i]);
                sb.append(names[i]).append(": ").append(profileState(st)).append('\n');
            } catch (Throwable e) {
                sb.append(names[i]).append(": (读不到)\n");
            }
        }
        return sb.toString().trim();
    }

    private static String profileState(int s) {
        if (s == BluetoothProfile.STATE_CONNECTED) return "已连接";
        if (s == BluetoothProfile.STATE_CONNECTING) return "连接中";
        if (s == BluetoothProfile.STATE_DISCONNECTING) return "断开中";
        return "未连接";
    }

    @SuppressLint("MissingPermission")
    public static String classOf(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim());
            String name;
            try {
                name = d.getName();
            } catch (Throwable e) {
                name = null;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("addr: ").append(d.getAddress()).append('\n');
            sb.append("name: ").append(name == null ? "(无名)" : name).append('\n');
            sb.append("type: ").append(typeName(d.getType())).append('\n');
            sb.append("bond: ").append(bondName(d.getBondState())).append('\n');
            String c = classText(d);
            sb.append("class: ").append(c.isEmpty() ? "(无)" : c);
            return sb.toString();
        } catch (Throwable e) {
            return "读取失败: " + e;
        }
    }

    // ------------------------------------------------------------ 扩展：广播原始数据 / 信标

    private static String advText(ScanRecord rec, String indent) {
        if (rec == null) return indent + "无广播数据";
        StringBuilder sb = new StringBuilder();
        byte[] raw = rec.getBytes();
        if (raw != null) sb.append(indent).append("raw: ").append(hex(raw)).append('\n');
        SparseArray<byte[]> man = rec.getManufacturerSpecificData();
        if (man != null) {
            for (int i = 0; i < man.size(); i++) {
                int id = man.keyAt(i);
                byte[] v = man.valueAt(i);
                sb.append(indent).append("厂商 0x").append(String.format(Locale.ROOT, "%04X", id))
                    .append(": ").append(hex(v));
                if (id == 0x004C && v != null && v.length >= 23 && (v[0] & 0xFF) == 0x02 && (v[1] & 0xFF) == 0x15) {
                    sb.append("  (iBeacon)");
                }
                sb.append('\n');
            }
        }
        Map<ParcelUuid, byte[]> sd = rec.getServiceData();
        if (sd != null) {
            for (Map.Entry<ParcelUuid, byte[]> e : sd.entrySet()) {
                sb.append(indent).append("服务数据 ").append(shortUuid(e.getKey().getUuid()))
                    .append(": ").append(hex(e.getValue())).append('\n');
            }
        }
        List<ParcelUuid> uuids = rec.getServiceUuids();
        if (uuids != null && !uuids.isEmpty()) {
            sb.append(indent).append("服务 UUID: ");
            for (ParcelUuid u : uuids) sb.append(uuidFull(u.getUuid())).append(' ');
            sb.append('\n');
        }
        if (rec.getDeviceName() != null) sb.append(indent).append("广播名: ").append(rec.getDeviceName()).append('\n');
        if (rec.getTxPowerLevel() != Integer.MIN_VALUE)
            sb.append(indent).append("发射功率: ").append(rec.getTxPowerLevel()).append(" dBm\n");
        return sb.toString();
    }

    public static String adv(String addr) {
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

    private static final ScanCallback WATCH_CB = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            put(r);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            if (results != null) for (ScanResult r : results) put(r);
        }
    };
    private static volatile boolean watching;

    @SuppressLint("MissingPermission")
    public static String watch(boolean on) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!adapter.isEnabled()) return "蓝牙没开";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (scanner == null) return "拿不到 BLE 扫描器";
        if (on) {
            if (watching) return "已经在收集广播";
            try {
                ScanSettings st = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0)
                    .build();
                scanner.startScan(new ArrayList<ScanFilter>(), st, WATCH_CB);
                watching = true;
                log("开始收集广播");
                return "开始持续收集广播，用 ble_adv_stop 停并取结果";
            } catch (Throwable e) {
                return "启动失败: " + e;
            }
        }
        try {
            if (scanner != null) scanner.stopScan(WATCH_CB);
        } catch (Throwable ignored) {
        }
        watching = false;
        return "已停止收集，缓存 " + DEVICES.size() + " 个";
    }

    /** 解析缓存里的 iBeacon / Eddystone。 */
    public static String beacons() {
        ensure(null);
        List<String> out = new ArrayList<>();
        synchronized (LOCK) {
            for (ScanResult r : DEVICES.values()) {
                ScanRecord rec = r.getScanRecord();
                if (rec == null) continue;
                String addr = r.getDevice().getAddress();
                SparseArray<byte[]> man = rec.getManufacturerSpecificData();
                if (man != null && man.size() > 0) {
                    for (int i = 0; i < man.size(); i++) {
                        int id = man.keyAt(i);
                        byte[] v = man.valueAt(i);
                        if (id != 0x004C || v == null || v.length < 23) continue;
                        if ((v[0] & 0xFF) != 0x02 || (v[1] & 0xFF) != 0x15) continue;
                        StringBuilder u = new StringBuilder();
                        for (int k = 2; k < 18; k++) {
                            u.append(String.format(Locale.ROOT, "%02x", v[k] & 0xFF));
                            if (k == 5 || k == 7 || k == 9) u.append('-');
                        }
                        int major = ((v[18] & 0xFF) << 8) | (v[19] & 0xFF);
                        int minor = ((v[20] & 0xFF) << 8) | (v[21] & 0xFF);
                        int tx = v[22];
                        out.add(String.format(Locale.ROOT, "iBeacon %s  UUID=%s major=%d minor=%d tx=%ddBm rssi=%d",
                            addr, u, major, minor, tx, r.getRssi()));
                    }
                }
                Map<ParcelUuid, byte[]> sd = rec.getServiceData();
                if (sd != null) {
                    byte[] v = sd.get(ParcelUuid.fromString("0000feaa-0000-1000-8000-00805f9b34fb"));
                    if (v != null && v.length > 2) {
                        int t = v[0] & 0xFF;
                        if (t == 0x10 && v.length >= 18) {
                            StringBuilder ns = new StringBuilder();
                            for (int k = 2; k < 12; k++) ns.append(String.format(Locale.ROOT, "%02x", v[k] & 0xFF));
                            StringBuilder ins = new StringBuilder();
                            for (int k = 12; k < 18; k++) ins.append(String.format(Locale.ROOT, "%02x", v[k] & 0xFF));
                            out.add(String.format(Locale.ROOT, "Eddystone-UID %s  ns=%s inst=%s rssi=%d",
                                addr, ns, ins, r.getRssi()));
                        } else if (t == 0x20) {
                            out.add(String.format(Locale.ROOT, "Eddystone-URL %s  data=%s rssi=%d",
                                addr, hex(v), r.getRssi()));
                        } else if (t == 0x30) {
                            out.add(String.format(Locale.ROOT, "Eddystone-TLM %s  data=%s rssi=%d",
                                addr, hex(v), r.getRssi()));
                        }
                    }
                }
            }
        }
        if (out.isEmpty()) return "缓存里没有 iBeacon / Eddystone（先 ble_scan 或 ble_adv_watch）";
        StringBuilder sb = new StringBuilder("共 ").append(out.size()).append(" 个信标：\n");
        for (String s : out) sb.append(s).append('\n');
        return sb.toString().trim();
    }

    /** 带过滤的扫描：按服务 UUID / 名字 / RSSI 下限。 */
    @SuppressLint("MissingPermission")
    public static String scanFiltered(int ms, String serviceUuid, String name, int minRssi) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (scanner == null) return "拿不到 BLE 扫描器";
        if (scanning) scanStop();
        List<ScanFilter> filters = new ArrayList<>();
        ScanFilter.Builder fb = new ScanFilter.Builder();
        boolean any = false;
        if (serviceUuid != null && !serviceUuid.trim().isEmpty()) {
            UUID u = uuid(serviceUuid);
            if (u != null) {
                fb.setServiceUuid(new ParcelUuid(u));
                any = true;
            }
        }
        if (name != null && !name.trim().isEmpty()) {
            fb.setDeviceName(name.trim());
            any = true;
        }
        if (any) filters.add(fb.build());
        synchronized (LOCK) {
            DEVICES.clear();
        }
        try {
            ScanSettings st = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
            scanner.startScan(filters, st, SCAN_CB);
            scanning = true;
            Thread.sleep(Math.max(500, Math.min(30000, ms)));
        } catch (Throwable e) {
            lastError = "过滤扫描失败: " + e;
        } finally {
            try {
                if (scanner != null) scanner.stopScan(SCAN_CB);
            } catch (Throwable ignored) {
            }
            scanning = false;
        }
        if (minRssi > -900) {
            synchronized (LOCK) {
                Iterator<Map.Entry<String, ScanResult>> it = DEVICES.entrySet().iterator();
                while (it.hasNext()) {
                    if (it.next().getValue().getRssi() < minRssi) it.remove();
                }
            }
        }
        return devicesText();
    }

    // ------------------------------------------------------------ 扩展：连接后的附加操作

    @SuppressLint("MissingPermission")
    public static String rssi() {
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
    public static String mtu(int want) {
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

    private static BluetoothGattDescriptor findDesc(String svc, String chr, String desc) {
        return findDesc("", svc, chr, desc);
    }

    private static BluetoothGattDescriptor findDesc(String addr, String svc, String chr, String desc) {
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
    public static String descRead(String svc, String chr, String desc) {
        return descReadAt("", svc, chr, desc);
    }

    public static String descReadAt(String addr, String svc, String chr, String desc) {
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
    public static String descWrite(String svc, String chr, String desc, String hexStr) {
        return descWriteAt("", svc, chr, desc, hexStr);
    }

    public static String descWriteAt(String addr, String svc, String chr, String desc, String hexStr) {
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

    public static String notifyLog(boolean clear) {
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
    public static String refresh() {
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

    private static final LinkedHashMap<String, BluetoothGatt> EXTRA = new LinkedHashMap<>();
    private static final LinkedHashMap<String, LinkedHashMap<String, BluetoothGattCharacteristic>> EXTRA_CHARS =
        new LinkedHashMap<>();

    private static BluetoothGatt gattOf(String addr) {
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

    private static LinkedHashMap<String, BluetoothGattCharacteristic> charsOf(String addr) {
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
    public static String multiConnect(String addr) {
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

    public static String multiList() {
        ensure(null);
        StringBuilder sb = new StringBuilder();
        sb.append("主连接: ").append(gatt != null && device != null ? device.getAddress() : "(无)").append('\n');
        sb.append("副连接: ").append(EXTRA.size()).append(" 条");
        for (String a : EXTRA.keySet()) sb.append("\n  ").append(a);
        return sb.toString();
    }

    @SuppressLint("MissingPermission")
    public static String multiDisconnect(String addr) {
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

    private static String descPerm(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattDescriptor.PERMISSION_READ) != 0) sb.append('R');
        if ((p & BluetoothGattDescriptor.PERMISSION_WRITE) != 0) sb.append('W');
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // ------------------------------------------------ 连接调优

    @SuppressLint("MissingPermission")
    public static String priorityAt(String addr, String mode) {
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

    private static int phyOf(String s) {
        String m = s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty() || m.equals("auto") || m.equals("0")) return BluetoothDevice.PHY_LE_1M;
        if (m.equals("1m") || m.equals("1")) return BluetoothDevice.PHY_LE_1M;
        if (m.equals("2m") || m.equals("2")) return BluetoothDevice.PHY_LE_2M;
        if (m.equals("coded") || m.equals("3")) return 3;
        return -1;
    }

    private static String phyName(int p) {
        if (p == BluetoothDevice.PHY_LE_1M) return "1M";
        if (p == BluetoothDevice.PHY_LE_2M) return "2M";
        if (p == 3) return "Coded";
        return "0x" + Integer.toHexString(p);
    }

    @SuppressLint("MissingPermission")
    public static String phyAt(String addr, String txStr, String rxStr) {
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
    public static String phyState(String addr) {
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
        } catch (Throwable e) {
        }
        // 3) 拿不到就给出请求值，别报假
        return "系统不暴露实际 PHY（Android " + Build.VERSION.RELEASE + " 上两个入口都不可用）；"
            + "最近一次请求值可从 gatt_phy 的返回确认";
    }

    @SuppressLint("MissingPermission")
    public static String rssiAt(String addr) {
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
    public static String mtuAt(String addr, int want) {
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
    public static String writeLongAt(String addr, String svc, String chr, String hexStr) {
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
    private static String writeOnce(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] data, boolean noResp) {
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
    public static String rssiPoll(String addr, int times, int gapMs) {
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

    /** 扫描参数可调（低延迟 / 均衡 / 低功耗），可只盯一个地址。 */
    @SuppressLint("MissingPermission")
    public static String scanEx(String mode, int ms, String onlyAddr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!adapter.isEnabled()) return "蓝牙没开";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (scanner == null) return "拿不到 BLE 扫描器";
        if (scanning) scanStop();
        if (watching) watch(false);
        int m;
        String mm = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (mm.equals("balanced") || mm.equals("1")) m = ScanSettings.SCAN_MODE_BALANCED;
        else if (mm.equals("low_power") || mm.equals("low") || mm.equals("2")) m = ScanSettings.SCAN_MODE_LOW_POWER;
        else m = ScanSettings.SCAN_MODE_LOW_LATENCY;
        synchronized (LOCK) {
            DEVICES.clear();
        }
        try {
            ScanSettings st = new ScanSettings.Builder().setScanMode(m).setReportDelay(0).build();
            scanner.startScan(new ArrayList<ScanFilter>(), st, SCAN_CB);
            scanning = true;
            Thread.sleep(Math.max(500, Math.min(60000, ms)));
        } catch (Throwable e) {
            lastError = "扫描失败: " + e;
        } finally {
            try {
                if (scanner != null) scanner.stopScan(SCAN_CB);
            } catch (Throwable ignored) {
            }
            scanning = false;
        }
        String want = onlyAddr == null ? "" : onlyAddr.trim().toUpperCase(Locale.ROOT);
        if (!want.isEmpty()) {
            synchronized (LOCK) {
                ScanResult r = DEVICES.get(want);
                if (r == null) return "这次扫描没看到 " + want + "（共 " + DEVICES.size() + " 个）";
                return r.getDevice().getAddress() + "  rssi=" + r.getRssi() + "\n" + advText(r.getScanRecord(), "");
            }
        }
        return devicesText();
    }

    // ------------------------------------------------ 经典蓝牙：SDP

    private static volatile BroadcastReceiver sdpRx;
    private static volatile List<ParcelUuid> sdpUuids;
    private static volatile CountDownLatch sdpLatch;

    /** 走 SDP 拿经典服务 UUID（不只是缓存里的）。 */
    @SuppressLint("MissingPermission")
    public static String sdp(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        BluetoothDevice d;
        try {
            d = adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
        } catch (Throwable e) {
            return "地址不对: " + e;
        }
        sdpUuids = null;
        sdpLatch = new CountDownLatch(1);
        if (sdpRx == null) {
            sdpRx = new BroadcastReceiver() {
                @Override
                @SuppressWarnings("unchecked")
                public void onReceive(Context c, Intent i) {
                    try {
                        ParcelUuid[] us = (ParcelUuid[]) i.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID);
                        if (us != null) {
                            List<ParcelUuid> list = new ArrayList<>();
                            for (ParcelUuid p : us) list.add(p);
                            sdpUuids = list;
                        }
                    } catch (Throwable ignored) {
                    }
                    if (sdpLatch != null) sdpLatch.countDown();
                }
            };
            try {
                IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_UUID);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(sdpRx, f, Context.RECEIVER_EXPORTED);
                } else {
                    app.registerReceiver(sdpRx, f);
                }
            } catch (Throwable e) {
                return "注册 SDP 接收器失败: " + e;
            }
        }
        boolean started = d.fetchUuidsWithSdp();
        if (!started) {
            ParcelUuid[] cached = d.getUuids();
            if (cached == null || cached.length == 0) return "fetchUuidsWithSdp 未能启动，且没有缓存 UUID";
            StringBuilder sb = new StringBuilder("SDP 未启动，返回缓存 ").append(cached.length).append(" 个：");
            for (ParcelUuid p : cached) sb.append("\n  ").append(sdpName(p.getUuid()));
            return sb.toString();
        }
        try {
            if (!sdpLatch.await(8, TimeUnit.SECONDS)) return "SDP 超时（8s 没回）";
        } catch (InterruptedException ignored) {
        }
        List<ParcelUuid> us = sdpUuids;
        if (us == null || us.isEmpty()) return "SDP 回来了，但这台设备没有暴露服务（或已配对缓存为空）";
        StringBuilder sb = new StringBuilder("SDP 共 ").append(us.size()).append(" 个服务：");
        for (ParcelUuid p : us) sb.append("\n  ").append(sdpName(p.getUuid()));
        return sb.toString();
    }

    private static String sdpName(UUID u) {
        String s = uuidFull(u);
        String known = sppKnown(u);
        return known == null ? s : s + "  (" + known + ")";
    }

    /** 常见经典 UUID 的中文备注。 */
    private static String sppKnown(UUID u) {
        String s = u.toString().toUpperCase(Locale.ROOT);
        if (s.startsWith("00001101")) return "SPP 串口";
        if (s.startsWith("0000110B")) return "A2DP 音频接收";
        if (s.startsWith("0000110A")) return "A2DP 音频源";
        if (s.startsWith("0000111E")) return "HFP 免提";
        if (s.startsWith("00001108")) return "耳机";
        if (s.startsWith("00001124") || s.startsWith("0000112F")) return "HID";
        if (s.startsWith("00001105")) return "对象推送 OPP";
        if (s.startsWith("00001106")) return "文件传输 FTP";
        if (s.startsWith("0000112D")) return "SIM 访问";
        if (s.startsWith("00001801")) return "GATT 服务变更";
        return null;
    }

    // ------------------------------------------------ 经典蓝牙：SPP 串口

    private static BluetoothSocket sppSock;
    private static java.io.InputStream sppIn;
    private static java.io.OutputStream sppOut;
    private static String sppAddr = "";
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");

    @SuppressLint("MissingPermission")
    public static String sppConnect(String addr, String uuidStr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        sppClose();
        UUID u = SPP_UUID;
        if (uuidStr != null && !uuidStr.trim().isEmpty()) {
            UUID t = uuid(uuidStr.trim());
            if (t == null) return "UUID 格式不对";
            u = t;
        }
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            BluetoothSocket s = d.createRfcommSocketToServiceRecord(u);
            if (scanning) scanStop();
            s.connect();
            sppSock = s;
            sppIn = s.getInputStream();
            sppOut = s.getOutputStream();
            sppAddr = d.getAddress();
            log("SPP 已连 " + sppAddr);
            return "SPP 已连接 " + sppAddr + "（" + uuidFull(u) + "）";
        } catch (Throwable e) {
            sppClose();
            return "SPP 连接失败: " + e + "（先 bt_paired 确认已配对，或设备没开串口服务）";
        }
    }

    public static String sppSend(String text, boolean isHex) {
        if (sppOut == null) return "SPP 没连接，先 bt_spp_connect";
        byte[] data;
        if (isHex) {
            data = unhex(text);
            if (data == null) return "hex 格式不对";
        } else {
            data = text == null ? new byte[0] : text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        try {
            sppOut.write(data);
            sppOut.flush();
            log("SPP 发送 " + data.length + " 字节");
            return "已发送 " + data.length + " 字节";
        } catch (Throwable e) {
            return "发送失败: " + e;
        }
    }

    public static String sppRecv(int ms) {
        if (sppIn == null) return "SPP 没连接，先 bt_spp_connect";
        long end = System.currentTimeMillis() + Math.max(200, Math.min(30000, ms));
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try {
            while (System.currentTimeMillis() < end) {
                int avail = sppIn.available();
                if (avail > 0) {
                    byte[] buf = new byte[Math.min(avail, 512)];
                    int n = sppIn.read(buf);
                    if (n > 0) bos.write(buf, 0, n);
                } else {
                    Thread.sleep(60);
                }
            }
        } catch (Throwable e) {
            return "收数据异常: " + e;
        }
        byte[] all = bos.toByteArray();
        if (all.length == 0) return "这段时间没收到数据（" + ms + "ms）";
        String ascii = new String(all, java.nio.charset.StandardCharsets.UTF_8)
            .replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", ".");
        return "收到 " + all.length + " 字节\nhex: " + hex(all) + "\ntext: " + ascii;
    }

    public static String sppClose() {
        boolean had = sppSock != null;
        try {
            if (sppIn != null) sppIn.close();
        } catch (Throwable ignored) {
        }
        try {
            if (sppOut != null) sppOut.close();
        } catch (Throwable ignored) {
        }
        try {
            if (sppSock != null) sppSock.close();
        } catch (Throwable ignored) {
        }
        sppIn = null;
        sppOut = null;
        sppSock = null;
        return had ? "SPP 已断开" : "SPP 本来就没连";
    }

    public static String sppState() {
        if (sppSock == null) return "SPP: 未连接";
        boolean conn;
        try {
            conn = sppSock.isConnected();
        } catch (Throwable e) {
            conn = false;
        }
        return "SPP: " + (conn ? "已连接 " + sppAddr : "连接已失效 " + sppAddr);
    }

    // ------------------------------------------------ 配对码 / 取消配对

    @SuppressLint("MissingPermission")
    public static String pinSet(String addr, String pin) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (pin == null || pin.trim().isEmpty()) return "pin 不能为空";
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            boolean ok = d.setPin(pin.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String warn = Build.VERSION.SDK_INT >= 33 ? "\n注意：setPin 在 API 33 起被标记废弃，多数新系统已忽略，改用 bt_bond 走系统弹窗更稳" : "";
            return (ok ? "已提交配对码 " + pin : "setPin 返回 false") + warn;
        } catch (Throwable e) {
            return "设置配对码失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public static String pairConfirm(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            boolean ok = d.setPairingConfirmation(true);
            return ok ? "已自动确认配对（SSP）" : "setPairingConfirmation 返回 false";
        } catch (Throwable e) {
            String m = String.valueOf(e);
            if (m.contains("SecurityException") || m.contains("BLUETOOTH_CONNECT")) {
                return "自动确认失败：缺 BLUETOOTH_CONNECT 运行时权限，先 ble_grant 并在手机弹窗点允许";
            }
            return "自动确认失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public static String cancelBond(String addr) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        try {
            BluetoothDevice d = adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            Object r = d.getClass().getMethod("cancelBondProcess").invoke(d);
            return Boolean.TRUE.equals(r) ? "已取消配对流程" : "cancelBondProcess 返回 false";
        } catch (Throwable e) {
            return "取消配对失败（隐藏 API）: " + e.getClass().getSimpleName();
        }
    }

    // ------------------------------------------------ 外设：广播

    private static android.bluetooth.le.BluetoothLeAdvertiser advertiser;
    private static volatile boolean advertising;
    private static String advInfo = "";

    private static final android.bluetooth.le.AdvertiseCallback ADV_CB =
        new android.bluetooth.le.AdvertiseCallback() {
            @Override
            public void onStartSuccess(android.bluetooth.le.AdvertiseSettings s) {
                advertising = true;
                advInfo = "广播已启动";
                log("外设广播已启动");
            }

            @Override
            public void onStartFailure(int code) {
                advertising = false;
                advInfo = "广播启动失败 code=" + code
                    + (code == ADVERTISE_FAILED_DATA_TOO_LARGE ? "（数据太长，去掉设备名或少加服务 UUID）"
                    : code == ADVERTISE_FAILED_FEATURE_UNSUPPORTED ? "（这台手机不支持外设广播）" : "");
                log(advInfo);
            }
        };

    @SuppressLint("MissingPermission")
    public static String advStart(String name, String svcUuid, String manufHex, String mode,
                                  boolean connectable, int timeoutSec) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!adapter.isEnabled()) return "蓝牙没开";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        if (!adapter.isMultipleAdvertisementSupported()) return "这台手机不支持 BLE 外设广播";
        if (advertising) advStop();
        advertiser = adapter.getBluetoothLeAdvertiser();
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
                UUID u = uuid(svcUuid.trim());
                if (u == null) return "服务 UUID 格式不对";
                db.addServiceUuid(new ParcelUuid(u));
            }
            if (manufHex != null && !manufHex.trim().isEmpty()) {
                byte[] v = unhex(manufHex.replace(" ", ""));
                if (v == null) return "manufHex 格式不对（示例：4c000215...）";
                db.addManufacturerData(0x004C, v);
            }
            advertiser.startAdvertising(settings, db.build(), ADV_CB);
            advertising = true;
            advInfo = "广播请求已发出";
            return "开始外设广播（可连接=" + connectable + "，超时=" + (timeoutSec <= 0 ? "不限" : timeoutSec + "s")
                + "），用 bt_adv_state 看结果";
        } catch (Throwable e) {
            return "启动广播异常: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public static String advStop() {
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

    public static String advState() {
        return "外设广播: " + (advertising ? "进行中" : "未开") + (advInfo.isEmpty() ? "" : " · " + advInfo);
    }

    // ------------------------------------------------ 外设：GATT server

    private static BluetoothGattServer server;
    private static BluetoothGattService serverSvc;
    private static BluetoothGattCharacteristic serverChr;
    private static final List<BluetoothDevice> serverClients = new ArrayList<>();

    private static final android.bluetooth.BluetoothGattServerCallback SRV_CB =
        new android.bluetooth.BluetoothGattServerCallback() {
            @Override
            @SuppressLint("MissingPermission")
            public void onConnectionStateChange(BluetoothDevice d, int status, int newState) {
                synchronized (LOCK) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        if (!serverClients.contains(d)) serverClients.add(d);
                        log("外设：客户端接入 " + d.getAddress());
                    } else {
                        serverClients.remove(d);
                        log("外设：客户端断开 " + d.getAddress());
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
                synchronized (LOCK) {
                    NOTIFY_LOG.addLast(d.getAddress() + "  (写入服务端) " + shortUuid(ch.getUuid())
                        + " = " + hex(value));
                    while (NOTIFY_LOG.size() > NOTIFY_MAX) NOTIFY_LOG.removeFirst();
                }
                lastValueKey = "server " + shortUuid(ch.getUuid());
                lastValue = hex(value);
                log("外设：收到写入 " + hex(value));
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
    public static String serverOpen(String svcUuid, String chrUuid) {
        ensure(null);
        if (adapter == null) return "没有蓝牙适配器";
        if (!adapter.isEnabled()) return "蓝牙没开";
        if (!hasPerms()) return "缺权限：" + grantedState() + "；先 ble_grant";
        serverClose();
        UUID su = uuid(svcUuid == null || svcUuid.trim().isEmpty()
            ? "0000fff0-0000-1000-8000-00805f9b34fb" : svcUuid.trim());
        UUID cu = uuid(chrUuid == null || chrUuid.trim().isEmpty()
            ? "0000fff1-0000-1000-8000-00805f9b34fb" : chrUuid.trim());
        if (su == null || cu == null) return "UUID 格式不对";
        try {
            BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm == null) return "拿不到 BluetoothManager";
            server = bm.openGattServer(app, SRV_CB);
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
            return "GATT 服务端已开：服务 " + shortUuid(su) + " 特征 " + shortUuid(cu)
                + "，用 bt_server_notify 推送";
        } catch (Throwable e) {
            return "开服务端失败: " + e;
        }
    }

    @SuppressLint("MissingPermission")
    public static String serverNotify(String hexStr) {
        if (server == null || serverChr == null) return "服务端没开，先 bt_server_open";
        byte[] data = unhex(hexStr);
        if (data == null) return "hex 格式不对";
        int n = 0;
        synchronized (LOCK) {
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
    public static String serverClose() {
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
        synchronized (LOCK) {
            serverClients.clear();
        }
        return "GATT 服务端已关";
    }

    public static String serverState() {
        if (server == null) return "GATT 服务端: 未开";
        int n;
        synchronized (LOCK) {
            n = serverClients.size();
        }
        return "GATT 服务端: 已开" + (serverSvc == null ? "" : " · 服务 " + shortUuid(serverSvc.getUuid())
            + " · 特征 " + shortUuid(serverChr.getUuid())) + " · 客户端 " + n + " 个";
    }

    // ------------------------------------------------------------ 页面桥

    /** 暴露给 WebView 的 window.ble.*，全部异步丢 WORKER，页面轮询 state() 拿结果。 */

    private static String lastCmd = "";

    private static String pairedJson() {
        ensure(null);
        StringBuilder sb = new StringBuilder();
        if (adapter == null) return "";
        try {
            java.util.Set<BluetoothDevice> set = adapter.getBondedDevices();
            if (set == null) return "";
            boolean first = true;
            for (BluetoothDevice d : set) {
                if (!first) sb.append(',');
                first = false;
                String nm = "";
                try {
                    nm = d.getName() == null ? "" : d.getName();
                } catch (Throwable ignored) {
                }
                String cls = "";
                try {
                    cls = classText(d);
                } catch (Throwable ignored) {
                }
                sb.append("{\"addr\":\"").append(esc(d.getAddress()))
                    .append("\",\"name\":\"").append(esc(nm))
                    .append("\",\"bond\":").append(d.getBondState())
                    .append(",\"class\":\"").append(esc(cls)).append("\"}");
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private static String notifyJson() {
        StringBuilder sb = new StringBuilder();
        synchronized (LOCK) {
            int skip = Math.max(0, NOTIFY_LOG.size() - 30);
            int i = 0;
            boolean first = true;
            for (String s : NOTIFY_LOG) {
                if (i++ < skip) continue;
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(esc(s)).append('"');
            }
        }
        return sb.toString();
    }

    private static String classicSummary() {
        synchronized (LOCK) {
            if (CLASSIC.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String v : CLASSIC.values()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(v);
            }
            return sb.toString();
        }
    }

    /** 页面通用命令口：{"op":"...","args":{...}}，直接映射到同一批原生能力。 */
    static String cmd(String json) {
        String op = "";
        org.json.JSONObject a = new org.json.JSONObject();
        try {
            org.json.JSONObject o = new org.json.JSONObject(json == null ? "{}" : json);
            op = o.optString("op", "");
            org.json.JSONObject aa = o.optJSONObject("args");
            if (aa != null) a = aa;
        } catch (Throwable e) {
            return "参数不是合法 JSON: " + e.getMessage();
        }
        String r;
        try {
            r = exec(op, a);
        } catch (Throwable e) {
            r = "执行异常: " + e;
        }
        lastCmd = op + " → " + (r == null ? "" : r);
        log("cmd " + lastCmd);
        return r == null ? "" : r;
    }

    private static String s(org.json.JSONObject a, String k) {
        return a.optString(k, "");
    }

    private static int n(org.json.JSONObject a, String k, int def) {
        return a.optInt(k, def);
    }

    private static boolean b(org.json.JSONObject a, String k, boolean def) {
        return a.optBoolean(k, def);
    }

    private static String exec(String op, org.json.JSONObject a) {
        switch (op) {
            case "scan": return scanStart();
            case "scanStop": return scanStop();
            case "scanEx": return scanEx(s(a, "mode"), n(a, "ms", 6000), s(a, "addr"));
            case "scanFilter": return scanFiltered(n(a, "ms", 5000), s(a, "service"), s(a, "name"), n(a, "min_rssi", -999));
            case "watch": return watch(true);
            case "watchStop": return watch(false);
            case "beacons": return beacons();
            case "adv": return adv(s(a, "addr"));
            case "connect": return connect(s(a, "addr"));
            case "disconnect": return disconnect();
            case "services": return servicesAt(s(a, "addr"));
            case "read": return readAt(s(a, "addr"), s(a, "service"), s(a, "char"));
            case "write": return writeAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "hex"), b(a, "no_resp", false));
            case "writeLong": return writeLongAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "hex"));
            case "notify": return notifyAt(s(a, "addr"), s(a, "service"), s(a, "char"), b(a, "on", true));
            case "descRead": return descReadAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "desc"));
            case "descWrite": return descWriteAt(s(a, "addr"), s(a, "service"), s(a, "char"), s(a, "desc"), s(a, "hex"));
            case "rssi": return rssiAt(s(a, "addr"));
            case "rssiPoll": return rssiPoll(s(a, "addr"), n(a, "times", 10), n(a, "gap_ms", 500));
            case "mtu": return mtuAt(s(a, "addr"), n(a, "mtu", 247));
            case "priority": return priorityAt(s(a, "addr"), s(a, "mode"));
            case "phy": return phyAt(s(a, "addr"), s(a, "tx"), s(a, "rx"));
            case "phyState": return phyState(s(a, "addr"));
            case "refresh": return refresh();
            case "notifyLog": return notifyLog(b(a, "clear", false));
            case "multi": {
                String act = s(a, "action");
                if ("connect".equals(act)) return multiConnect(s(a, "addr"));
                if ("disconnect".equals(act)) return multiDisconnect(s(a, "addr"));
                return multiList();
            }
            case "adapter": return adapterInfo();
            case "paired": return paired();
            case "class": return classOf(s(a, "addr"));
            case "profiles": return profiles();
            case "discover": return classicStart();
            case "discoverStop": return classicStop();
            case "bond": return bond(s(a, "addr"));
            case "unbond": return unbond(s(a, "addr"));
            case "bondCancel": return cancelBond(s(a, "addr"));
            case "pin": return pinSet(s(a, "addr"), s(a, "pin"));
            case "pairConfirm": return pairConfirm(s(a, "addr"));
            case "sdp": return sdp(s(a, "addr"));
            case "sppConnect": return sppConnect(s(a, "addr"), s(a, "uuid"));
            case "sppSend": return sppSend(s(a, "data"), b(a, "hex", false));
            case "sppRecv": return sppRecv(n(a, "ms", 2000));
            case "sppClose": return sppClose();
            case "sppState": return sppState();
            case "advStart": return advStart(s(a, "name"), s(a, "svc_uuid"), s(a, "manuf_hex"),
                s(a, "mode"), b(a, "connectable", true), n(a, "timeout", 0));
            case "advStop": return advStop();
            case "advState": return advState();
            case "serverOpen": return serverOpen(s(a, "svc_uuid"), s(a, "chr_uuid"));
            case "serverNotify": return serverNotify(s(a, "hex"));
            case "serverClose": return serverClose();
            case "serverState": return serverState();
            case "info": return info();
            case "status": return info();
            case "devices": return devicesText();
            case "perm": return grantedState();
            case "grant": return com.termux.app.mcp.McpWeb.grant(app, perms());
            case "logClear": {
                synchronized (LOCK) {
                    LOG.clear();
                }
                return "日志已清";
            }
            default: return "未知命令: " + op;
        }
    }

    public static final class Js {
        @JavascriptInterface
        public String cmd(String json) {
            return McpBle.cmd(json);
        }

        @JavascriptInterface
        public String copy(final String text) {
            try {
                final android.content.Context ctx = app;
                if (ctx == null) return "没有上下文";
                final String t = text == null ? "" : text;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        try {
                            android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("termux-mcp", t));
                            lastError = "";
                        } catch (Throwable e) {
                            lastError = "剪贴板失败: " + e;
                        }
                    }
                });
                return "已复制 " + t.length() + " 字";
            } catch (Throwable e) {
                return "剪贴板失败: " + e;
            }
        }

        @JavascriptInterface
        public String state() {
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"supported\":").append(adapter != null);
            sb.append(",\"enabled\":").append(adapter != null && adapter.isEnabled());
            sb.append(",\"phase\":\"").append(esc(phase)).append('"');
            sb.append(",\"scanning\":").append(scanning);
            sb.append(",\"error\":\"").append(esc(lastError)).append('"');
            sb.append(",\"perm\":\"").append(esc(grantedState())).append('"');
            sb.append(",\"lastValue\":\"").append(esc(lastValueKey.isEmpty() ? "" : lastValueKey + " = " + lastValue)).append('"');
            sb.append(",\"devices\":[");
            synchronized (LOCK) {
                boolean first = true;
                for (ScanResult r : DEVICES.values()) {
                    if (!first) sb.append(',');
                    first = false;
                    String name = null;
                    try {
                        name = r.getDevice().getName();
                    } catch (Throwable ignored) {
                    }
                    String adv = "";
                    try {
                        ScanRecord rec = r.getScanRecord();
                        if (rec != null && rec.getServiceUuids() != null) {
                            StringBuilder u = new StringBuilder();
                            for (ParcelUuid p : rec.getServiceUuids()) u.append(shortUuid(p.getUuid())).append(' ');
                            adv = u.toString().trim();
                        }
                    } catch (Throwable ignored) {
                    }
                    sb.append("{\"addr\":\"").append(esc(r.getDevice().getAddress()))
                        .append("\",\"name\":\"").append(esc(name == null ? "" : name))
                        .append("\",\"rssi\":").append(r.getRssi())
                        .append(",\"adv\":\"").append(esc(adv)).append("\"}");
                }
            }
            sb.append("],\"services\":[");
            if (gatt != null) {
                try {
                    List<BluetoothGattService> ss = gatt.getServices();
                    if (ss != null) {
                        boolean f1 = true;
                        for (BluetoothGattService s : ss) {
                            if (!f1) sb.append(',');
                            f1 = false;
                            sb.append("{\"uuid\":\"").append(shortUuid(s.getUuid()))
                                .append("\",\"full\":\"").append(uuidFull(s.getUuid()))
                                .append("\",\"chars\":[");
                            boolean f2 = true;
                            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                                if (!f2) sb.append(',');
                                f2 = false;
                                sb.append("{\"uuid\":\"").append(shortUuid(c.getUuid()))
                                    .append("\",\"full\":\"").append(uuidFull(c.getUuid()))
                                    .append("\",\"props\":\"").append(props(c.getProperties())).append("\",\"descs\":[");
                                boolean f3 = true;
                                try {
                                    List<BluetoothGattDescriptor> ds = c.getDescriptors();
                                    if (ds != null) {
                                        for (BluetoothGattDescriptor d : ds) {
                                            if (!f3) sb.append(',');
                                            f3 = false;
                                            sb.append("{\"uuid\":\"").append(shortUuid(d.getUuid()))
                                                .append("\",\"full\":\"").append(uuidFull(d.getUuid()))
                                                .append("\",\"perm\":\"").append(descPerm(d.getPermissions()))
                                                .append("\"}");
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                sb.append("]}");
                            }
                            sb.append("]}");
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            sb.append("],\"log\":[");
            synchronized (LOCK) {
                boolean first = true;
                int skip = Math.max(0, LOG.size() - 40);
                int i = 0;
                for (String s : LOG) {
                    if (i++ < skip) continue;
                    if (!first) sb.append(',');
                    first = false;
                    sb.append('"').append(esc(s)).append('"');
                }
            }
            sb.append("],\"device\":\"").append(esc(device == null ? "" : device.getAddress())).append('"');
            sb.append(",\"paired\":[").append(pairedJson()).append(']');
            sb.append(",\"notify\":[").append(notifyJson()).append(']');
            sb.append(",\"classic\":\"").append(esc(classicSummary())).append('"');
            sb.append(",\"spp\":\"").append(esc(sppState())).append('"');
            sb.append(",\"adv\":\"").append(esc(advState())).append('"');
            sb.append(",\"srv\":\"").append(esc(serverState())).append('"');
            sb.append(",\"watching\":").append(watching);
            sb.append(",\"cmdResult\":\"").append(esc(lastCmd)).append('"');
            sb.append(",\"rssi\":").append(lastRssi);
            sb.append(",\"mtu\":").append(lastMtu);
            sb.append('}');
            return sb.toString();
        }

        @JavascriptInterface
        public void scanStart() {
            WORKER.execute(McpBle::scanStart);
        }

        @JavascriptInterface
        public void scanStop() {
            WORKER.execute(McpBle::scanStop);
        }

        @JavascriptInterface
        public void connect(final String addr) {
            WORKER.execute(() -> McpBle.connect(addr));
        }

        @JavascriptInterface
        public void disconnectDev() {
            WORKER.execute(McpBle::disconnect);
        }

        @JavascriptInterface
        public void read(final String svc, final String chr) {
            WORKER.execute(() -> McpBle.read(svc, chr));
        }

        @JavascriptInterface
        public void write(final String svc, final String chr, final String hexStr, final boolean noResp) {
            WORKER.execute(() -> McpBle.write(svc, chr, hexStr, noResp));
        }

        @JavascriptInterface
        public void notify(final String svc, final String chr, final boolean on) {
            WORKER.execute(() -> McpBle.notify(svc, chr, on));
        }

        @JavascriptInterface
        public void clearLog() {
            synchronized (LOCK) {
                LOG.clear();
            }
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "").replace("\t", " ");
    }
}
