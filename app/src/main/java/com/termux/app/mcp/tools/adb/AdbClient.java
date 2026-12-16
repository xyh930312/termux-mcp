package com.termux.app.mcp.tools.adb;
import android.content.Context;
import com.termux.shared.mcp.McpToolSpec;
import java.util.List;

/** ADB over USB 门面：协议连接、密钥、传输与工具声明分别委托子模块。 */
public final class AdbClient {
    private static final AdbClient INSTANCE = new AdbClient();
    public static AdbClient get() { return INSTANCE; }

    private final AdbKeyManager keys = new AdbKeyManager();
    private final AdbProtocol proto = new AdbProtocol(keys);
    private final AdbTransfer transfer = new AdbTransfer(proto);

    private AdbClient() {}

    public synchronized String connect(Context c, int deviceId, int timeoutMs) throws McpToolSpec.McpError {
        proto.ensure(c);
        return proto.connect(deviceId, timeoutMs);
    }
    public synchronized String close() { return proto.close(); }
    public String status() { return proto.status(); }
    public synchronized String shell(String cmd, int timeoutMs) throws McpToolSpec.McpError {
        return proto.shell(cmd, timeoutMs);
    }
    public synchronized String push(String local, String remote, int mode, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.push(local, remote, mode, timeoutMs);
    }
    public synchronized String pull(String remote, String local, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.pull(remote, local, timeoutMs);
    }
    public synchronized String stat(String remote, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.stat(remote, timeoutMs);
    }
    public synchronized String ls(String remote, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.ls(remote, timeoutMs);
    }
    public synchronized String install(String apkPath, boolean reinstall, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.install(apkPath, reinstall, timeoutMs);
    }
    public synchronized String screencap(String localPath, int timeoutMs) throws McpToolSpec.McpError {
        return transfer.screencap(localPath, timeoutMs);
    }
    public void register(List<McpToolSpec> t) { AdbToolSchemas.register(t); }
}
