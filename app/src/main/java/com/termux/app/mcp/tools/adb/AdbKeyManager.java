package com.termux.app.mcp.tools.adb;
import java.io.FileOutputStream;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.util.Arrays;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import com.termux.shared.mcp.McpToolSpec;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.interfaces.RSAPrivateCrtKey;

/** ADB 鉴权密钥管理：加载/生成 ~/.android/adbkey、PKCS#1 签名与公钥载荷。 */
final class AdbKeyManager {
    private final String PREF = "mcp_adb";
    private Context app;
    private KeyPair keyPair;

    void setApp(Context application) { this.app = application; }

    void trace(String s) {
        try {
            FileOutputStream o = new FileOutputStream(
                new File(app.getFilesDir(), "adb_auth.log"), true);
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
    private KeyPair loadTermuxAdbKey() {
        try {
            File f = new File(app.getFilesDir(), "home/.android/adbkey");
            if (!f.canRead()) { trace("adbkey not readable: " + f); return null; }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            FileInputStream in = new FileInputStream(f);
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
    private void writeAdbKey(KeyPair kp) {
        try {
            File dir = new File(app.getFilesDir(), "home/.android");
            if (!dir.exists() && !dir.mkdirs()) { trace("adbkey dir mkdir fail"); return; }
            String b64 = Base64.encodeToString(kp.getPrivate().getEncoded(), Base64.NO_WRAP);
            StringBuilder sb = new StringBuilder("-----BEGIN PRIVATE KEY-----\n");
            for (int i = 0; i < b64.length(); i += 64) {
                sb.append(b64, i, Math.min(i + 64, b64.length())).append('\n');
            }
            sb.append("-----END PRIVATE KEY-----\n");
            FileOutputStream o = new FileOutputStream(new File(dir, "adbkey"));
            o.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
            o.close();
            trace("adbkey written to file");
        } catch (Throwable e) {
            trace("adbkey write fail: " + e);
        }
    }

    KeyPair keyPair() throws McpToolSpec.McpError {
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
            throw AdbProtocol.err(-32001, "生成 ADB 密钥失败: " + e);
        }
    }

    String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) sb.append(String.format("%02x", b[i]));
        return sb.toString();
    }

    /**
     * 手写 PKCS#1 v1.5 签名，直接用 modPow 算。
     * 不走 Signature 提供者，是为了排除不同 provider 在填充/编码上的差异：
     * 设备只要有一个字节对不上，就会把签名判废、重新要公钥，表现就是反复弹窗。
     */
    byte[] signToken(byte[] token) throws McpToolSpec.McpError {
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
            if (psLen < 8) throw AdbProtocol.err(-32001, "PKCS1 填充空间不足");
            Arrays.fill(em, 2, 2 + psLen, (byte) 0xFF);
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
            throw AdbProtocol.err(-32001, "签名失败: " + e);
        }
    }

    byte[] pubkeyPayload() throws McpToolSpec.McpError {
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

    byte[] toLE(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        int start = 0;
        while (start < be.length - 1 && be[start] == 0) start++;
        byte[] out = new byte[len];
        int n = be.length - start;
        for (int i = 0; i < n && i < len; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    // ------------------------------------------------------------ 连接

    static String md5hex(byte[] d) {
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

}
