package com.termux.app.mcp.infra.tunnel;

/**
 * 隧道生命周期。七个态互斥，任何时刻只能处于其中之一。
 *
 * <pre>
 * IDLE ──spawn──> SPAWNING ──进程起来──> CONNECTING ──REGISTERED──> UP
 *   ▲                  │                      │                     │
 *   │                  │                       └── 90s 无注册 ──────┤
 *   │                  │                                             ▼
 *   │                  └──────────── 失败 ──────────────> BACKOFF <── DEGRADED
 *   │                                                        │
 *   └──────────────── 用户 STOP ─────────────────────────────┤
 *                                                            │
 *                                                    429 满 6 次
 *                                                            ▼
 *                                                       GIVEN_UP
 * </pre>
 */
public enum TunnelState {
    /** 没有进程，也没在等重试。冷启动、用户手动关闭都落在这里。 */
    IDLE,
    /** 正在 fork cloudflared，尚未拿到任何输出。 */
    SPAWNING,
    /** 进程在跑，正在等 trycloudflare 分配域名 / QUIC 注册。 */
    CONNECTING,
    /** 至少一条 QUIC 连接注册成功，地址可用。 */
    UP,
    /** 进程活着，但本地服务或心跳异常 —— 公网此刻不通，不能再显示"已连接"。 */
    DEGRADED,
    /** 限流或断线后的等待窗口。 */
    BACKOFF,
    /** 429 在窗口内累计满额，停止自动重试，只能由用户显式重开。 */
    GIVEN_UP
}
