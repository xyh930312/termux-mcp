package com.termux.app.mcp.ui.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机 / 应用被替换（装新 APK）后把 MCP 拉回来。
 *
 * 关键在 MY_PACKAGE_REPLACED：每次覆盖安装都会杀掉进程，系统随后会发这条广播，
 * 有了它就不必再手动点 Termux 图标。这几个 action 都可以静态注册。
 */
public class ReviveReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        KeepAliveService.ensure(context.getApplicationContext());
    }
}
