package com.termux.app.mcp.tools.adb;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

/** ADB 帧协议与 USB 连接：CNXN/AUTH 握手、帧收发、流打开与 shell。 */
final class AdbProtocol {
    static final int A_CNXN = 0x4e584e43;
    static final int A_AUTH = 0x48545541;
    static final int A_OPEN = 0x4e45504f;
    static final int A_OKAY = 0x59414b4f;
    static final int A_CLSE = 0x45534c43;
    static final int A_WRTE = 0x45545257;
    static final int A_VERSION = 0x01000001;
    static final int MAXDATA = 4096;
    static final int AUTH_TOKEN = 1, AUTH_SIG = 2, AUTH_PUB = 3;
    private final String ACTION_PERM = "com.termux.mcp.ADB_PERM";

    private final AdbKeyManager keys;
    private Context app;
    private UsbManager um;
    UsbDevice dev;
    UsbDeviceConnection conn;
    UsbEndpoint epIn, epOut;
    int ifaceId = -1;
    private int nextId = 1;
    String deviceInfo = "";
    private int lastLid = -1, lastRid = -1;

    AdbProtocol(AdbKeyManager keys) { this.keys = keys; }

    static String safe(String s) { return s == null ? "" : s; }
    static McpToolSpec.McpError err(int code, String msg) {
        return new McpToolSpec.McpError(code, msg);
    }
    static McpToolSpec.McpError err(int code, String msg, String kind) {
        return new McpToolSpec.McpError(code, msg, kind);
    }
    static byte[] le32(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array();
    }
    static String md5hex(byte[] d) { return AdbKeyManager.md5hex(d); }

    void ensure(Context c) {
        if (c != null) {
            app = c.getApplicationContext();
            keys.setApp(app);
        }
        if (um == null && app != null) um = (UsbManager) app.getSystemService(Context.USB_SERVICE);
    }


    static final class Frame {
        int cmd, a0, a1;
        byte[] data = new byte[0];
    }

    private void send(int cmd, int a0, int a1, byte[] data) throws McpToolSpec.McpError {
        if (conn == null || epOut == null) throw err(-32001, "还没连上，先 adb_connect", "not_connected");
        int len = data == null ? 0 : data.length;
        ByteBuffer b = ByteBuffer.allocate(24 + len).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(cmd);
        b.putInt(a0);
        b.putInt(a1);
        b.putInt(len);
        b.putInt(crc32(data));
        b.putInt(cmd ^ 0xFFFFFFFF);
        if (len > 0) b.put(data);
        byte[] raw = b.array();
        int off = 0;
        while (off < raw.length) {
            // 整帧一次 bulkTransfer：不要按 MAXDATA 把 24 字节帧头和 payload 劈开，
            // 帧边界与 USB 传输边界错位曾在 43MB 传输中稳定损坏单块 4KB。
            int n = raw.length - off;
            int w = conn.bulkTransfer(epOut, Arrays.copyOfRange(raw, off, off + n), n, 8000);
            if (w <= 0) throw err(-32001, "USB 写失败 rc=" + w + "（设备可能被拔出或接口未 claim）");
            off += w;
        }
    }

    private byte[] readExact(int n, int timeoutMs) throws McpToolSpec.McpError {
        byte[] out = new byte[n];
        int got = 0;
        long deadline = System.currentTimeMillis() + Math.max(500, timeoutMs);
        while (got < n) {
            int left = (int) (deadline - System.currentTimeMillis());
            if (left <= 0) throw err(-32001, "读超时（已收 " + got + "/" + n + " 字节）", "timeout");
            int want = Math.min(MAXDATA, n - got);
            byte[] buf = new byte[want];
            int r = conn.bulkTransfer(epIn, buf, want, left);
            if (r <= 0) continue;
            System.arraycopy(buf, 0, out, got, r);
            got += r;
        }
        return out;
    }

    private Frame readFrame(int timeoutMs) throws McpToolSpec.McpError {
        byte[] h = readExact(24, timeoutMs);
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = b.getInt(), a0 = b.getInt(), a1 = b.getInt(), len = b.getInt();
        int crc = b.getInt(), magic = b.getInt();
        if (magic != (cmd ^ 0xFFFFFFFF)) throw err(-32001, "帧头损坏（magic 不匹配）");
        if (len < 0 || len > (1 << 20)) throw err(-32001, "帧长度异常: " + len);
        Frame f = new Frame();
        f.cmd = cmd;
        f.a0 = a0;
        f.a1 = a1;
        if (len > 0) f.data = readExact(len, timeoutMs);
        return f;
    }

    private int crc32(byte[] d) {
        if (d == null || d.length == 0) return 0;
        CRC32 c = new CRC32();
        c.update(d, 0, d.length);
        return (int) c.getValue();
    }

    // ------------------------------------------------------------ 密钥


    String connect(int deviceId, int timeoutMs)
        throws McpToolSpec.McpError {
        if (um == null) throw err(-32001, "拿不到 UsbManager", "unsupported");
        UsbDevice target = null;
        UsbInterface targetIf = null;
        // 第一轮按 device_id 精确匹配；失败则第二轮忽略 id。
        // USB 每次重新枚举 device_id 都会变（1002 → 1003），
        // 只认 id 就会出现「线插着、权限也有，却报没找到设备」。
        for (int pass = 0; pass < 2 && target == null; pass++) {
            for (UsbDevice d : um.getDeviceList().values()) {
                if (pass == 0 && deviceId >= 0 && d.getDeviceId() != deviceId) continue;
                for (int i = 0; i < d.getInterfaceCount(); i++) {
                    UsbInterface itf = d.getInterface(i);
                    if (itf.getInterfaceClass() == 255 && itf.getInterfaceSubclass() == 66
                        && itf.getInterfaceProtocol() == 1) {
                        target = d;
                        targetIf = itf;
                        break;
                    }
                }
                if (target != null) break;
            }
        }
        if (target == null) {
            throw err(-32004, "没找到 ADB 接口的设备。对方需要：开启 USB 调试 + 把 USB 模式从“仅充电”改成“传输文件”，"
                + "改完会多出 class=255/sub=66/proto=1 的接口");
        }
        if (!um.hasPermission(target)) {
            String why = requestPermission(target, timeoutMs);
            if (why != null) throw err(-32003, why);
        }
        closeQuiet();
        UsbDeviceConnection nc = um.openDevice(target);
        if (nc == null) throw err(-32001, "openDevice 返回 null", "not_connected");
        if (!nc.claimInterface(targetIf, true)) {
            nc.close();
            throw err(-32001, "claim ADB 接口失败（可能被系统 adbd 占用）");
        }
        epIn = null;
        epOut = null;
        for (int j = 0; j < targetIf.getEndpointCount(); j++) {
            UsbEndpoint ep = targetIf.getEndpoint(j);
            if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (ep.getDirection() == UsbConstants.USB_DIR_IN) epIn = ep;
            else epOut = ep;
        }
        if (epIn == null || epOut == null) {
            nc.close();
            throw err(-32001, "ADB 接口缺少 bulk 端点");
        }
        dev = target;
        conn = nc;
        ifaceId = targetIf.getId();
        try {
            deviceInfo = handshake(timeoutMs);
        } catch (McpToolSpec.McpError e) {
            closeQuiet();
            throw e;
        }
        return Json.obj("connected", true,
            "device_id", target.getDeviceId(),
            "vendor", safe(target.getManufacturerName()),
            "product", safe(target.getProductName()),
            "interface", ifaceId,
            "transport", firstField(deviceInfo));
    }


    private String firstField(String info) {
        String[] parts = info.split(";");
        return parts.length > 0 ? parts[0] : info;
    }


    private String handshake(int timeoutMs) throws McpToolSpec.McpError {
        send(A_CNXN, A_VERSION, MAXDATA,
            "host::features=cmd,shell_v2,stat_v2,ls_v2\0".getBytes(StandardCharsets.UTF_8));
        int tokens = 0;
        long deadline = System.currentTimeMillis() + Math.max(5000, timeoutMs);
        keys.trace("== connect start deadline=" + timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            Frame f;
            try {
                f = readFrame((int) Math.max(500, deadline - System.currentTimeMillis()));
            } catch (McpToolSpec.McpError e) {
                keys.trace("read timeout: " + e.getMessage());
                break;
            }
            keys.trace("recv cmd=0x" + Integer.toHexString(f.cmd) + " a0=" + f.a0
                + " len=" + (f.data == null ? -1 : f.data.length));
            if (f.cmd == A_CNXN) {
                keys.trace("== CNXN ok");
                return new String(f.data, StandardCharsets.UTF_8);
            }
            if (f.cmd == A_AUTH && f.a0 == AUTH_TOKEN) {
                tokens++;
                if (tokens == 1) {
                    byte[] sig = keys.signToken(f.data);
                    keys.trace("send SIG tokenLen=" + f.data.length + " token=" + keys.hex(f.data, 32)
                        + " sigLen=" + sig.length);
                    send(A_AUTH, AUTH_SIG, 0, sig);
                    // 标准流程是设备验签失败后重发 token，我们顺势给公钥。
                    // 但部分 ROM 收到签名后既不认也不重发，直接静默——那就等 2.5 秒主动补公钥。
                    try {
                        Frame g = readFrame(2500);
                        keys.trace("recv after SIG cmd=0x" + Integer.toHexString(g.cmd) + " a0=" + g.a0);
                        if (g.cmd == A_CNXN) {
                            keys.trace("== CNXN ok after SIG");
                            return new String(g.data, StandardCharsets.UTF_8);
                        }
                        if (g.cmd == A_AUTH && g.a0 == AUTH_TOKEN) {
                            keys.trace("send PUB (device asked again)");
                            send(A_AUTH, AUTH_PUB, 0, keys.pubkeyPayload());
                        }
                    } catch (McpToolSpec.McpError silent) {
                        keys.trace("SIG silent 2.5s -> force PUB");
                        send(A_AUTH, AUTH_PUB, 0, keys.pubkeyPayload());
                    }
                } else {
                    keys.trace("send PUB");
                    send(A_AUTH, AUTH_PUB, 0, keys.pubkeyPayload());
                }
            }
        }
        keys.trace("== handshake end without CNXN");
        throw err(-32001, "握手超时：对方没回应。检查是否开了 USB 调试，或手机上是否有未确认的授权弹窗", "timeout");
    }


    private String requestPermission(UsbDevice d, int timeoutMs) {
        try {
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(app, 0,
                new Intent(ACTION_PERM).setPackage(app.getPackageName()), flags);
            um.requestPermission(d, pi);
        } catch (Throwable e) {
            return "发起 USB 权限申请失败: " + e;
        }
        long end = System.currentTimeMillis() + Math.max(5000, timeoutMs);
        while (System.currentTimeMillis() < end) {
            if (um.hasPermission(d)) return null;
            if (!um.getDeviceList().containsKey(d.getDeviceName())) return "设备已拔出";
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
                break;
            }
        }
        return "USB 权限未授予：请在手机弹窗上点“允许”";
    }


    synchronized String close() {
        closeQuiet();
        return Json.obj("closed", true);
    }

    private void closeQuiet() {
        try {
            if (conn != null) {
                if (ifaceId >= 0 && dev != null) {
                    for (int i = 0; i < dev.getInterfaceCount(); i++) {
                        if (dev.getInterface(i).getId() == ifaceId) {
                            conn.releaseInterface(dev.getInterface(i));
                        }
                    }
                }
                conn.close();
            }
        } catch (Throwable ignored) {
        }
        conn = null;
        epIn = null;
        epOut = null;
        dev = null;
        ifaceId = -1;
        deviceInfo = "";
    }

    public String status() {
        return Json.obj("connected", conn != null,
            "device", dev == null ? "" : safe(dev.getProductName()),
            "interface", ifaceId,
            "info", deviceInfo);
    }

    // ------------------------------------------------------------ 流

    final class Stream {
        final int lid;
        int rid = -1;
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        Stream(int lid) {
            this.lid = lid;
        }

        void awaitOkay(int timeoutMs) throws McpToolSpec.McpError {

            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                Frame f = readFrame((int) (deadline - System.currentTimeMillis()));
                if (f.cmd == A_OKAY) {
                    // OKAY 的 a1 是本端流 id；不校验会把 vout/vxin 的确认当成本流的
                    if (f.a1 != lid) continue;
                    rid = f.a0;
                    return;
                }
                if (f.cmd == A_WRTE) {
                    buf.write(f.data, 0, f.data.length);
                    send(A_OKAY, lid, f.a0, new byte[0]);
                } else if (f.cmd == A_CLSE) {
                    if (f.a1 == lid) throw err(-32001, "流被对方关闭");
                }
            }
            throw err(-32001, "等 OKAY 超时", "timeout");
        }

        void write(byte[] data, int timeoutMs) throws McpToolSpec.McpError {
            int off = 0;
            while (off < data.length) {
                // MAXDATA 是本端“能接收”的上限，不是“能发送”的上限。
                // 按它切分会把一帧 sync DATA(8+4096) 劈成 4096+8，
                // 设备端跨 WRTE 拼接时会在块内吞掉几个字节（实测固定 3 字节）。
                int n = data.length - off;
                send(A_WRTE, lid, rid, Arrays.copyOfRange(data, off, off + n));
                off += n;
                long deadline = System.currentTimeMillis() + timeoutMs;
                boolean acked = false;
                while (!acked && System.currentTimeMillis() < deadline) {
                    Frame f = readFrame((int) (deadline - System.currentTimeMillis()));
                    if (f.cmd == A_OKAY) {
                        // 必须确认是本流：sync 旁边还有 vout/vxin 两条流，
                        // 它们的 OKAY 混进来会让我们提前推进，设备端窗口溢出丢帧。
                        if (f.a1 == lid) acked = true;
                        continue;
                    }
                    else if (f.cmd == A_WRTE) {
                        if (f.a1 == lid) {
                            buf.write(f.data, 0, f.data.length);
                            send(A_OKAY, lid, f.a0, new byte[0]);
                        } else {
                            send(A_OKAY, f.a1, f.a0, new byte[0]);
                        }
                    } else if (f.cmd == A_CLSE && f.a1 == lid) {
                        throw err(-32001, "流被对方关闭");
                    }
                }
                if (!acked) throw err(-32001, "写流等待 OKAY 超时", "timeout");
            }
        }

        String peekText() {
            byte[] b = buf.toByteArray();
            return new String(b, StandardCharsets.UTF_8).trim();
        }

        byte[] read(int n, int timeoutMs) throws McpToolSpec.McpError {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (buf.size() < n && System.currentTimeMillis() < deadline) {
                Frame f = readFrame((int) (deadline - System.currentTimeMillis()));
                if (f.cmd == A_WRTE) {
                    if (f.a1 == lid) {
                        buf.write(f.data, 0, f.data.length);
                        send(A_OKAY, lid, f.a0, new byte[0]);
                    } else {
                        send(A_OKAY, f.a1, f.a0, new byte[0]);
                    }
                } else if (f.cmd == A_CLSE && f.a1 == lid) {
                    break;
                }
            }
            byte[] all = buf.toByteArray();
            if (all.length < n) throw err(-32001, "流数据不足 " + all.length + "/" + n);
            byte[] out = Arrays.copyOfRange(all, 0, n);
            buf.reset();
            buf.write(all, n, all.length - n);
            return out;
        }
    }

    private void reap() {
        if (lastRid >= 0) {
            try {
                send(A_CLSE, lastLid, lastRid, new byte[0]);
            } catch (Throwable ignored) {
            }
            lastLid = -1;
            lastRid = -1;
        }
    }

    Stream openStream(String service, int timeoutMs) throws McpToolSpec.McpError {
        reap();
        int lid = nextId++;
        send(A_OPEN, lid, 0, (service + "\0").getBytes(StandardCharsets.UTF_8));
        Stream s = new Stream(lid);
        s.awaitOkay(timeoutMs);
        lastLid = lid;
        lastRid = s.rid;
        return s;
    }

    // ------------------------------------------------------------ shell

    synchronized String shell(String cmd, int timeoutMs) throws McpToolSpec.McpError {
        if (conn == null) throw err(-32001, "还没连上，先 adb_connect", "not_connected");
        reap();
        int lid = nextId++;
        String payload = cmd.startsWith("shell:") ? cmd : "shell:" + cmd;
        send(A_OPEN, lid, 0, (payload + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + Math.max(1000, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            Frame f = readFrame((int) (deadline - System.currentTimeMillis()));
            if (f.cmd == A_WRTE) {
                if (f.a1 == lid) {
                    out.write(f.data, 0, f.data.length);
                    send(A_OKAY, lid, f.a0, new byte[0]);
                } else {
                    send(A_OKAY, f.a1, f.a0, new byte[0]);
                }
            } else if (f.cmd == A_CLSE) {
                if (f.a1 == lid) {
                    send(A_CLSE, lid, f.a0, new byte[0]);
                    lastLid = -1;
                    lastRid = -1;
                    break;
                }
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------ sync

}
