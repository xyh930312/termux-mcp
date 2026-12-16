package com.termux.app.mcp.tools.notify;

import android.content.Context;
import com.termux.shared.mcp.McpToolSpec;

/**
 * 媒体控制层：播放/暂停/上下曲/音量等会话控制。
 *
 * <p>从通知监听服务中按职责分离出来，工具集通过本类访问媒体控制能力，
 * 实现委托到 NotifyService，行为等价。</p>
 */
public final class MediaControl {

    private MediaControl() {}

    public static String control(Context c, String action) throws McpToolSpec.McpError {
        return NotifyService.media(c, action);
    }
}
