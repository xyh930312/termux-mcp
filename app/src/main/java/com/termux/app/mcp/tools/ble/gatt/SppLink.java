package com.termux.app.mcp.tools.ble.gatt;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import com.termux.app.mcp.tools.ble.BleManager;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import java.util.UUID;
import java.util.Locale;
import android.annotation.SuppressLint;

/**
 * 串口通信（SPP）模块：RFCOMM 连接、收发字节、状态查询。
 * 从 BleManager 按职责拆出，持有 mgr 引用访问蓝牙适配器与工具方法。
 */
public final class SppLink {
    private final BleManager mgr;
    public SppLink(BleManager mgr) { this.mgr = mgr; }


    private BluetoothSocket sppSock;
    private java.io.InputStream sppIn;
    private java.io.OutputStream sppOut;
    private String sppAddr = "";
    private final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private final Object sppRxLock = new Object();
    private final ByteArrayOutputStream sppRx = new ByteArrayOutputStream();
    private Thread sppReader;
    private volatile boolean sppReading;
    private volatile int sppGen;

    @SuppressLint("MissingPermission")
    public String sppConnect(String addr, String uuidStr) {
        mgr.ensure(null);
        if (mgr.adapter == null) return "没有蓝牙适配器";
        if (!mgr.hasPerms()) return "缺权限：" + mgr.grantedState() + "；先 ble_grant";
        if (addr == null || addr.trim().isEmpty()) return "addr 不能为空";
        sppClose();
        UUID u = SPP_UUID;
        if (uuidStr != null && !uuidStr.trim().isEmpty()) {
            UUID t = mgr.uuid(uuidStr.trim());
            if (t == null) return "UUID 格式不对";
            u = t;
        }
        try {
            BluetoothDevice d = mgr.adapter.getRemoteDevice(addr.trim().toUpperCase(Locale.ROOT));
            BluetoothSocket s = d.createRfcommSocketToServiceRecord(u);
            if (mgr.scanning) mgr.scanStop();
            s.connect();
            sppSock = s;
            sppIn = s.getInputStream();
            sppOut = s.getOutputStream();
            sppAddr = d.getAddress();
            startReader();
            mgr.log("SPP 已连 " + sppAddr);
            return "SPP 已连接 " + sppAddr + "（" + mgr.uuidFull(u) + "）";
        } catch (Throwable e) {
            sppClose();
            return "SPP 连接失败: " + e + "（先 bt_paired 确认已配对，或设备没开串口服务）";
        }
    }

    public String sppSend(String text, boolean isHex) {
        if (sppOut == null) return "SPP 没连接，先 bt_spp_connect";
        byte[] data;
        if (isHex) {
            data = mgr.unhex(text);
            if (data == null) return "mgr.hex 格式不对";
        } else {
            data = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        }
        try {
            sppOut.write(data);
            sppOut.flush();
            mgr.log("SPP 发送 " + data.length + " 字节");
            return "已发送 " + data.length + " 字节";
        } catch (Throwable e) {
            return "发送失败: " + e;
        }
    }

    /** 后台阻塞读线程：把字节收进缓冲，sppRecv 只等条件变量，不再轮询 available()。 */
    private void startReader() {
        final java.io.InputStream in = sppIn;
        final int gen = ++sppGen;
        synchronized (sppRxLock) {
            sppRx.reset();
        }
        sppReading = true;
        Thread t = new Thread(() -> {
            byte[] buf = new byte[512];
            try {
                int n;
                while (gen == sppGen && (n = in.read(buf)) >= 0) {
                    if (n == 0) continue;
                    synchronized (sppRxLock) {
                        int room = 65536 - sppRx.size();
                        if (room > 0) sppRx.write(buf, 0, Math.min(n, room));
                        sppRxLock.notifyAll();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (gen == sppGen) {
                    sppReading = false;
                    synchronized (sppRxLock) {
                        sppRxLock.notifyAll();
                    }
                }
            }
        }, "spp-reader");
        t.setDaemon(true);
        sppReader = t;
        t.start();
    }

    public String sppRecv(int ms) {
        if (sppIn == null) return "SPP 没连接，先 bt_spp_connect";
        long waitMs = Math.max(200, Math.min(30000, ms));
        long deadline = System.currentTimeMillis() + waitMs;
        byte[] all;
        synchronized (sppRxLock) {
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                if (!sppReading && sppRx.size() == 0) break;
                try {
                    sppRxLock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            all = sppRx.toByteArray();
            sppRx.reset();
        }
        if (all.length == 0) {
            return sppReading ? "这段时间没收到数据（" + waitMs + "ms）"
                : "SPP 连接已断开，这段时间没收到数据（" + waitMs + "ms）";
        }
        String ascii = new String(all, StandardCharsets.UTF_8)
            .replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", ".");
        return "收到 " + all.length + " 字节\nhex: " + mgr.hex(all) + "\ntext: " + ascii;
    }

    public String sppClose() {
        boolean had = sppSock != null;
        sppGen++;
        sppReading = false;
        Thread r = sppReader;
        sppReader = null;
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
        if (r != null) {
            r.interrupt();
            try { r.join(200); } catch (Throwable ignored) {}
        }
        sppIn = null;
        sppOut = null;
        sppSock = null;
        synchronized (sppRxLock) {
            sppRx.reset();
            sppRxLock.notifyAll();
        }
        return had ? "SPP 已断开" : "SPP 本来就没连";
    }

    public String sppState() {
        if (sppSock == null) return "SPP: 未连接";
        boolean conn;
        try {
            conn = sppSock.isConnected();
        } catch (Throwable e) {
            conn = false;
        }
        return "SPP: " + (conn ? "已连接 " + sppAddr : "连接已失效 " + sppAddr);
    }
}
