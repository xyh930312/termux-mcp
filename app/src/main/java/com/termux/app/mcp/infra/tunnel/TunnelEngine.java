package com.termux.app.mcp.infra.tunnel;
import android.content.Context;

/** 隧道引擎门面：对外命令与只读状态转发给 {@link TunnelEventLoop}。 */
public final class TunnelEngine {
    private static final TunnelEngine INSTANCE = new TunnelEngine();
    public static TunnelEngine get() { return INSTANCE; }
    private final TunnelEventLoop loop = new TunnelEventLoop();

    private TunnelEngine() {}

    public TunnelState state() { return loop.state(); }
    public long upSince() { return loop.upSince(); }
    public boolean alive() { return loop.alive(); }
    public void start(Context context) { loop.start(context); }
    public void stop() { loop.stop(); }
    public String retry(Context context) { return loop.retry(context); }
}
