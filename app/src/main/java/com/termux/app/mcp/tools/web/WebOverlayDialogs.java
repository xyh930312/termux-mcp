package com.termux.app.mcp.tools.web;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.view.WindowManager;
import android.widget.EditText;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** 悬浮窗相关对话框、权限申请与主线程调度辅助。 */
final class WebOverlayDialogs {
    private static final Handler MAIN = new Handler(android.os.Looper.getMainLooper());
    private WebOverlayDialogs() {}

    static String grant(Context app, String[] perms) {
        if (app == null) return "权限申请弹不出来：应用上下文未就绪，先调一次 web_show 或重试";
        try {
            android.content.Intent it = new android.content.Intent(app, BridgeActivity.class);
            it.setAction(BridgeActivity.ACTION_PERM);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("permissions", perms);
            app.startActivity(it);
            return "已弹出权限申请，请在系统弹窗上确认；结果用 web_info 看 permissions 字段";
        } catch (Throwable t) {
            return "权限申请弹不出来（可能被系统限制后台弹窗）: " + t;
        }
    }

    private static void overlay(android.app.AlertDialog d) {
        if (d.getWindow() != null) {
            d.getWindow().setType(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE);
        }
    }

    static void dialog(Context app, Consumer<String> note, String title, String msg, String ok, String cancel,
                       final Runnable onOk, final Runnable onCancel) {
        MAIN.post(() -> {
            try {
                android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(
                    app, android.R.style.Theme_DeviceDefault_Dialog_Alert);
                if (title != null) b.setTitle(title);
                b.setMessage(msg);
                b.setPositiveButton(ok, (d, w) -> {
                    try { onOk.run(); } catch (Throwable ignored) {}
                });
                if (cancel != null) {
                    b.setNegativeButton(cancel, (d, w) -> {
                        try { if (onCancel != null) onCancel.run(); } catch (Throwable ignored) {}
                    });
                }
                b.setOnCancelListener(d -> {
                    try { (onCancel != null ? onCancel : onOk).run(); } catch (Throwable ignored) {}
                });
                android.app.AlertDialog d = b.create();
                overlay(d);
                d.show();
            } catch (Throwable t) {
                note.accept("error: 对话框弹不出来 " + t);
                try { onOk.run(); } catch (Throwable ignored) {}
            }
        });
    }

    static void promptDialog(Context app, Consumer<String> note, String msg, String def,
                             final WebOverlayManager.StrCb onOk, final Runnable onCancel) {
        MAIN.post(() -> {
            try {
                final EditText et = new EditText(app);
                et.setText(def == null ? "" : def);
                android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(
                    app, android.R.style.Theme_DeviceDefault_Dialog_Alert);
                b.setTitle(msg == null ? "" : msg);
                b.setView(et);
                b.setPositiveButton("确定", (d, w) -> {
                    try { onOk.run(et.getText().toString()); } catch (Throwable ignored) {}
                });
                b.setNegativeButton("取消", (d, w) -> {
                    try { onCancel.run(); } catch (Throwable ignored) {}
                });
                b.setOnCancelListener(d -> {
                    try { onCancel.run(); } catch (Throwable ignored) {}
                });
                android.app.AlertDialog d = b.create();
                overlay(d);
                d.show();
            } catch (Throwable t) {
                note.accept("error: 输入框弹不出来 " + t);
                try { onOk.run(def == null ? "" : def); } catch (Throwable ignored) {}
            }
        });
    }

    static String onUi(Handler ui, Callable<String> task) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            try { return task.call(); } catch (Throwable t) { return "窗口操作失败: " + t; }
        }
        final String[] out = new String[1];
        final CountDownLatch latch = new CountDownLatch(1);
        ui.post(() -> {
            try { out[0] = task.call(); }
            catch (Throwable t) { out[0] = "窗口操作失败: " + t; }
            finally { latch.countDown(); }
        });
        try { latch.await(6, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0] == null ? "窗口操作超时" : out[0];
    }
}
