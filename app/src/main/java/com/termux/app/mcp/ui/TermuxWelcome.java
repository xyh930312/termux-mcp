package com.termux.app.mcp.ui;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.log.BridgeLog;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * 终端欢迎语（$PREFIX/etc/motd）自查。
 *
 * 重装 APK 会把 bootstrap 重新解压一遍，motd 会退回英文原版；bootstrap 装残了则整个 prefix
 * 都没有，这里只报状态，不乱删用户目录。
 */
public final class TermuxWelcome {

    private TermuxWelcome() {}

    static final String MOTD_ZH =
        "欢迎使用 Termux！\n"
        + "\n"
        + "文档       https://termux.dev/docs\n"
        + "捐赠       https://termux.dev/donate\n"
        + "社区       https://termux.dev/community\n"
        + "\n"
        + "软件包管理：\n"
        + "\n"
        + " - 搜索：   pkg search <关键词>\n"
        + " - 安装：   pkg install <包名>\n"
        + " - 升级：   pkg upgrade\n"
        + "\n"
        + "订阅额外软件源：\n"
        + "\n"
        + " - Root：   pkg install root-repo\n"
        + " - X11：    pkg install x11-repo\n"
        + "\n"
        + "软件源出问题时，运行 termux-change-repo 换镜像。\n"
        + "\n"
        + "问题反馈   https://termux.dev/issues\n";

    /** 每次启动跑一遍：缺 bash 报状态，motd 被重置就写回中文版。 */
    public static void checkAndLog() {
        File prefix = new File(TermuxEnv.PREFIX);
        File bash = new File(prefix, "bin/bash");
        File pkg = new File(prefix, "bin/pkg");
        if (!prefix.isDirectory()) {
            BridgeLog.add(BridgeLog.WARN, "终端环境缺失：$PREFIX 不存在（bootstrap 未装）", null, 0);
            return;
        }
        if (!bash.canExecute()) {
            BridgeLog.add(BridgeLog.WARN, "终端环境残缺：$PREFIX 在但没有可执行的 bash"
                + (pkg.exists() ? "（pkg 在但解释器缺失）" : ""), null, 0);
            return;
        }
        ensureMotd(prefix);
    }

    private static void ensureMotd(File prefix) {
        File etc = new File(prefix, "etc");
        if (!etc.isDirectory()) return;
        File motd = new File(etc, "motd");
        File orig = new File(etc, "motd.orig");
        try {
            String now = readAll(motd);
            if (now != null && now.trim().equals(MOTD_ZH.trim())) return;
            if (now != null && !orig.exists()) {
                write(orig, now);
            }
            if (write(motd, MOTD_ZH)) {
                BridgeLog.add("欢迎语已写回中文版（$PREFIX/etc/motd）");
            }
        } catch (Throwable e) {
            BridgeLog.add(BridgeLog.WARN, "欢迎语写回失败: " + e, null, 0);
        }
    }

    private static String readAll(File f) {
        if (!f.isFile()) return null;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean write(File f, String text) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(text);
            w.flush();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }
}
