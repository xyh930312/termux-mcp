package com.termux.app.mcp.tools.web;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.ValueCallback;
import java.util.ArrayList;
import java.util.List;
import java.util.ArrayDeque;


/**
 * 一个透明、无界面的 Activity，只做两件事：
 * 承接 WebView 的文件选择回调（悬浮窗没有 Activity，拿不到 onActivityResult），
 * 以及代发运行时权限申请（摄像头 / 麦克风 / 定位）。
 * 做完就 finish()，不留在最近任务里。
 */
public class BridgeActivity extends Activity {

    public static final String ACTION_FILE = "mcp.file";
    public static final String ACTION_PERM = "mcp.perm";

    private static final int REQ_FILE = 1001;
    private static final int REQ_PERM = 1002;

    /** WebView 的文件回调队列：多窗口各发一次选择器，按后进先出交还，避免互相覆盖。 */
    private static final ArrayDeque<ValueCallback<Uri[]>> FILE_CALLBACKS = new ArrayDeque<>();
    /** 最近一次权限申请结果，给 web_grant 读。 */
    public static volatile String lastPermissionResult = "(还没申请过)";

    public static synchronized void setFileCallback(ValueCallback<Uri[]> cb) {
        if (cb == null) {
            if (!FILE_CALLBACKS.isEmpty()) FILE_CALLBACKS.pollLast();
        } else {
            FILE_CALLBACKS.addLast(cb);
        }
    }

    private static synchronized ValueCallback<Uri[]> takeFileCallback() {
        return FILE_CALLBACKS.pollLast();
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent it = getIntent();
        String action = it == null || it.getAction() == null ? "" : it.getAction();
        try {
            if (ACTION_FILE.equals(action)) {
                startPicker(it);
            } else if (ACTION_PERM.equals(action)) {
                requestPerms(it);
            } else {
                finish();
            }
        } catch (Throwable t) {
            com.termux.app.TermuxApplication.mcpDependencies().web().note("error: 桥接页启动失败 " + t);
            failFile();
            finish();
        }
    }

    private void startPicker(Intent src) {
        boolean multiple = src.getBooleanExtra("multiple", false);
        String[] accept = src.getStringArrayExtra("accept");

        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        if (accept != null && accept.length > 0) {
            List<String> mimes = new ArrayList<>();
            for (String a : accept) {
                if (a == null) continue;
                String t = a.trim();
                if (t.isEmpty()) continue;
                if (t.startsWith(".")) {
                    // ".png" 这种扩展名，转成 image/png 猜不出来就忽略
                    if (t.length() > 1) mimes.add("application/octet-stream");
                } else if (t.contains("/")) {
                    mimes.add(t);
                }
            }
            if (!mimes.isEmpty()) {
                pick.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0]));
                pick.setType(mimes.get(0).contains("/") ? mimes.get(0) : "*/*");
            }
        }
        if (multiple) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);

        // OPEN_DOCUMENT 更稳：拿到的是 DocumentsProvider 的 uri，不需要存储权限也能读
        Intent doc = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        doc.addCategory(Intent.CATEGORY_OPENABLE);
        doc.setType(pick.getType() == null ? "*/*" : pick.getType());
        if (pick.getExtras() != null) doc.putExtras(pick.getExtras());
        doc.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        com.termux.app.TermuxApplication.mcpDependencies().web().note("info: 打开选择器 type=" + doc.getType() + " multiple=" + multiple);
        try {
            startActivityForResult(doc, REQ_FILE);
        } catch (Throwable t1) {
            try {
                startActivityForResult(Intent.createChooser(pick, "选择文件"), REQ_FILE);
            } catch (Throwable t2) {
                com.termux.app.TermuxApplication.mcpDependencies().web().note("error: 选择器拉不起来 " + t2);
                failFile();
                finish();
            }
        }
    }

    private void requestPerms(Intent src) {
        String[] perms = src.getStringArrayExtra("permissions");
        if (perms == null || perms.length == 0) {
            lastPermissionResult = "没有要申请的权限";
            finish();
            return;
        }
        if (Build.VERSION.SDK_INT < 23) {
            lastPermissionResult = "系统低于 6.0，安装即全给";
            finish();
            return;
        }
        requestPermissions(perms, REQ_PERM);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_FILE) {
            ValueCallback<Uri[]> cb = takeFileCallback();
            Uri[] out = null;
            if (result == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    out = new Uri[n];
                    for (int i = 0; i < n; i++) out[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    out = new Uri[]{data.getData()};
                }
            }
            com.termux.app.TermuxApplication.mcpDependencies().web().note("info: 选择器返回 " + (out == null ? "空" : out.length + " 项")
                + (out != null && out.length > 0 ? " → " + out[0] : ""));
            if (cb != null) cb.onReceiveValue(out);
            finish();
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_PERM) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < perms.length; i++) {
                if (i > 0) sb.append(' ');
                sb.append(perms[i].replace("android.permission.", ""))
                    .append('=').append(grants[i] == PackageManager.PERMISSION_GRANTED ? "granted" : "denied");
            }
            lastPermissionResult = sb.toString();
            com.termux.app.TermuxApplication.mcpDependencies().web().note("info: 权限申请 " + lastPermissionResult);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        // Activity 被杀而回调还没交，必须给 WebView 一个 null 收尾，否则页面 file input 会一直卡住
        failFile();
        super.onDestroy();
    }

    private void failFile() {
        while (true) {
            ValueCallback<Uri[]> cb = takeFileCallback();
            if (cb == null) break;
            try {
                cb.onReceiveValue(null);
            } catch (Throwable ignored) {
            }
        }
    }
}
