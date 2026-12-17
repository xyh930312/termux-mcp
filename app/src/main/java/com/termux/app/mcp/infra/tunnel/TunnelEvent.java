package com.termux.app.mcp.infra.tunnel;

/**
 * 引擎内部的唯一通信形式。所有外部动作（UI 点击、定时器、进程输出、探测结果）
 * 都被翻译成事件投进同一条队列，由单线程依次处理。
 */
final class TunnelEvent {

    static final int START = 1;
    static final int STOP = 2;
    static final int RETRY = 3;
    static final int TICK = 4;
    static final int LINE = 5;
    static final int EXIT = 6;
    static final int KILLED = 7;
    static final int HEALTH = 8;
    static final int DNS = 9;

    final int type;
    final int gen;
    final int code;
    final boolean ok;
    final String text;

    private TunnelEvent(int type, int gen, int code, boolean ok, String text) {
        this.type = type;
        this.gen = gen;
        this.code = code;
        this.ok = ok;
        this.text = text;
    }

    static TunnelEvent of(int type) {
        return new TunnelEvent(type, 0, 0, false, null);
    }

    static TunnelEvent line(int gen, String text) {
        return new TunnelEvent(LINE, gen, 0, false, text);
    }

    static TunnelEvent exit(int gen, int code) {
        return new TunnelEvent(EXIT, gen, code, false, null);
    }

    static TunnelEvent killed(int gen) {
        return new TunnelEvent(KILLED, gen, 0, false, null);
    }

    static TunnelEvent health(boolean ok) {
        return new TunnelEvent(HEALTH, 0, 0, ok, null);
    }

    static TunnelEvent dns(int gen, String host, boolean ok) {
        return new TunnelEvent(DNS, gen, 0, ok, host);
    }
}
