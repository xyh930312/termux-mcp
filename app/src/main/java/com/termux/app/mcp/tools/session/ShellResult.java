package com.termux.app.mcp.tools.session;

/** 一次 shell 命令执行的结果。 */
public final class ShellResult {
    public final int exitCode;
    public final String output;
    public final boolean truncated;

    ShellResult(int exitCode, String output, boolean truncated) {
        this.exitCode = exitCode;
        this.output = output;
        this.truncated = truncated;
    }
}
