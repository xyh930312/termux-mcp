package com.termux.app.mcp.tools.adb;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** ADB sync 文件传输、shell 封装、安装与截屏。 */
final class AdbTransfer {
    private final AdbProtocol proto;
    AdbTransfer(AdbProtocol proto) { this.proto = proto; }

    public synchronized String push(String local, String remote, int mode, int timeoutMs)
        throws McpToolSpec.McpError {
        byte[] data = readFile(local);
        AdbProtocol.Stream s = proto.openStream("sync:", timeoutMs);
        try {
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        byte[] mb = ("," + mode).getBytes(StandardCharsets.US_ASCII);
        req.write("SEND".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(AdbProtocol.le32(rb.length + mb.length), 0, 4);
        req.write(rb, 0, rb.length);
        req.write(mb, 0, mb.length);
        s.write(req.toByteArray(), timeoutMs);
        // 关键：一个 sync DATA 帧 = 8 字节头 + 数据，必须整体不超过对端 MAXDATA(4096)，
        // 否则 ADB 层会把它劈成两个 WRTE，adbd 跨帧拼接时会吞掉几个字节（实测固定损坏单块）。
        // 所以数据块取 4088 = 4096 - 8，保证每帧恰好一个 WRTE 且不被拆分。
        int CH = AdbProtocol.MAXDATA - 8;
        for (int off = 0; off < data.length; off += CH) {
            int n = Math.min(CH, data.length - off);
            ByteArrayOutputStream d = new ByteArrayOutputStream();
            d.write("DATA".getBytes(StandardCharsets.US_ASCII), 0, 4);
            d.write(AdbProtocol.le32(n), 0, 4);
            d.write(data, off, n);
            s.write(d.toByteArray(), timeoutMs);
        }
        ByteArrayOutputStream end = new ByteArrayOutputStream();
        end.write("DONE".getBytes(StandardCharsets.US_ASCII), 0, 4);
        end.write(AdbProtocol.le32(0), 0, 4);
        s.write(end.toByteArray(), timeoutMs);
        byte[] r = s.read(4, timeoutMs);
        String tag = new String(r, StandardCharsets.US_ASCII);
        if (!"OKAY".equals(tag)) {
            if ("FAIL".equals(tag)) {
                byte[] lenB = s.read(4, timeoutMs);
                int len = ByteBuffer.wrap(lenB).order(ByteOrder.LITTLE_ENDIAN).getInt();
                String msg = len > 0 ? new String(s.read(len, timeoutMs), StandardCharsets.UTF_8) : "";
                throw AdbProtocol.err(-32001, "推送失败: " + msg);
            }
            throw AdbProtocol.err(-32001, "推送返回异常: " + tag);
        }
        return Json.obj("ok", true, "bytes", data.length, "md5", AdbProtocol.md5hex(data), "local", local, "remote", remote);
        } catch (McpToolSpec.McpError e) {
            String extra = s.peekText();
            throw AdbProtocol.err(-32001, e.getMessage() + (extra.isEmpty() ? "" : " | 设备返回: " + extra));
        }
    }

    public synchronized String pull(String remote, String local, int timeoutMs)
        throws McpToolSpec.McpError {
        AdbProtocol.Stream s = proto.openStream("sync:", timeoutMs);
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write("RECV".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(AdbProtocol.le32(rb.length), 0, 4);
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
                throw AdbProtocol.err(-32001, "拉取返回异常: " + magic);
            }
        }
        byte[] all = out.toByteArray();
        if (local != null && !local.isEmpty()) writeFile(local, all);
        return Json.obj("ok", true, "bytes", all.length, "remote", remote, "local", local == null ? "" : local);
    }

    public synchronized String stat(String remote, int timeoutMs) throws McpToolSpec.McpError {
        AdbProtocol.Stream s = proto.openStream("sync:", timeoutMs);
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write("STAT".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(AdbProtocol.le32(rb.length), 0, 4);
        req.write(rb, 0, rb.length);
        s.write(req.toByteArray(), timeoutMs);
        byte[] h = s.read(16, timeoutMs);
        if ("FAIL".equals(new String(h, 0, 4, StandardCharsets.US_ASCII))) {
            int len = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            String msg = len > 0 ? new String(s.read(len, timeoutMs), StandardCharsets.UTF_8) : "";
            throw AdbProtocol.err(-32001, "STAT 失败: " + msg);
        }
        // 结构：id(4) | mode(4) | size(4) | time(4)
        ByteBuffer b = ByteBuffer.wrap(h, 4, 12).order(ByteOrder.LITTLE_ENDIAN);
        int mode = b.getInt(), size = b.getInt(), mtime = b.getInt();
        return Json.obj("path", remote, "mode", Integer.toOctalString(mode & 07777),
            "size", size, "mtime", mtime, "isdir", (mode & 040000) != 0);
    }

    public synchronized String ls(String remote, int timeoutMs) throws McpToolSpec.McpError {
        AdbProtocol.Stream s = proto.openStream("sync:", timeoutMs);
        byte[] rb = remote.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write("LIST".getBytes(StandardCharsets.US_ASCII), 0, 4);
        req.write(AdbProtocol.le32(rb.length), 0, 4);
        req.write(rb, 0, rb.length);
        s.write(req.toByteArray(), timeoutMs);
        StringBuilder sb = new StringBuilder();
        while (true) {
            byte[] h = s.read(4, timeoutMs);
            String magic = new String(h, StandardCharsets.US_ASCII);
            if ("DONE".equals(magic)) break;
            if (!"DENT".equals(magic)) throw AdbProtocol.err(-32001, "目录项异常: " + magic);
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

    public synchronized String install(String apkPath, boolean reinstall, int timeoutMs)
        throws McpToolSpec.McpError {
        String remote = "/data/local/tmp/mcp_install.apk";
        push(apkPath, remote, 0644, timeoutMs);
        String out = proto.shell("pm install " + (reinstall ? "-r " : "") + "-t " + remote, timeoutMs);
        proto.shell("rm -f " + remote, 10000);
        boolean ok = out.contains("Success");
        return Json.obj("ok", ok, "output", out.trim());
    }

    public synchronized String screencap(String localPath, int timeoutMs)
        throws McpToolSpec.McpError {
        String remote = "/data/local/tmp/mcp_shot.png";
        proto.shell("screencap -p " + remote, timeoutMs);
        String r = pull(remote, localPath, timeoutMs);
        proto.shell("rm -f " + remote, 10000);
        return r;
    }

    // ------------------------------------------------------------ 文件

    private byte[] readFile(String path) throws McpToolSpec.McpError {
        File f = new File(path);
        if (!f.exists()) throw AdbProtocol.err(-32002, "文件不存在: " + path);
        if (f.length() > (200L << 20)) throw AdbProtocol.err(-32002, "文件过大（>200MB）");
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(f.length(), 1 << 20));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable e) {
            throw AdbProtocol.err(-32002, "读文件失败: " + e);
        }
    }

    private void writeFile(String path, byte[] data) throws McpToolSpec.McpError {
        File f = new File(path);
        File p = f.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        } catch (Throwable e) {
            throw AdbProtocol.err(-32002, "写文件失败: " + e);
        }
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------ 工具表

}
