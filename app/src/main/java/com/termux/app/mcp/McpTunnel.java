package com.termux.app.mcp;

import android.content.Context;

import com.termux.app.mcp.tunnel.TunnelEngine;
import com.termux.app.mcp.tunnel.TunnelState;

/**
 * 公网隧道的对外门面。
 *
 * <p>真正的实现全部在 {@link TunnelEngine}（单线程事件循环）。这个类只做两件事：
 * 把旧的四态枚举映射到新状态机，以及在 UI 与引擎之间转发命令。</p>
 *
 * <p>保留这一层是为了让 {@code McpSettingsActivity} 与 {@code TermuxMcpServer}
 * 一行都不用改——它们只认 {@code state()/stateLabel()/upSince()/isRunning()/
 * ensureStarted()/retryNow()/stop()} 这七个符号。</p>
 */
public final class McpTunnel {

    /**
     * 界面用的粗粒度状态。新的七态状态机里 DEGRADED 也映射成 STARTING，
     * 因为对用户而言"链路异常"和"正在连"是一回事：都不能用。
     */
    public enum State { STOPPED, STARTING, UP, BACKOFF }

    private McpTunnel() {}

    public static State state() {
        switch (TunnelEngine.get().state()) {
            case UP:
                return State.UP;
            case SPAWNING:
            case CONNECTING:
            case DEGRADED:
                return State.STARTING;
            case BACKOFF:
            case GIVEN_UP:
                return State.BACKOFF;
            case IDLE:
            default:
                return State.STOPPED;
        }
    }

    /** 文案用引擎的细化状态，比粗粒度枚举更准。 */
    public static String stateLabel() {
        TunnelState s = TunnelEngine.get().state();
        switch (s) {
            case UP:
                return "已连接";
            case CONNECTING:
                return "连接中";
            case SPAWNING:
                return "启动中";
            case DEGRADED:
                return "链路异常";
            case BACKOFF:
                return "等待重试";
            case GIVEN_UP:
                return "已停止";
            case IDLE:
            default:
                return "未连接";
        }
    }

    public static long upSince() {
        return TunnelEngine.get().upSince();
    }

    public static boolean isRunning() {
        return TunnelEngine.get().alive();
    }

    /** App 启动或回到前台：用户没手动关就确保在跑。 */
    public static void ensureStarted(Context context) {
        TunnelEngine.get().start(context);
    }

    /** 用户长按：返回直接给 toast 的真话。 */
    public static String retryNow(Context context) {
        return TunnelEngine.get().retry(context);
    }

    /** 用户长按：停掉，且不再自动恢复。 */
    public static void stop() {
        TunnelEngine.get().stop();
    }
}
