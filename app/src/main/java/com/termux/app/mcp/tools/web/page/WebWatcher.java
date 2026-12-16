package com.termux.app.mcp.tools.web.page;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import com.termux.shared.mcp.Json;
import android.webkit.WebView;

/**
 * Web 监听模块：MutationObserver 变化监听、poll/wait、窗口选择器打包。
 * 从 WebOverlayManager 按职责拆出，持有 owner 引用访问 WebView 与窗口状态。
 */
public final class WebWatcher {
    private final WebOverlayManager mgr;
    public WebWatcher(WebOverlayManager mgr) { this.mgr = mgr; }

    // MutationObserver 把变化记进页面的 window.__mcpQ，poll 时整批取走。
    // 不做服务端主动推：MCP 这边是「一请求一响应」，没有常驻的 SSE 通道能往前端写
    // notification，所以只能是「记录 + 拉取」。要接近实时就高频 poll。

    /** 缓冲里 key 与记录之间的分隔符，避开一切正常文本。 */
    /** mgr.WATCH_SEL 里「窗口 id」与「选择器」之间的分隔符。 */
    /** 变化先进这里（JS 侧推过来），poll 从这儿取；不进页面队列，所以跨页面不丢。
     *  每条格式：key + mgr.WSEP + 记录文本 */
    /** key -> selector。一个 key 一路独立监听，同一个 WebView 里各挂各的 observer。 */

    /** JS 侧的出口。只暴露 push(String)，页面再怎么调也只能塞字符串进来。 */
    public final class WatchBridge {
        @android.webkit.JavascriptInterface
        public void push(String text) {
            if (text == null || text.isEmpty()) return;
            if (text.length() > 8000) text = text.substring(0, 8000);
            synchronized (mgr.WATCH_BUF) {
                mgr.WATCH_BUF.addLast(text);
                while (mgr.WATCH_BUF.size() > mgr.WATCH_CAP) mgr.WATCH_BUF.removeFirst();
                mgr.WATCH_BUF.notifyAll();
            }
        }
    }

    /** 队列里还有没有属于这个 key 的记录；k 传 null 表示任意。调用方需持有 mgr.WATCH_BUF 锁。 */
    private boolean hasKeyLocked(String k) {
        if (k == null) return !mgr.WATCH_BUF.isEmpty();
        for (String chunk : mgr.WATCH_BUF) {
            int p = chunk.indexOf(mgr.WSEP);
            if (p >= 0 && chunk.substring(0, p).equals(k)) return true;
        }
        return false;
    }

    /** 只丢掉某个 key 的积压。调用方需持有 mgr.WATCH_BUF 锁。 */
    private void dropKeyLocked(String k) {
        java.util.Iterator<String> it = mgr.WATCH_BUF.iterator();
        while (it.hasNext()) {
            String chunk = it.next();
            int p = chunk.indexOf(mgr.WSEP);
            if (p >= 0 && chunk.substring(0, p).equals(k)) it.remove();
        }
    }

    /** 往指定 WebView 注入这一路 observer。主线程调用。 */
    public String injectWatch(android.webkit.WebView wv, String key, String sel) {
        if (wv == null) return "窗口没开";
        String code = "(function(){"
            + "window.__mcpWatch=window.__mcpWatch||{};"
            + "var K=" + Json.quote(key) + ";"
            + "try{if(window.__mcpWatch[K])window.__mcpWatch[K].disconnect();}catch(e){}"
            + "var root=document.querySelector(" + Json.quote(sel) + ")||document.body;"
            + "if(!root)return 'nf';"
            // 文本节点没有 tagName，往上一层找，否则 characterData 只能显示 ?
            + "var P=function(n){"
            + "if(!n)return '?';"
            + "if(n.nodeType===3||n.nodeType===8)n=n.parentNode;"
            + "if(!n||!n.tagName)return '?';"
            + "var s=n.tagName.toLowerCase();"
            + "if(n.id)s+='#'+n.id;"
            + "else if(typeof n.className==='string'&&n.className.trim())"
            + "s+='.'+n.className.trim().split(/\\s+/)[0];"
            + "return s;};"
            + "var clip=function(v,n){v=(v==null?'':String(v)).replace(/\\s+/g,' ').trim();"
            + "return v.length>n?v.slice(0,n)+'...':v;};"
            + "var fmt=function(m){"
            + "var name=P(m.target);"
            + "if(m.type==='characterData'){"
            + "return 'characterData '+name+' 新:'+clip(m.target.data,120)"
            + "+(m.oldValue?' 旧:'+clip(m.oldValue,40):'');}"
            + "if(m.type==='attributes'){"
            + "var nv='';try{nv=m.target.getAttribute(m.attributeName);}catch(e){}"
            + "return 'attributes '+name+'@'+m.attributeName+' 新:'+clip(nv,60)"
            + "+(m.oldValue?' 旧:'+clip(m.oldValue,40):'');}"
            + "var add=[];"
            + "for(var i=0;i<m.addedNodes.length&&add.length<3;i++){"
            + "var nd=m.addedNodes[i];var tx=clip(nd.textContent,60);"
            + "add.push(P(nd)+(tx?'('+tx+')':''));}"
            + "return 'childList '+name+' +'+m.addedNodes.length+'/-'+m.removedNodes.length"
            + "+(add.length?' 增:'+add.join(' | '):'');};"
            + "var mo=new MutationObserver(function(list){var out=[];"
            + "for(var i=0;i<list.length&&out.length<40;i++)out.push(fmt(list[i]));"
            + "if(!out.length)return;"
            + "try{window.__mcpWatchBridge.push(K+String.fromCharCode(1)+out.join('\\n'));}catch(e){}});"
            + "window.__mcpWatch[K]=mo;"
            + "mo.observe(root,{subtree:true,childList:true,attributes:true,"
            + "attributeOldValue:true,characterData:true,characterDataOldValue:true});"
            + "return 'ok';})()";
        final String[] out = new String[1];
        wv.evaluateJavascript(code, v -> out[0] = v);
        return out[0] == null ? "ok" : out[0];
    }

    /** 取走记录。all=true 时不按 key 过滤，并在每条前标注来自哪一路。 */
    private String drainWatch(String k, boolean all, int cap, boolean waited) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        synchronized (mgr.WATCH_BUF) {
            java.util.Iterator<String> it = mgr.WATCH_BUF.iterator();
            while (it.hasNext() && n < cap) {
                String chunk = it.next();
                int p = chunk.indexOf(mgr.WSEP);
                String ck = p < 0 ? "" : chunk.substring(0, p);
                String body = p < 0 ? chunk : chunk.substring(p + 1);
                if (!all && !ck.equals(k)) continue;
                it.remove();
                if (sb.length() > 0) sb.append('\n');
                if (all) sb.append('[').append(ck).append("] ").append(body);
                else sb.append(body);
                n++;
            }
        }
        if (sb.length() == 0) return waited ? "等待超时，没有变化" : "没有变化";
        return sb.toString();
    }

    /** mgr.WATCH_SEL 的值统一存成「窗口 id + mgr.WSEP2 + 选择器」，重挂时才知道该挂到哪个窗口。 */
    private String packSel(String winId, String sel) {
        return winId + mgr.WSEP2 + sel;
    }

    public String selWin(String packed) {
        int p = packed.indexOf(mgr.WSEP2);
        return p < 0 ? "" : packed.substring(0, p);
    }

    public String selText(String packed) {
        int p = packed.indexOf(mgr.WSEP2);
        return p < 0 ? packed : packed.substring(p + 1);
    }

    public String watch(String action, String selector, int max, String key, int seconds,
                               String winId) {
        String act = action == null ? "" : action.trim().toLowerCase();
        if (act.isEmpty()) return "action 不能为空（start / poll / wait / stop / status）";
        boolean all = (key == null || key.trim().isEmpty());
        String k = all ? "main" : key.trim();
        // id 给的是窗口；不给就沿用当前窗口
        if (winId != null && !winId.trim().isEmpty()) {
            if (act.equals("start")) mgr.select(winId.trim());
        }
        if (act.equals("start")) {
            if (mgr.web == null) return "窗口没开";
            final String sel = (selector == null || selector.trim().isEmpty())
                ? "body" : selector.trim();
            final String owner = mgr.cur.id;
            synchronized (mgr.WATCH_SEL) { mgr.WATCH_SEL.put(k, packSel(owner, sel)); }
            synchronized (mgr.WATCH_BUF) { dropKeyLocked(k); }
            mgr.onUi(() -> injectWatch(mgr.web, k, sel));
            int active;
            synchronized (mgr.WATCH_SEL) { active = mgr.WATCH_SEL.size(); }
            return Json.obj("result", "已开始监听", "key", k, "window", owner,
                "selector", sel, "active", active,
                "hint", "不同 key 是彼此独立的 observer，且各自记住所属窗口；"
                    + "页面跳转只重挂本窗口那几路");
        }
        if (act.equals("poll") || act.equals("wait")) {
            int cap = Math.max(1, Math.min(300, max <= 0 ? 50 : max));
            boolean waited = act.equals("wait");
            if (waited) {
                int sec = Math.max(1, Math.min(50, seconds <= 0 ? 20 : seconds));
                long deadline = System.currentTimeMillis() + sec * 1000L;
                synchronized (mgr.WATCH_BUF) {
                    while (!hasKeyLocked(all ? null : k)) {
                        long left = deadline - System.currentTimeMillis();
                        if (left <= 0) break;
                        try {
                            mgr.WATCH_BUF.wait(Math.min(left, 800));
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
            return drainWatch(k, all, cap, waited);
        }
        if (act.equals("stop")) {
            java.util.List<String> ks = new java.util.ArrayList<>();
            synchronized (mgr.WATCH_SEL) {
                if (all) {
                    ks.addAll(mgr.WATCH_SEL.keySet());
                    mgr.WATCH_SEL.clear();
                } else if (mgr.WATCH_SEL.remove(k) != null) {
                    ks.add(k);
                }
            }
            synchronized (mgr.WATCH_BUF) {
                if (all) mgr.WATCH_BUF.clear();
                else dropKeyLocked(k);
            }
            java.util.List<android.webkit.WebView> views = new java.util.ArrayList<>();
            synchronized (mgr.WINS) {
                for (WebOverlayManager.Win w : mgr.WINS.values()) {
                    if (w != null && w.web != null && !views.contains(w.web)) views.add(w.web);
                }
            }
            if (mgr.web != null && !views.contains(mgr.web)) views.add(mgr.web);
            for (final android.webkit.WebView wv : views) {
                for (final String kk : ks) {
                    mgr.onUi(() -> {
                        try {
                            wv.evaluateJavascript("(function(){try{var K=" + Json.quote(kk)
                                + ";if(window.__mcpWatch&&window.__mcpWatch[K]){"
                                + "window.__mcpWatch[K].disconnect();"
                                + "delete window.__mcpWatch[K];}}catch(e){}return 'ok';})()", null);
                        } catch (Throwable ignored) {
                        }
                        return "ok";
                    });
                }
            }
            if (ks.isEmpty()) return "没有在监听";
            return all ? "已停止全部监听（" + ks.size() + " 路）" : ("已停止监听 " + k);
        }
        if (act.equals("status")) {
            StringBuilder sb = new StringBuilder();
            synchronized (mgr.WATCH_SEL) {
                if (mgr.WATCH_SEL.isEmpty()) sb.append("未监听");
                else {
                    for (java.util.Map.Entry<String, String> en : mgr.WATCH_SEL.entrySet()) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(en.getKey())
                            .append(" · 窗口 ").append(selWin(en.getValue()))
                            .append(" · 范围 ").append(selText(en.getValue()));
                    }
                }
            }
            int q;
            synchronized (mgr.WATCH_BUF) { q = mgr.WATCH_BUF.size(); }
            sb.append("\n队列 ").append(q).append(" 块");
            return sb.toString();
        }
        return "未知 action: " + action + "（可选 start / poll / wait / stop / status）";
    }

    /** 去掉 mgr.evaluateJavascript 包在结果外面那层 JSON 字符串引号。 */
    private String unquote(String r) {
        if (r == null) return "";
        String v = r.trim();
        if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) {
            v = v.substring(1, v.length() - 1);
        }
        return v.replace("\\n", "\n").replace("\\\"", "\"").replace("\\/", "/");
    }
}
