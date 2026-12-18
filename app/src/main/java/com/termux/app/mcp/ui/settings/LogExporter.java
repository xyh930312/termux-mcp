package com.termux.app.mcp.ui.settings;
import java.io.File;
import java.util.List;
import java.io.FileOutputStream;
import java.util.Arrays;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.Entry;
import com.termux.app.mcp.infra.log.SysLog;
import java.util.Locale;

/** 日志文本汇总、复制与导出文件管理。 */
final class LogExporter {
    private final BridgeSettingsActivity owner;
    LogExporter(BridgeSettingsActivity owner) { this.owner = owner; }

    public String currentLogText() {
        // 复制 = 复制你看到的：以前系统来源直接吐 600 行原始 logcat，
        // 里面 95% 是同一句重复，粘到聊天里既长又看不出重点。要全量请用「导出」。
        if (owner.lastRenderedText != null && !owner.lastRenderedText.isEmpty()
            && owner.logSource.equals(owner.lastRenderedSource) && !"现场".equals(owner.logSource)) {
            return owner.lastRenderedText;
        }
        if ("系统".equals(owner.logSource)) return SysLog.text(600, null);
        if ("现场".equals(owner.logSource)) {
            StringBuilder sb = new StringBuilder();
            for (CrashFiles.Item it : CrashFiles.list(owner)) {
                sb.append("===== ").append(it.name).append("  ").append(it.when())
                    .append("  ").append(it.sizeText()).append(" =====\n");
                sb.append(CrashFiles.read(it)).append("\n\n");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        if (owner.paused && owner.frozenRows != null) {
            // 暂停后"复制"必须是冻结的那一份：以前这里直接读实时快照，
            // 用户停在第 300 行去复制，拿到的却是后面新刷进来的内容
            for (String[] p : owner.frozenRows) {
                if (!"全部".equals(owner.levelFilter) && !owner.levelFilter.equals(p[1])) continue;
                String line = p[0] + "  " + p[1] + "  " + p[2]
                    + (p[3].isEmpty() ? "" : "  " + p[3]);
                if (!owner.searchKey.isEmpty()
                    && !line.toLowerCase(Locale.ROOT).contains(owner.searchKey)) continue;
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
        for (Entry e : BridgeLog.snapshot()) {
            if (!"全部".equals(owner.levelFilter) && !owner.levelFilter.equals(e.level)) continue;
            String line = e.line();
            if (!owner.searchKey.isEmpty()
                && !line.toLowerCase(Locale.ROOT).contains(owner.searchKey)) continue;
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    int lineCount(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** 导出到应用外部目录（/sdcard/Android/data/com.termux/files/），不需要任何权限。 */
    public void exportLogs() {
        final String src = owner.logSource;
        // 现场内容必须先在 UI 线程取（它读的是渲染缓存），其余全部丢后台：
        // 系统来源要起一次 logcat 读 2000 行，同步做会把界面冻 0.3~2 秒
        final String sceneText = "现场".equals(src) ? currentLogText() : null;
        File d0 = owner.getExternalFilesDir(null);
        final File dir = d0 == null ? owner.getFilesDir() : d0;
        owner.toast("正在导出…");
        new Thread(() -> {
            try {
                if (!dir.exists()) dir.mkdirs();
                String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                    Locale.US).format(new java.util.Date());
                String tag = "现场".equals(src) ? "scene"
                    : ("系统".equals(src) ? "system" : "bridge");
                File f = new File(dir, tag + "-" + stamp + ".log");
                StringBuilder body = new StringBuilder();
                if ("现场".equals(src)) {
                    body.append(sceneText == null ? "" : sceneText);
                } else if ("系统".equals(src)) {
                    String sys = SysLog.text(2000, null);
                    // 导出是全量（不套用级别/搜索筛选），这一点必须写在文件里，不然拿到 1900 行会以为筛选没生效
                    int sysLines = sys == null ? 0 : sys.split("\n").length;
                    body.append("# 系统日志 · 全量导出（不套用当前筛选）· ").append(sysLines).append(" 行\n");
                    body.append(sys == null || sys.trim().isEmpty()
                        ? "# 系统日志\n（不可用：应用无权读 logd，需 adb connect 127.0.0.1:5555）\n"
                        : sys);
                } else {
                    body.append("# 桥日志\n");
                    for (Entry e : BridgeLog.snapshot()) body.append(e.line()).append('\n');
                    List<CrashFiles.Item> scene = CrashFiles.list(owner);
                    if (!scene.isEmpty()) {
                        body.append("\n# 现场文件（清单，正文切到「现场」导出）\n");
                        for (CrashFiles.Item it : scene) {
                            body.append(it.name).append("  ").append(it.when())
                                .append("  ").append(it.sizeText()).append('\n');
                        }
                    }
                }
                FileOutputStream out = new FileOutputStream(f, false);
                out.write(body.toString().getBytes("UTF-8"));
                out.close();
                pruneExports(dir);
                final String path = f.getAbsolutePath();
                owner.runOnUiThread(() -> owner.toast("已导出 " + path));
            } catch (Throwable e) {
                owner.runOnUiThread(() -> owner.toast("导出失败: " + e));
            }
        }, "log-export").start();
    }

    /** 导出文件只增不减会一直吃空间：只留最近 10 份。 */
    private void pruneExports(File dir) {
        try {
            File[] all = dir.listFiles((d, n) ->
                (n.startsWith("bridge-") || n.startsWith("system-") || n.startsWith("scene-"))
                    && n.endsWith(".log"));
            if (all == null || all.length <= 10) return;
            Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (int i = 10; i < all.length; i++) all[i].delete();
        } catch (Throwable ignored) {
        }
    }

}
