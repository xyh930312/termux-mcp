package com.termux.app.mcp.tools;

import com.termux.app.mcp.core.ToolStats;
import com.termux.app.mcp.infra.tunnel.TunnelManager;
import com.termux.app.mcp.tools.adb.AdbClient;
import com.termux.app.mcp.tools.ble.BleManager;
import com.termux.app.mcp.tools.ble.bridge.BleBridge;
import com.termux.app.mcp.tools.dev.DeviceState;
import com.termux.app.mcp.tools.job.JobManager;
import com.termux.app.mcp.tools.session.ShellSessions;
import com.termux.app.mcp.tools.usb.UsbSession;
import com.termux.app.mcp.tools.web.WebOverlayManager;

/**
 * 应用级依赖容器：所有带状态的工具能力只在这里构造一次，
 * 由 ToolContext 装配进各 ToolSet，界面和后台服务也从同一个容器取，
 * 不再让每个管理器各自维护隐藏的静态单例。
 */
public final class ToolDependencies {

    private AdbClient adb;
    private BleManager ble;
    private WebOverlayManager web;
    private UsbSession usb;
    private ShellSessions sessions;
    private JobManager jobs;
    private DeviceState device;
    private final ToolStats stats = new ToolStats();
    private final TunnelManager tunnel = new TunnelManager();

    public ToolDependencies() {}

    public synchronized AdbClient adb() {
        if (adb == null) adb = new AdbClient();
        return adb;
    }

    public synchronized UsbSession usb() {
        if (usb == null) usb = new UsbSession();
        return usb;
    }

    public synchronized ShellSessions sessions() {
        if (sessions == null) sessions = new ShellSessions();
        return sessions;
    }

    public synchronized JobManager jobs() {
        if (jobs == null) jobs = new JobManager();
        return jobs;
    }

    public synchronized DeviceState device() {
        if (device == null) device = new DeviceState();
        return device;
    }

    public synchronized BleManager ble() {
        ensureBleWeb();
        return ble;
    }

    public synchronized WebOverlayManager web() {
        ensureBleWeb();
        return web;
    }

    private void ensureBleWeb() {
        if (ble != null && web != null) return;
        ble = new BleManager();
        web = new WebOverlayManager();
        ble.web = web;
        web.bleBridge = ble.bridge;
    }

    public ToolStats stats() { return stats; }
    public TunnelManager tunnel() { return tunnel; }
}
