package com.termux.app.mcp.tools.session;

import com.termux.app.mcp.infra.TermuxEnv;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** 会话登记表：创建、查询、结束记录与批量清理。 */
final class SessionRegistry {
    final Map<String, ShellSession> sessions = new ConcurrentHashMap<>();
    private final int endedCap = 50;
    private final List<String[]> ended = new ArrayList<>();
    private final AtomicLong sessionSeq = new AtomicLong();

    synchronized void rememberEnded(String id) {
        ended.add(0, new String[]{id, String.valueOf(System.currentTimeMillis())});
        while (ended.size() > endedCap) ended.remove(ended.size() - 1);
    }

    synchronized List<String[]> recentEnded() {
        List<String[]> out = new ArrayList<>();
        for (String[] e : ended) out.add(e.clone());
        return out;
    }

    Set<String> ids() { return new HashSet<>(sessions.keySet()); }

    ShellSession create() throws IOException {
        ProcessBuilder pb = new ProcessBuilder(TermuxEnv.shell().getAbsolutePath(), "-s");
        pb.directory(new File(TermuxEnv.HOME));
        pb.environment().clear();
        pb.environment().putAll(TermuxEnv.vars());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String id = "s" + Long.toString(System.currentTimeMillis(), 36)
            + "-" + Long.toString(sessionSeq.incrementAndGet(), 36);
        ShellSession s = new ShellSession(id, p, p.getOutputStream(), p.getInputStream());
        sessions.put(id, s);
        return s;
    }

    ShellSession get(String id) { return sessions.get(id); }

    List<String[]> list() {
        List<String[]> out = new ArrayList<>();
        for (ShellSession s : sessions.values()) {
            out.add(new String[]{s.id, String.valueOf(s.alive()),
                String.valueOf(s.lastUsed), String.valueOf(s.cmds)});
        }
        return out;
    }

    boolean kill(String id) {
        ShellSession s = sessions.remove(id);
        if (s == null) return false;
        s.kill();
        rememberEnded(id);
        return true;
    }

    void killAll() {
        for (ShellSession s : sessions.values()) {
            s.kill();
            rememberEnded(s.id);
        }
        sessions.clear();
    }
}
