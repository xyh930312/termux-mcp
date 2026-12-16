package com.termux.app.mcp.ui;

import android.app.Activity;
import android.os.Bundle;

/**
 * 只用来接住 USB_DEVICE_ATTACHED 广播启动。
 *
 * 系统在「用户把本应用设为该 USB 设备的默认打开方」时才会把授权持久化，
 * 而制造这个机会的唯一办法，就是有一个带 device_filter 的 Activity 出现在选择列表里。
 * 用户勾一次「始终」之后，UsbManager.requestPermission() 会静默通过，
 * 装包重启也不会再弹窗——这才是「记住设备」的关键。
 *
 * 本 Activity 不显示任何界面，创建后立即结束。
 */
public class UsbAttachActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        finish();
    }
}
