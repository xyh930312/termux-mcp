package com.termux.app.mcp.infra.tunnel;
import com.termux.app.mcp.infra.log.BridgeLog;
import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** 隧道进程辅助：cloudflared 释放、resolv.conf、孤儿进程清扫与端口探测。 */
final class TunnelProcess {
    private TunnelProcess() {}

    static File binary(Context c) {
        File dst = new File(c.getFilesDir(), "cloudflared-termux");
        File verFile = new File(c.getFilesDir(), "cloudflared-termux.ver");
        String wantVer = String.valueOf(appVersionCode(c));
        String haveVer = readAll(verFile);
        if (haveVer != null) haveVer = haveVer.trim();
        // 旧逻辑只看文件大小，APK 升级换了内置二进制也不会重新释放，会一直跑老版本。
        // 用 versionCode 做标记，每次 App 升级后强制释放一次新的内置 cloudflared。
        if (dst.canExecute() && dst.length() > 1_000_000L && wantVer.equals(haveVer)) return dst;
        try {
            InputStream in = c.getAssets().open("cloudflared-termux-arm64");
            FileOutputStream out = new FileOutputStream(dst, false);
            byte[] buf = new byte[1 << 16];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            in.close();
            out.close();
            dst.setReadable(true, false);
            dst.setExecutable(true, false);
            try (FileOutputStream vf = new FileOutputStream(verFile, false)) {
                vf.write(wantVer.getBytes(StandardCharsets.UTF_8));
            }
            BridgeLog.i(BridgeLog.TUNNEL, "释放内置 cloudflared " + (total / 1024 / 1024)
                + " MB · appVersion=" + wantVer);
            return dst.canExecute() ? dst : null;
        } catch (Throwable e) {
            BridgeLog.e(BridgeLog.TUNNEL, "释放 cloudflared 失败", e);
            return null;
        }
    }

    private static long appVersionCode(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager()
                .getPackageInfo(c.getPackageName(), 0);
            return android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Throwable e) {
            return 0L;
        }
    }

    /** cloudflared 是 Go 二进制，读不到 resolv.conf 会退回 [::1]:53 然后解析失败。 */
    static void ensureResolv(Context c) {
        try {
            File files = c.getFilesDir().getParentFile();
            if (files == null) return;
            File etc = new File(new File(files, "usr"), "etc");
            if (!etc.isDirectory() && !etc.mkdirs()) return;
            File f = new File(etc, "resolv.conf");
            if (f.isFile() && f.length() > 0) {
                String cur = readAll(f);
                if (cur != null && cur.contains("nameserver")) return;
            }
            String body = "nameserver 223.5.5.5\nnameserver 119.29.29.29\nnameserver 1.1.1.1\n";
            FileOutputStream out = new FileOutputStream(f, false);
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.close();
            BridgeLog.i(BridgeLog.TUNNEL, "DNS: 已写入公网 nameserver");
        } catch (Throwable e) {
            BridgeLog.d(BridgeLog.TUNNEL, "写入 resolv.conf 失败: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ 工具


    static int sweepOrphans() {
        String[] names = new File("/proc").list();
        if (names == null) return 0;
        int uid = android.os.Process.myUid();
        int myPid = android.os.Process.myPid();
        int killed = 0;
        for (String n : names) {
            if (n == null || n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            int pid;
            try {
                pid = Integer.parseInt(n);
            } catch (Throwable e) {
                continue;
            }
            if (pid == myPid) continue;
            try {
                String cmd = readAll(new File("/proc/" + n + "/cmdline"));
                if (cmd == null || !cmd.contains("cloudflared")) continue;
                String st = readAll(new File("/proc/" + n + "/status"));
                if (st == null || !st.contains("Uid:\t" + uid + "\t")) continue;
                Runtime.getRuntime().exec(new String[]{"kill", "-9", n}).waitFor();
                killed++;
                BridgeLog.w(BridgeLog.TUNNEL, "清扫孤儿隧道进程 pid=" + pid);
            } catch (Throwable e) {
                BridgeLog.d(BridgeLog.TUNNEL, "检查孤儿进程 pid=" + pid + " 失败: " + e.getMessage());
            }
        }
        return killed;
    }


    /** 直接问公共 DNS 要 A 记录，避免本机缓存/DoH 异常造成误判。 */
    static boolean dnsResolves(String host) {
        if (host == null || host.isEmpty()) return false;
        for (String server : new String[]{"223.5.5.5", "119.29.29.29", "1.1.1.1"}) {
            if (dnsQuery(host, server)) return true;
        }
        try {
            InetAddress[] addrs = InetAddress.getAllByName(host);
            for (InetAddress a : addrs) {
                if (a != null && !a.isLoopbackAddress()) return true;
            }
        } catch (Throwable e) {
            BridgeLog.d(BridgeLog.TUNNEL, "DNS 解析失败 " + host + ": " + e.getMessage());
        }
        return false;
    }

    private static boolean dnsQuery(String host, String server) {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(1800);
            byte[] query = buildDnsQuery(host);
            s.send(new DatagramPacket(query, query.length, InetAddress.getByName(server), 53));
            byte[] buf = new byte[512];
            DatagramPacket r = new DatagramPacket(buf, buf.length);
            s.receive(r);
            byte[] d = r.getData();
            if (r.getLength() < 12) return false;
            int flags = ((d[2] & 0xff) << 8) | (d[3] & 0xff);
            if ((flags & 0x8000) == 0) return false;
            int rcode = flags & 0x0f;
            int answers = ((d[6] & 0xff) << 8) | (d[7] & 0xff);
            return rcode == 0 && answers > 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static byte[] buildDnsQuery(String host) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int id = (int) (System.nanoTime() & 0xffff);
        out.write(id >> 8);
        out.write(id);
        out.write(0x01);
        out.write(0x00);
        out.write(0); out.write(1); // QDCOUNT=1
        out.write(0); out.write(0);
        out.write(0); out.write(0);
        out.write(0); out.write(0);
        for (String part : host.split("\\.")) {
            byte[] b = part.getBytes(StandardCharsets.UTF_8);
            out.write(b.length);
            out.write(b);
        }
        out.write(0);
        out.write(0); out.write(1); // A
        out.write(0); out.write(1); // IN
        return out.toByteArray();
    }

    static boolean listening(int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static String readAll(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[4096];
            int n = in.read(b);
            return n <= 0 ? null : new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------ ProcessHost.Sink

}
