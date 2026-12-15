package com.termux.app.mcp;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.util.Base64;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

/**
 * ADB over USB：手机当 USB Host，手搓 ADB 传输协议去控制另一台开了 USB 调试的设备。
 *
 * 不依赖 adb 二进制、不依赖 root、不依赖网络。协议要点：
 *  - 帧 = cmd | arg0 | arg1 | data_length | crc32 | magic(取反)，全小端
 *  - arg0 = 本端 local id，arg1 = 对端 id
 *  - 鉴权：设备发 AUTH TOKEN → 本端回签名；不被接受则回公钥，设备弹窗确认一次
 */
public final class McpAdb {

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static final int A_VERSION = 0x01000001;
    private static final int MAXDATA = 4096;
    private static final int AUTH_TOKEN = 1, AUTH_SIG = 2, AUTH_PUB = 3;

    private static final String ACTION_PERM = "com.termux.mcp.ADB_PERM";
    private static final String PREF = "mcp_adb";

    private static Context app;
    private static UsbManager um;
    private static UsbDevice dev;
    private static UsbDeviceConnection conn;
    private static UsbEndpoint epIn, epOut;
    private static int ifaceId = -1;
    private static int nextId = 1;
    private static String deviceInfo = "";
    private static KeyPair keyPair;

    private McpAdb() {
    }

    private static McpToolSpec.McpError err(int code, String msg) {
        return new McpToolSpec.McpError(code, msg);
    }

    /** 带语义分类的同款，kind 取值见 {@link McpToolSpec.McpError#kindOrDefault()}。 */
    private static McpToolSpec.McpError err(int code, String msg, String kind) {
        return new McpToolSpec.McpError(code, msg, kind);
    }

    private static void ensure(Context c) {
        if (c != null) app = c.getApplicationContext();
        if (um == null && app != null) um = (UsbManager) app.getSystemService(Context.USB_SERVICE);
    }

    // ------------------------------------------------------------ 帧收发

    private static final class Frame {
        int cmd, a0, a1;
        byte[] data = new byte[0];
    }

    private static void send(int cmd, int a0, int a1, byte[] data) throws McpToolSpec.McpError {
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

    private static byte[] readExact(int n, int timeoutMs) throws McpToolSpec.McpError {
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

    private static Frame readFrame(int timeoutMs) throws McpToolSpec.McpError {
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

    private static int crc32(byte[] d) {
        if (d == null || d.length == 0) return 0;
        CRC32 c = new CRC32();
        c.update(d, 0, d.length);
        return (int) c.getValue();
    }

    // ------------------------------------------------------------ 密钥

    private static void trace(String s) {
        try {
            java.io.FileOutputStream o = new java.io.FileOutputStream(
                new java.io.File(app.getFilesDir(), "adb_auth.log"), true);
            o.write((System.currentTimeMillis() + " " + s + "\n").getBytes(StandardCharsets.UTF_8));
            o.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 复用 Termux 自己的 ~/.android/adbkey。
     * 这把 key 躺在文件里，重装 app 也不会变；而 SharedPreferences 里的 key 会随
     * 数据清除/uid 变化丢失，一旦换 key，设备那边存的旧公钥就永远对不上，
     * 表现就是「勾了始终允许、每次插线还弹窗」。
     */
    private static KeyPair loadTermuxAdbKey() {
        try {
            java.io.File f = new java.io.File(app.getFilesDir(), "home/.android/adbkey");
            if (!f.canRead()) { trace("adbkey not readable: " + f); return null; }
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            String pem = new String(bo.toByteArray(), StandardCharsets.US_ASCII);
            String b64 = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            byte[] der = Base64.decode(b64, Base64.DEFAULT);
            java.security.PrivateKey pk = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(der));
            java.security.interfaces.RSAPrivateCrtKey crt = (java.security.interfaces.RSAPrivateCrtKey) pk;
            java.security.PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(
                new java.security.spec.RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
            trace("adbkey loaded bits=" + crt.getModulus().bitLength());
            return new KeyPair(pub, pk);
        } catch (Throwable e) {
            trace("adbkey load fail: " + e);
            return null;
        }
    }

    /** 把新生成的 key 写回 ~/.android/adbkey，让这个文件成为唯一真相，不依赖装不装 adb。 */
    private static void writeAdbKey(KeyPair kp) {
        try {
            java.io.File dir = new java.io.File(app.getFilesDir(), "home/.android");
            if (!dir.exists() && !dir.mkdirs()) { trace("adbkey dir mkdir fail"); return; }
            String b64 = Base64.encodeToString(kp.getPrivate().getEncoded(), Base64.NO_WRAP);
            StringBuilder sb = new StringBuilder("-----BEGIN PRIVATE KEY-----\n");
            for (int i = 0; i < b64.length(); i += 64) {
                sb.append(b64, i, Math.min(i + 64, b64.length())).append('\n');
            }
            sb.append("-----END PRIVATE KEY-----\n");
            java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, "adbkey"));
            o.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
            o.close();
            trace("adbkey written to file");
        } catch (Throwable e) {
            trace("adbkey write fail: " + e);
        }
    }

    private static KeyPair keyPair() throws McpToolSpec.McpError {
        if (keyPair != null) return keyPair;
        try {
            KeyPair fromKeyFile = loadTermuxAdbKey();
            if (fromKeyFile != null) { keyPair = fromKeyFile; return keyPair; }
            SharedPreferences sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String saved = sp.getString("priv", null);
            if (saved != null) {
                byte[] der = Base64.decode(saved, Base64.NO_WRAP);
                java.security.PrivateKey pk = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(der));
                String savedPub = sp.getString("pub", null);
                if (savedPub != null) {
                    byte[] pder = Base64.decode(savedPub, Base64.NO_WRAP);
                    java.security.PublicKey pub = KeyFactory.getInstance("RSA")
                        .generatePublic(new java.security.spec.X509EncodedKeySpec(pder));
                    keyPair = new KeyPair(pub, pk);
                    return keyPair;
                }
            }
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair kp = g.generateKeyPair();
            writeAdbKey(kp);
            sp.edit()
                .putString("priv", Base64.encodeToString(kp.getPrivate().getEncoded(), Base64.NO_WRAP))
                .putString("pub", Base64.encodeToString(kp.getPublic().getEncoded(), Base64.NO_WRAP))
                .apply();
            keyPair = kp;
            return kp;
        } catch (Throwable e) {
            throw err(-32001, "生成 ADB 密钥失败: " + e);
        }
    }

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) sb.append(String.format("%02x", b[i]));
        return sb.toString();
    }

    /**
     * 手写 PKCS#1 v1.5 签名，直接用 modPow 算。
     * 不走 Signature 提供者，是为了排除不同 provider 在填充/编码上的差异：
     * 设备只要有一个字节对不上，就会把签名判废、重新要公钥，表现就是反复弹窗。
     */
    private static byte[] signToken(byte[] token) throws McpToolSpec.McpError {
        try {
            java.security.interfaces.RSAPrivateCrtKey k =
                (java.security.interfaces.RSAPrivateCrtKey) keyPair().getPrivate();
            int kLen = (k.getModulus().bitLength() + 7) / 8;
            boolean sha256 = token != null && token.length == 32;
            byte[] prefix = sha256
                ? new byte[]{0x30, 0x31, 0x30, 0x0d, 0x06, 0x09, 0x60, (byte) 0x86, 0x48, 0x01,
                             0x65, 0x03, 0x04, 0x02, 0x01, 0x05, 0x00, 0x04, 0x20}
                : new byte[]{0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a,
                             0x05, 0x00, 0x04, 0x14};
            byte[] digest = java.security.MessageDigest.getInstance(sha256 ? "SHA-256" : "SHA-1").digest(token);
            byte[] t = new byte[prefix.length + digest.length];
            System.arraycopy(prefix, 0, t, 0, prefix.length);
            System.arraycopy(digest, 0, t, prefix.length, digest.length);

            byte[] em = new byte[kLen];
            em[0] = 0x00;
            em[1] = 0x01;
            int psLen = kLen - 3 - t.length;
            if (psLen < 8) throw err(-32001, "PKCS1 填充空间不足");
            java.util.Arrays.fill(em, 2, 2 + psLen, (byte) 0xFF);
            em[2 + psLen] = 0x00;
            System.arraycopy(t, 0, em, 3 + psLen, t.length);

            BigInteger m = new BigInteger(1, em);
            BigInteger s = m.modPow(k.getPrivateExponent(), k.getModulus());
            byte[] raw = s.toByteArray();
            byte[] sig = new byte[kLen];
            if (raw.length > kLen) System.arraycopy(raw, raw.length - kLen, sig, 0, kLen);
            else System.arraycopy(raw, 0, sig, kLen - raw.length, raw.length);
            trace("sign alg=" + (sha256 ? "SHA256" : "SHA1") + " kLen=" + kLen
                + " sigHead=" + hex(sig, 12));
            return sig;
        } catch (Throwable e) {
            throw err(-32001, "签名失败: " + e);
        }
    }

    private static byte[] pubkeyPayload() throws McpToolSpec.McpError {
        RSAPublicKey pub = (RSAPublicKey) keyPair().getPublic();
        BigInteger n = pub.getModulus();
        BigInteger e = pub.getPublicExponent();
        int n0inv = n.modInverse(BigInteger.ONE.shiftLeft(32)).negate().intValue();
        ByteBuffer b = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(64);
        b.putInt(n0inv);
        b.put(toLE(n, 256));
        // rr = R^2 mod n，R = 2^(8*256) = 2^2048，所以是 2^4096 mod n。
        // 之前写成 2^512，rr 字段全错，设备存进去的公钥是坏的 -> 验签永远失败 -> 每次插线都弹窗。
        b.put(toLE(BigInteger.ONE.shiftLeft(4096).mod(n), 256));
        b.putInt(e.intValue());
        String s = Base64.encodeToString(b.array(), Base64.NO_WRAP) + " doubao@phone";
        // 把真正发出去的 524 字节打上指纹，和 adbkey / 弹窗上显示的对比，确认是不是同一把
        try {
            byte[] md = java.security.MessageDigest.getInstance("MD5").digest(b.array());
            StringBuilder fp = new StringBuilder();
            for (byte x : md) { if (fp.length() > 0) fp.append(':'); fp.append(String.format("%02X", x)); }
            trace("pubkey fp=" + fp + " md5=" + md5hex(b.array()));
        } catch (Throwable ignored) {
        }
        byte[] raw = (s + "\0").getBytes(StandardCharsets.UTF_8);
        return raw;
    }

    private static byte[] toLE(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        int start = 0;
        while (start < be.length - 1 && be[start] == 0) start++;
        byte[] out = new byte[len];
        int n = be.length - start;
        for (int i = 0; i < n && i < len; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    // ------------------------------------------------------------ 连接

    public static synchronized String connect(Context c, int deviceId, int timeoutMs)
        throws McpToolSpec.McpError {
        ensure(c);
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
        deviceInfo = handshake(timeoutMs);
        return Json.obj("connected", true,
            "device_id", target.getDeviceId(),
            "vendor", safe(target.getManufacturerName()),
            "product", safe(target.getProductName()),
            "interface", ifaceId,
            "transport", firstField(deviceInfo));
    }

    private static String firstField(String info) {
        String[] parts = info.split(";");
        return parts.length > 0 ? parts[0] : info;
    }

    private static String handshake(int timeoutMs) throws McpToolSpec.McpError {
        send(A_CNXN, A_VERSION, MAXDATA,
            "host::features=cmd,shell_v2,stat_v2,ls_v2\0".getBytes(StandardCharsets.UTF_8));
        int tokens = 0;
        long deadline = System.currentTimeMillis() + Math.max(5000, timeoutMs);
        trace("== connect start deadline=" + timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            Frame f;
            try {
                f = readFrame((int) Math.max(500, deadline - System.currentTimeMillis()));
            } catch (McpToolSpec.McpError e) {
                trace("read timeout: " + e.getMessage());
                break;
            }
            trace("recv cmd=0x" + Integer.toHexString(f.cmd) + " a0=" + f.a0
                + " len=" + (f.data == null ? -1 : f.data.length));
            if (f.cmd == A_CNXN) {
                trace("== CNXN ok");
                return new String(f.data, StandardCharsets.UTF_8);
            }
            if (f.cmd == A_AUTH && f.a0 == AUTH_TOKEN) {
                tokens++;
                if (tokens == 1) {
                    byte[] sig = signToken(f.data);
                    trace("send SIG tokenLen=" + f.data.length + " token=" + hex(f.data, 32)
                        + " sigLen=" + sig.length);
                    send(A_AUTH, AUTH_SIG, 0, sig);
                    // 标准流程是设备验签失败后重发 token，我们顺势给公钥。
                    // 但部分 ROM 收到签名后既不认也不重发，直接静默——那就等 2.5 秒主动补公钥。
                    try {
                        Frame g = readFrame(2500);
                        trace("recv after SIG cmd=0x" + Integer.toHexString(g.cmd) + " a0=" + g.a0);
                        if (g.cmd == A_CNXN) {
                            trace("== CNXN ok after SIG");
                            return new String(g.data, StandardCharsets.UTF_8);
                        }
                        if (g.cmd == A_AUTH && g.a0 == AUTH_TOKEN) {
                            trace("send PUB (device asked again)");
                            send(A_AUTH, AUTH_PUB, 0, pubkeyPayload());
                        }
                    } catch (McpToolSpec.McpError silent) {
                        trace("SIG silent 2.5s -> force PUB");
                        send(A_AUTH, AUTH_PUB, 0, pubkeyPayload());
                    }
                } else {
                    trace("send PUB");
                    send(A_AUTH, AUTH_PUB, 0, pubkeyPayload());
                }
            }
        }
        trace("== handshake end without CNXN");
        throw err(-32001, "握手超时：对方没回应。检查是否开了 USB 调试，或手机上是否有未确认的授权弹窗", "timeout");
    }

    private static String requestPermission(UsbDevice d, int timeoutMs) {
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

    public static synchronized String close() {
        closeQuiet();
        return Json.obj("closed", true);
    }

    private static void closeQuiet() {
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

    public static String status() {
        return Json.obj("connected", conn != null,
            "device", dev == null ? "" : safe(dev.getProductName()),
            "interface", ifaceId,
            "info", deviceInfo);
    }

    // ------------------------------------------------------------ 流

    private static final class Stream {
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

    private static int lastLid = -1, lastRid = -1;

    private static void reap() {
        if (lastRid >= 0) {
            try {
                send(A_CLSE, lastLid, lastRid, new byte[0]);
            } catch (Throwable ignored) {
            }
            lastLid = -1;
            lastRid = -1;
        }
    }

    private static Stream openStream(String service, int timeoutMs) throws McpToolSpec.McpError {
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

    public static String shell(String cmd, int timeoutMs) throws McpToolSpec.McpError {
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

    private static String md5hex(byte[] d) {
        try {
            java.security.MessageDigest m = java.security.MessageDigest.getInstance("MD5");
            byte[] r = m.digest(d);
            StringBuilder sb = new StringBuilder(r.length * 2);
            for (byte b : r) sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                               .append(Character.forDigit(b & 0xF, 16));
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    private static byte[] le32(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array();
    }

    public static synchronized String push(String local, String remote, int mode, int timeoutMs)
        throws McpToolSpec.McpError {
        byte[] data = readFile(local);
        Stream s = openStream("sync:", timeoutMs);
        try {
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        byte[] mb = ("," + mode).getBytes(StandardCharsets.US_ASCII);
        req.write("SEND".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(le32(rb.length + mb.length), 0, 4);
        req.write(rb, 0, rb.length);
        req.write(mb, 0, mb.length);
        s.write(req.toByteArray(), timeoutMs);
        // 关键：一个 sync DATA 帧 = 8 字节头 + 数据，必须整体不超过对端 MAXDATA(4096)，
        // 否则 ADB 层会把它劈成两个 WRTE，adbd 跨帧拼接时会吞掉几个字节（实测固定损坏单块）。
        // 所以数据块取 4088 = 4096 - 8，保证每帧恰好一个 WRTE 且不被拆分。
        int CH = MAXDATA - 8;
        for (int off = 0; off < data.length; off += CH) {
            int n = Math.min(CH, data.length - off);
            ByteArrayOutputStream d = new ByteArrayOutputStream();
            d.write("DATA".getBytes(StandardCharsets.US_ASCII), 0, 4);
            d.write(le32(n), 0, 4);
            d.write(data, off, n);
            s.write(d.toByteArray(), timeoutMs);
        }
        ByteArrayOutputStream end = new ByteArrayOutputStream();
        end.write("DONE".getBytes(StandardCharsets.US_ASCII), 0, 4);
        end.write(le32(0), 0, 4);
        s.write(end.toByteArray(), timeoutMs);
        byte[] r = s.read(4, timeoutMs);
        String tag = new String(r, StandardCharsets.US_ASCII);
        if (!"OKAY".equals(tag)) {
            if ("FAIL".equals(tag)) {
                byte[] lenB = s.read(4, timeoutMs);
                int len = ByteBuffer.wrap(lenB).order(ByteOrder.LITTLE_ENDIAN).getInt();
                String msg = len > 0 ? new String(s.read(len, timeoutMs), StandardCharsets.UTF_8) : "";
                throw err(-32001, "推送失败: " + msg);
            }
            throw err(-32001, "推送返回异常: " + tag);
        }
        return Json.obj("ok", true, "bytes", data.length, "md5", md5hex(data), "local", local, "remote", remote);
        } catch (McpToolSpec.McpError e) {
            String extra = s.peekText();
            throw err(-32001, e.getMessage() + (extra.isEmpty() ? "" : " | 设备返回: " + extra));
        }
    }

    public static synchronized String pull(String remote, String local, int timeoutMs)
        throws McpToolSpec.McpError {
        Stream s = openStream("sync:", timeoutMs);
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write("RECV".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(le32(rb.length), 0, 4);
        req.write(rb, 0, rb.length);
        s.write(req.toByteArray(), timeoutMs);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            byte[] h = s.read(8, timeoutMs);
            String magic = new String(h, 0, 4, StandardCharsets.US_ASCII);
            int n = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if ("DATA".equals(magic)) {
                byte[] chunk = s.read(n, timeoutMs);
                out.write(chunk, 0, chunk.length);
            } else if ("DONE".equals(magic)) {
                break;
            } else {
                throw err(-32001, "拉取返回异常: " + magic);
            }
        }
        byte[] all = out.toByteArray();
        if (local != null && !local.isEmpty()) writeFile(local, all);
        return Json.obj("ok", true, "bytes", all.length, "remote", remote, "local", local == null ? "" : local);
    }

    public static synchronized String stat(String remote, int timeoutMs) throws McpToolSpec.McpError {
        Stream s = openStream("sync:", timeoutMs);
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write("STAT".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(le32(rb.length), 0, 4);
        req.write(rb, 0, rb.length);
        s.write(req.toByteArray(), timeoutMs);
        byte[] h = s.read(16, timeoutMs);
        if ("FAIL".equals(new String(h, 0, 4, StandardCharsets.US_ASCII))) {
            int len = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            String msg = len > 0 ? new String(s.read(len, timeoutMs), StandardCharsets.UTF_8) : "";
            throw err(-32001, "STAT 失败: " + msg);
        }
        // 结构：id(4) | mode(4) | size(4) | time(4)
        ByteBuffer b = ByteBuffer.wrap(h, 4, 12).order(ByteOrder.LITTLE_ENDIAN);
        int mode = b.getInt(), size = b.getInt(), mtime = b.getInt();
        return Json.obj("path", remote, "mode", Integer.toOctalString(mode & 07777),
            "size", size, "mtime", mtime, "isdir", (mode & 040000) != 0);
    }

    public static synchronized String ls(String remote, int timeoutMs) throws McpToolSpec.McpError {
        Stream s = openStream("sync:", timeoutMs);
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write("LIST".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(le32(rb.length), 0, 4);
        req.write(rb, 0, rb.length);
        s.write(req.toByteArray(), timeoutMs);
        StringBuilder sb = new StringBuilder();
        while (true) {
            byte[] h = s.read(4, timeoutMs);
            String magic = new String(h, StandardCharsets.US_ASCII);
            if ("DONE".equals(magic)) break;
            if (!"DENT".equals(magic)) throw err(-32001, "目录项异常: " + magic);
            byte[] d = s.read(16, timeoutMs);
            ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
            int mode = b.getInt(), size = b.getInt(), mtime = b.getInt(), nl = b.getInt();
            String name = nl > 0 ? new String(s.read(nl, timeoutMs), StandardCharsets.UTF_8) : "";
            if (sb.length() > 0) sb.append(',');
            sb.append(Json.obj("name", name, "size", size,
                "dir", (mode & 040000) != 0, "mtime", mtime));
        }
        return Json.obj("path", remote, "entries", new Json.Raw("[" + sb + "]"));
    }

    public static synchronized String install(String apkPath, boolean reinstall, int timeoutMs)
        throws McpToolSpec.McpError {
        String remote = "/data/local/tmp/mcp_install.apk";
        push(apkPath, remote, 0644, timeoutMs);
        String out = shell("pm install " + (reinstall ? "-r " : "") + "-t " + remote, timeoutMs);
        shell("rm -f " + remote, 10000);
        boolean ok = out.contains("Success");
        return Json.obj("ok", ok, "output", out.trim());
    }

    public static synchronized String screencap(String localPath, int timeoutMs)
        throws McpToolSpec.McpError {
        String remote = "/data/local/tmp/mcp_shot.png";
        shell("screencap -p " + remote, timeoutMs);
        String r = pull(remote, localPath, timeoutMs);
        shell("rm -f " + remote, 10000);
        return r;
    }

    // ------------------------------------------------------------ 文件

    private static byte[] readFile(String path) throws McpToolSpec.McpError {
        File f = new File(path);
        if (!f.exists()) throw err(-32002, "文件不存在: " + path);
        if (f.length() > (200L << 20)) throw err(-32002, "文件过大（>200MB）");
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(f.length(), 1 << 20));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable e) {
            throw err(-32002, "读文件失败: " + e);
        }
    }

    private static void writeFile(String path, byte[] data) throws McpToolSpec.McpError {
        File f = new File(path);
        File p = f.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        } catch (Throwable e) {
            throw err(-32002, "写文件失败: " + e);
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------ 工具表

    public static void register(List<McpToolSpec> t) {
        t.add(new McpToolSpec("adb_connect",
            "把另一台开了 USB 调试的安卓设备接管成 ADB 从机（手机当 USB Host）。自动找 class=255/sub=66 的 ADB 接口、"
                + "申请 USB 权限、完成 CNXN 鉴权。对方需把 USB 模式从“仅充电”改成“传输文件”。首次连接手机上会弹授权，点允许即可。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "device_id", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))))));

        t.add(new McpToolSpec("adb_status",
            "当前 ADB 连接状态（是否已连、对方型号、接口 id）。",
            McpToolSpec.NO_ARGS));

        t.add(new McpToolSpec("adb_shell",
            "在已连接的从机上执行 shell 命令，返回输出（uid=2000 shell 权限）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "command", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 1000)))),
                "required", new Json.Raw(Json.arr("command")))));

        t.add(new McpToolSpec("adb_push",
            "往从机推文件（sync SEND，支持二进制）。mode 是八进制权限字符串转成的整数，默认 644。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "local", new Json.Raw(Json.obj("type", "string")),
                "remote", new Json.Raw(Json.obj("type", "string")),
                "mode", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("local", "remote")))));

        t.add(new McpToolSpec("adb_pull",
            "从从机拉文件到本机（sync RECV，支持二进制）。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "remote", new Json.Raw(Json.obj("type", "string")),
                "local", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("remote", "local")))));

        t.add(new McpToolSpec("adb_ls",
            "列从机目录（sync LIST），返回每项名称、大小、是否目录、修改时间。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "path", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 3000)))),
                "required", new Json.Raw(Json.arr("path")))));

        t.add(new McpToolSpec("adb_stat",
            "查从机上某个路径的属性（sync STAT）：权限、大小、修改时间、是否目录。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "path", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 3000)))),
                "required", new Json.Raw(Json.arr("path")))));

        t.add(new McpToolSpec("adb_install",
            "把本机 APK 装到从机：先 push 到 /data/local/tmp 再 pm install -r -t，返回 Success/Failure。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "apk", new Json.Raw(Json.obj("type", "string")),
                "reinstall", new Json.Raw(Json.obj("type", "boolean")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 10000)))),
                "required", new Json.Raw(Json.arr("apk")))));

        t.add(new McpToolSpec("adb_screencap",
            "截从机的屏幕：screencap -p 到临时文件再 pull 回来，落到本机路径。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "local", new Json.Raw(Json.obj("type", "string")),
                "timeout_ms", new Json.Raw(Json.obj("type", "integer", "minimum", 5000)))),
                "required", new Json.Raw(Json.arr("local")))));

        t.add(new McpToolSpec("adb_close",
            "断开 ADB 连接并释放接口。",
            McpToolSpec.NO_ARGS));
    }
}
