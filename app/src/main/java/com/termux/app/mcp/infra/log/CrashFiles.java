package com.termux.app.mcp.infra.log;
import com.termux.app.mcp.infra.TermuxEnv;
import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 崩溃 / ANR 现场文件：{@code files/crash-*.txt} 与 {@code files/anr-*.txt}。
 *
 * <p>这些只在应用私有目录里，adb 也读不到；但没有无线调试时，它们恰好是唯一
 * 能拿到"到底怎么死的"的入口。{@link CrashReporter} 写崩溃、{@link AnrWatchdog} 写卡死，
 * 两边都会带上版本号、pid、内存和最近日志。</p>
 */
public final class CrashFiles {

    /** 读文件上限，防止一次 ANR 把几十 MB 日志塞进 TextView。 */
    private static final long MAX_READ = 256L * 1024L;

    public static final class Item {
        public final File file;
        public final String name;
        public final long size;
        public final long mtime;
        public final boolean anr;
        public final boolean tunnel;

        Item(File f) {
            this.file = f;
            this.name = f.getName();
            this.size = f.length();
            this.mtime = f.lastModified();
            this.anr = name.startsWith("anr-");
            this.tunnel = name.startsWith("tunnel-");
        }

        public String kind() {
            if (tunnel) return "TUNNEL";
            return anr ? "ANR" : "CRASH";
        }

        public String when() {
            return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date(mtime));
        }

        public String sizeText() {
            if (size < 1024) return size + " B";
            if (size < 1024 * 1024) return String.format(Locale.US, "%.1f KB", size / 1024f);
            return String.format(Locale.US, "%.1f MB", size / 1024f / 1024f);
        }
    }

    private CrashFiles() {
    }

    /** 按修改时间倒序。认 crash-* / anr-* / tunnel-*（隧道留痕），不重复统计 mcp-crash.txt 副本。 */
    public static List<Item> list(Context c) {
        List<Item> out = new ArrayList<Item>();
        if (c == null) return out;
        // 两处都扫：崩溃/ANR 在 files/，隧道留痕在 files/home/（cloudflared 的工作目录）
        File[] dirs = {c.getFilesDir(), new File(TermuxEnv.HOME)};
        for (File dir : dirs) {
            File[] files;
            try {
                files = dir == null ? null : dir.listFiles();
            } catch (Throwable t) {
                continue;
            }
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName();
                if (!f.isFile()) continue;
                if (!n.endsWith(".txt") && !n.endsWith(".log")) continue;
                if (!n.startsWith("crash-") && !n.startsWith("anr-")
                    && !n.startsWith("tunnel-")) continue;
                out.add(new Item(f));
            }
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                if (a.mtime == b.mtime) return a.name.compareTo(b.name);
                return b.mtime > a.mtime ? 1 : -1;
            }
        });
        return out;
    }

    public static int count(Context c) {
        return list(c).size();
    }

    /** 全文；超限截断并注明完整大小。永不抛。 */
    public static String read(Item it) {
        if (it == null || !it.file.exists()) return "（文件已不存在）";
        FileInputStream in = null;
        try {
            in = new FileInputStream(it.file);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bo.size() + n > MAX_READ) {
                    bo.write(buf, 0, (int) (MAX_READ - bo.size()));
                    return new String(bo.toByteArray(), "UTF-8")
                        + "\n\n… 已截断，完整文件 " + it.sizeText();
                }
                bo.write(buf, 0, n);
            }
            String s = new String(bo.toByteArray(), "UTF-8");
            return s.isEmpty() ? "（空文件）" : s;
        } catch (Throwable t) {
            return "读取失败: " + t;
        } finally {
            if (in != null) try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 列表摘要：只读前 4KB，取首个有意义的行，去掉分隔线。 */
    public static String summary(Item it) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(it.file);
            byte[] buf = new byte[4096];
            int n = in.read(buf);
            if (n <= 0) return "（空文件）";
            String body = new String(buf, 0, n, "UTF-8");
            for (String line : body.split("\n")) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                if (t.startsWith("=") || t.startsWith("-") || t.startsWith("#")) continue;
                if (t.length() > 100) t = t.substring(0, 100) + "…";
                return t;
            }
            return "（无可读内容）";
        } catch (Throwable t) {
            return "读取失败";
        } finally {
            if (in != null) try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    public static void deleteAll(Context c) {
        for (Item it : list(c)) {
            // 隧道日志是排障唯一的持久留痕（它自己的 3 天轮转够了），别被"清空现场"顺手抹掉
            if (it.name.startsWith("tunnel-")) continue;
            try {
                it.file.delete();
            } catch (Throwable ignored) {
            }
        }
    }
}
