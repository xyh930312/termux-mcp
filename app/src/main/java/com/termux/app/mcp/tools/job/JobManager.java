package com.termux.app.mcp.tools.job;
import com.termux.app.mcp.infra.TermuxEnv;
import java.io.File;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.termux.shared.mcp.Json;

/**
 * 后台任务：给超过 60 秒的命令用（pkg upgrade、编译、长脚本）。
 * 输出按追加方式存环形缓冲，job_log 用 offset 增量取，不重复吐。
 */
public final class JobManager {

    private static final int CAP = 256 * 1024;
    // 任务表由 ToolDependencies 实例持有：与 sessions/stats 一样，
    // 生命周期跟着 App 走，不再用进程级静态状态（reloadHost 重建 host 也不受影响）。
    private final Map<String, Job> JOBS = new ConcurrentHashMap<>();
    private final AtomicInteger SEQ = new AtomicInteger(0);

    public JobManager() {}

    public static final class Job {
        public final String id;
        public final String name;
        public final String cmd;
        public final long startedAt = System.currentTimeMillis();
        volatile Process process;
        volatile int exit = Integer.MIN_VALUE;
        volatile long endedAt;
        final StringBuilder out = new StringBuilder();
        volatile boolean droppedHead;
        /** 已经被裁掉的字符总数：对外 offset 用它换算，否则分页基准会随裁剪漂移 */
        volatile long baseOffset;

        Job(String id, String name, String cmd) {
            this.id = id;
            this.name = name;
            this.cmd = cmd;
        }

        public synchronized void append(char[] buf, int n) {
            out.append(buf, 0, n);
            if (out.length() > CAP) {
                int cut = out.length() - CAP;
                out.delete(0, cut);
                baseOffset += cut;
                droppedHead = true;
            }
        }

        /** offset 是绝对偏移（含已丢弃部分），调用方可以放心沿用上一次的 next_offset。 */
        public synchronized String slice(long offset, int max) {
            int len = out.length();
            long rel = Math.max(0, offset - baseOffset);
            int from = (int) Math.min(rel, len);
            int to = Math.min(len, from + Math.max(1, max));
            return out.substring(from, to);
        }

        public synchronized long nextOffset(long offset, int chunkLen) {
            long rel = Math.max(0, offset - baseOffset);
            return baseOffset + Math.min(out.length(), rel + chunkLen);
        }

        public synchronized int length() {
            return out.length();
        }

        public boolean alive() {
            return exit == Integer.MIN_VALUE;
        }
    }

    public Job start(String cmd, String name) throws Exception {
        String id = String.format("job-%04d", SEQ.incrementAndGet());
        final Job job = new Job(id, name == null || name.isEmpty() ? null : name, cmd);
        ProcessBuilder pb = new ProcessBuilder(TermuxEnv.PREFIX + "/bin/bash", "-lc", cmd);
        pb.directory(new File(TermuxEnv.HOME));
        pb.environment().clear();
        pb.environment().putAll(TermuxEnv.vars());
        // 任何 dpkg/apt 都不能停在配置文件确认框上，否则任务永远挂着
        pb.environment().put("DEBIAN_FRONTEND", "noninteractive");
        pb.environment().put("APT_LISTCHANGES_FRONTEND", "none");
        pb.redirectErrorStream(true);
        job.process = pb.start();
        Thread t = new Thread(() -> {
            char[] buf = new char[4096];
            try (Reader r = new InputStreamReader(job.process.getInputStream(), "UTF-8")) {
                int n;
                while ((n = r.read(buf)) > 0) job.append(buf, n);
            } catch (Throwable ignored) {
            }
            try {
                job.exit = job.process.waitFor();
            } catch (Throwable e) {
                job.exit = -1;
            }
            job.endedAt = System.currentTimeMillis();
        }, "mcp-job-" + id);
        t.setDaemon(true);
        t.start();
        JOBS.put(id, job);
        prune();
        return job;
    }

    /** 已结束的任务只保留最近 20 个：每个常驻 256K 字符，反复跑 apt/编译会一路涨上去。 */
    private void prune() {
        List<Job> ended = new ArrayList<>();
        for (Job j : JOBS.values()) {
            if (!j.alive()) ended.add(j);
        }
        if (ended.size() <= 20) return;
        ended.sort((a, b) -> Long.compare(b.startedAt, a.startedAt));
        for (int i = 20; i < ended.size(); i++) JOBS.remove(ended.get(i).id);
    }

    public Job get(String id) {
        return id == null ? null : JOBS.get(id);
    }

    public List<Job> all() {
        List<Job> list = new ArrayList<>(JOBS.values());
        list.sort((a, b) -> Long.compare(b.startedAt, a.startedAt));
        return list;
    }



    public boolean kill(Job job) {
        if (job == null) return false;
        Process p = job.process;
        if (p == null) return false;
        p.destroy();
        try {
            Thread.sleep(200);
        } catch (InterruptedException ignored) {
        }
        if (job.alive()) p.destroyForcibly();
        return true;
    }

    public String listJson() {
        List<Object> items = new ArrayList<>();
        for (Job j : all()) {
            if (items.size() >= 20) break;
            items.add(new Json.Raw(Json.obj(
                "job_id", j.id,
                "name", j.name,
                "state", j.alive() ? "running" : "exited",
                "exit", j.alive() ? null : j.exit,
                "cmd", j.cmd,
                "started_ms_ago", System.currentTimeMillis() - j.startedAt,
                "output_bytes", j.length())));
        }
        return Json.obj("count", items.size(), "jobs", new Json.Raw(items.toString()));
    }

    public String logJson(Job j, long offset, int max) {
        String chunk = j.slice(offset, max);
        long next = j.nextOffset(offset, chunk.length());
        return Json.obj("job_id", j.id, "name", j.name,
            "state", j.alive() ? "running" : "exited",
            "exit", j.alive() ? null : j.exit,
            "offset", offset, "next_offset", next,
            "start_offset", j.baseOffset, "total_bytes", j.length(),
            "dropped_head", j.droppedHead,
            "output", chunk);
    }
}
