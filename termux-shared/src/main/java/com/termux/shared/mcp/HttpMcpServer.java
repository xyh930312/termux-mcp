package com.termux.shared.mcp;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 极简 MCP 服务端：HTTP/1.1 + JSON-RPC，单一路径 {@code /mcp}。
 *
 * <p>为什么不用框架：跑在手机 App 进程里，只服务一个客户端。自己写 accept 循环，
 * 依赖为零，出问题看日志就知道卡在哪一行。</p>
 */
public final class HttpMcpServer {

    public interface Log {
        void log(String level, String message);
        /** 一次工具调用开始，建立日志上下文。 */
        void callBegin(String tool, String session);
        /** 一次工具调用结束（成功或失败），提交唯一一条日志。 */
        void callEnd(boolean ok, long costMs);
    }

    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final int MAX_BODY = 8 * 1024 * 1024;

    private final String bindAddress;
    private final int port;
    private volatile String token;
    private volatile McpToolSpec.Host host;
    private final Log logger;

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger failures = new AtomicInteger();
    private final AtomicInteger authRejects = new AtomicInteger();
    private final java.util.concurrent.atomic.AtomicLong lastAuthWarn =
        new java.util.concurrent.atomic.AtomicLong(0);
    private volatile long startedAt;
    private final CopyOnWriteArrayList<SseClient> sseClients = new CopyOnWriteArrayList<>();
    /** 广播可能从 UI 主线程触发（工具开关），写 socket 必须挪到后台线程，避免 NetworkOnMainThreadException。 */
    private ExecutorService sseBroadcaster;

    /**
     * 懒创建广播线程池：stop() 会关闭它，restart（stop→start）时必须能重建，
     * 否则热重启后 notifyToolsChanged 会被静默丢弃。
     */
    private synchronized ExecutorService broadcaster() {
        if (sseBroadcaster == null || sseBroadcaster.isShutdown()) {
            sseBroadcaster = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "mcp-sse-broadcast");
                t.setDaemon(true);
                return t;
            });
        }
        return sseBroadcaster;
    }

    public HttpMcpServer(String bindAddress, int port, String token,
                         McpToolSpec.Host host, Log log) {
        this.bindAddress = bindAddress;
        this.port = port;
        this.token = token;
        this.host = host;
        this.logger = log;
    }

    public void setToken(String token) {
        this.token = token;
    }

    /** 热替换工具宿主：改「允许高危命令」这类开关时不必重启监听，隧道也不会断。 */
    public void setHost(McpToolSpec.Host host) {
        if (host != null) {
            this.host = host;
            notifyToolsChanged();
        }
    }

    /** 向所有已连接的 SSE 客户端广播 tools/list_changed（异步，任意线程可调用）。 */
    public void notifyToolsChanged() {
        // 服务已停或没有订阅者时不必建线程池/发广播；避免 stop 后的空 daemon 线程
        if (!running || sseClients.isEmpty()) return;
        final String msg = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/tools/list_changed\"}";
        try {
            broadcaster().execute(() -> broadcast(msg));
        } catch (RejectedExecutionException e) {
            logger.log("debug", "SSE 广播线程池已关闭，忽略通知: " + e.getMessage());
        }
    }

    private void broadcast(String json) {
        for (SseClient c : sseClients) c.send(json);
    }

    public long getStartedAt() {
        return startedAt;
    }

    public int getRequests() {
        return requests.get();
    }

    public int getFailures() {
        return failures.get();
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        CONNS.set(0);
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(bindAddress, port), 16);
        running = true;
        startedAt = System.currentTimeMillis();
        acceptThread = new Thread(this::acceptLoop, "mcp-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        logger.log("info", "listening on " + bindAddress + ":" + port);
    }

    public synchronized void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        serverSocket = null;
        // 关闭所有 SSE 长连接：置 open=false 并关输出流，客户端立刻断开；
        // serveSse 的读循环设了 1 秒 soTimeout，最迟 1 秒内发现 running=false 后退出。
        for (SseClient c : sseClients) c.close();
        sseClients.clear();
        // 关掉广播线程：stop 后不该再有推送任务；下次 start 时 broadcaster() 会重建。
        ExecutorService bc = sseBroadcaster;
        if (bc != null) {
            bc.shutdownNow();
            sseBroadcaster = null;
        }
        logger.log("info", "stopped");
    }

    /** 同时在处理的连接数上限。单个 termux_exec 最长能跑 10 分钟，不设闸就是敞口。 */
    private static final int MAX_CONNS = 32;
    // 必须跟着实例走：static 的话 stop→start（改端口、切局域网）会继承上一轮的计数，
    // 新实例一上来就满额，最长 10 分钟恒 503
    private final java.util.concurrent.atomic.AtomicInteger CONNS =
        new java.util.concurrent.atomic.AtomicInteger();

    private void rejectBusy(java.net.Socket socket) {
        try {
            java.io.OutputStream o = socket.getOutputStream();
            byte[] body = ("{\"error\":\"busy\",\"message\":\"并发连接已满（上限 "
                + MAX_CONNS + "），稍后重试\"}").getBytes("UTF-8");
            String head = "HTTP/1.1 503 Service Unavailable\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Retry-After: 2\r\nConnection: close\r\n\r\n";
            o.write(head.getBytes("UTF-8"));
            o.write(body);
            o.flush();
        } catch (Throwable e) {
            logger.log("debug", "写入 503 响应失败: " + e.getMessage());
        } finally {
            try { socket.close(); } catch (Throwable e) {
                logger.log("debug", "关闭 503 socket 失败: " + e.getMessage());
            }
        }
    }

    private void acceptLoop() {
        while (running) {
            final java.net.ServerSocket ss = serverSocket;
            if (ss == null || ss.isClosed()) {
                if (!running) return;
                try { Thread.sleep(20); } catch (InterruptedException ignored) { return; }
                continue;
            }
            try {
                final Socket socket = ss.accept();
                // 一个连接一条线程，以前完全没有上限：公网上被扫到、token 又漏出去，
                // 几千个连接就能直接把进程拖死。这里设个闸，超了立刻回 503 关掉。
                if (CONNS.incrementAndGet() > MAX_CONNS) {
                    CONNS.decrementAndGet();
                    rejectBusy(socket);
                    continue;
                }
                Thread t = new Thread(() -> {
                    try {
                        handle(socket);
                    } finally {
                        CONNS.decrementAndGet();
                    }
                }, "mcp-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) logger.log("error", "accept failed: " + e.getMessage());
                else return;
            }
        }
    }

    // ------------------------------------------------------------ 请求处理

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(120_000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;

            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.ROOT);
            String path = parts[1];

            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0) {
                    headers.put(line.substring(0, c).trim().toLowerCase(Locale.ROOT),
                        line.substring(c + 1).trim());
                }
            }

            if ("OPTIONS".equals(method)) {
                writeResponse(out, 204, "no content", null, null);
                return;
            }

            if ("GET".equals(method)) {
                if ("/health".equals(path)) {
                    if (!authorized(headers.get("authorization"))) {
                        failures.incrementAndGet();
                        writeJson(out, 401, errorBody(null, -32001, "unauthorized", "unauthorized"));
                        return;
                    }
                    writeJson(out, 200, Json.obj("ok", true, "requests", requests.get(),
                        "failures", failures.get(), "authRejects", authRejects.get()));
                } else if ((path.equals("/mcp") || path.startsWith("/mcp?"))
                    && headers.getOrDefault("accept", "").toLowerCase(Locale.ROOT).contains("text/event-stream")) {
                    if (!authorized(headers.get("authorization"))) {
                        failures.incrementAndGet();
                        writeJson(out, 401, errorBody(null, -32001, "unauthorized", "unauthorized"));
                        return;
                    }
                    serveSse(socket, in, out, headers.get("mcp-session-id"));
                } else {
                    logger.log("warn", "拒绝 GET " + path + "：只接受 POST /mcp");
                    writeJson(out, 405, errorBody(null, -32600, "只接受 POST /mcp"));
                }
                return;
            }

            if (!"POST".equals(method) || !(path.equals("/mcp") || path.startsWith("/mcp?"))) {
                logger.log("warn", "未知请求 " + method + " " + path + "：只接受 POST /mcp");
                writeJson(out, 404, errorBody(null, -32600, "not found"));
                return;
            }

            String auth = headers.get("authorization");
            if (!authorized(auth)) {
                failures.incrementAndGet();
                int burst = authRejects.incrementAndGet();
                long now = System.currentTimeMillis();
                long last = lastAuthWarn.get();
                // 公网扫描会连续打 401：每 60 秒最多记一条，但累计次数要带上
                if (now - last > 60_000L && lastAuthWarn.compareAndSet(last, now)) {
                    String hint = auth == null ? "请求没带 Authorization 头"
                        : "客户端 token 与服务端不一致";
                    logger.log("warn", "401 拒绝（近 60 秒累计 " + burst + " 次）：" + hint
                        + "；检查客户端的 TOK 是否与 App 里一致");
                    authRejects.set(0);
                }
                writeJson(out, 401, errorBody(null, -32001, "unauthorized", "unauthorized"));
                return;
            }

            String te = headers.get("transfer-encoding");
            boolean chunked = te != null && te.toLowerCase(Locale.ROOT).contains("chunked");
            byte[] body;
            if (chunked) {
                try {
                    body = readChunkedBody(in);
                } catch (IOException e) {
                    logger.log("warn", "400 chunked 请求体解析失败: " + e.getMessage());
                    writeJson(out, 400, errorBody(null, -32700, "请求体为空或过大"));
                    return;
                }
            } else {
                int length = 0;
                try {
                    length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
                } catch (NumberFormatException e) {
                    logger.log("debug", "content-length 非法: " + headers.get("content-length"));
                }
                if (length <= 0 || length > MAX_BODY) {
                    logger.log("warn", "400 请求体长度异常：" + length + "（上限 " + MAX_BODY + "）");
                    writeJson(out, 400, errorBody(null, -32700, "请求体为空或过大"));
                    return;
                }
                body = readBody(in, length);
            }
            String text = new String(body, StandardCharsets.UTF_8);
            requests.incrementAndGet();

            Object parsed;
            try {
                parsed = Json.parse(text);
            } catch (Throwable e) {
                String head = text.length() > 120 ? text.substring(0, 120) + "…" : text;
                logger.log("error", "400 JSON 解析失败: " + e.getMessage() + " · 原文 " + head);
                writeJson(out, 400, errorBody(null, -32700, "JSON 解析失败"));
                return;
            }

            Map<String, Object> req = Json.asObject(parsed);
            Object id = req.get("id");
            String rpcMethod = Json.str(req, "method", "");

            if (id == null) {
                // 通知：initialized / cancelled 之类，回 202 即可
                writeResponse(out, 202, "accepted", null, null);
                return;
            }

            String sessionId = headers.get("mcp-session-id");
            Map<String, Object> rpcParams = Json.asObject(req.get("params"));
            boolean wantsSse = headers.getOrDefault("accept", "").toLowerCase(Locale.ROOT)
                .contains("text/event-stream");
            Object progressToken = null;
            if (wantsSse && "tools/call".equals(rpcMethod)) {
                Object meta = rpcParams.get("_meta");
                if (meta instanceof Map) progressToken = ((Map<?, ?>) meta).get("progressToken");
            }
            if (wantsSse && progressToken != null) {
                serveToolCallSse(out, id, rpcParams, sessionId, progressToken);
                return;
            }
            String result;
            try {
                result = dispatch(rpcMethod, rpcParams, sessionId);
            } catch (McpToolSpec.McpError e) {
                failures.incrementAndGet();
                logger.log(e.code == -32601 ? "warn" : "error",
                    "RPC " + rpcMethod + " 失败 [" + e.code + "]: " + e.getMessage());
                writeJson(out, 200, errorBody(id, e.code, e.getMessage(), e.kindOrDefault()));
                return;
            } catch (Throwable e) {
                failures.incrementAndGet();
                logger.log("error", "RPC " + rpcMethod + " 抛异常: " + e);
                writeJson(out, 200, errorBody(id, -32000, String.valueOf(e)));
                return;
            }

            String response = Json.obj("jsonrpc", "2.0", "id", id, "result", new Json.Raw(result));
            writeResponse(out, 200, "ok", response,
                "initialize".equals(rpcMethod) ? UUID.randomUUID().toString() : null);
        } catch (Throwable e) {
            // 客户端超时/取消请求、隧道切换或连接被对端关闭时，服务端写回会得到
            // Broken pipe / Connection reset。这是正常的对端断开，不是 MCP 内部故障，
            // 不累计 failures，也不要用 ERROR 刷屏。
            if (isClientDisconnect(e)) {
                logger.log("debug", "conn closed by client: " + e);
            } else {
                failures.incrementAndGet();
                logger.log("error", "conn failed: " + e);
            }
        } finally {
            try {
                socket.close();
            } catch (IOException e) {
                logger.log("debug", "关闭连接 socket 失败: " + e.getMessage());
            }
        }
    }

    private static boolean isClientDisconnect(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SocketException || t instanceof IOException) {
                String msg = String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
                if (msg.contains("broken pipe")
                    || msg.contains("connection reset")
                    || msg.contains("socket closed")
                    || msg.contains("connection closed")) {
                    return true;
                }
            }
        }
        return false;
    }

    private String dispatch(String method, Map<String, Object> params, String sessionId)
        throws McpToolSpec.McpError {
        switch (method) {
            case "initialize":
                return Json.obj(
                    "protocolVersion", PROTOCOL_VERSION,
                    "capabilities", new Json.Raw(Json.obj(
                        "tools", new Json.Raw(Json.obj("listChanged", true)),
                        "resources", new Json.Raw(Json.obj("listChanged", false)),
                        "prompts", new Json.Raw(Json.obj("listChanged", false)))),
                    "serverInfo", new Json.Raw(Json.obj("name", "termux-mcp", "version", "1.0")),
                    "instructions", "在手机上执行命令和文件操作。先 fs_list 看清目录再动手。");
            case "ping":
                return "{}";
            case "tools/list":
                return toolsList();
            case "tools/call":
                return runTool(Json.str(params, "name", ""), Json.asObject(params.get("arguments")),
                    sessionId, null);
            case "resources/list":
                return Json.obj("resources", new Json.Raw("[]"));
            case "resources/templates/list":
                return Json.obj("resourceTemplates", new Json.Raw("[]"));
            case "resources/read":
                throw new McpToolSpec.McpError(-32602, "没有可读取的资源: "
                    + Json.str(params, "uri", ""), "not_found");
            case "prompts/list":
                return Json.obj("prompts", new Json.Raw("[]"));
            case "prompts/get":
                throw new McpToolSpec.McpError(-32602, "没有这个提示词: "
                    + Json.str(params, "name", ""), "not_found");
            default:
                throw new McpToolSpec.McpError(-32601, "未知方法: " + method);
        }
    }

    private interface ProgressSink {
        void progress(int current, int total);
    }

    private String runTool(String name, Map<String, Object> args, String sessionId,
                           ProgressSink sink) throws McpToolSpec.McpError {
        long t0 = System.currentTimeMillis();
        boolean ok = false;
        logger.callBegin(name, sessionId);
        if (sink != null) sink.progress(0, 1);
        try {
            String text = host.callTool(name, args);
            ok = true;
            RecentCalls.record(name, System.currentTimeMillis() - t0);
            if (sink != null) sink.progress(1, 1);
            return Json.obj("content", new Json.Raw(
                Json.arr(new Json.Raw(Json.obj("type", "text", "text", text)))));
        } finally {
            // 成功、失败、未知工具都在这里落唯一一条；ok 为 false 时标 FAIL
            logger.callEnd(ok, System.currentTimeMillis() - t0);
        }
    }

    // ------------------------------------------------------------ SSE 通知

    private static final class SseClient {
        final OutputStream out;
        final String sessionId;
        /** 长连接持有的 socket，close 时一并关闭以立即唤醒 in.read()；短连接为 null。 */
        final Socket socket;
        volatile boolean open = true;
        SseClient(OutputStream out, String sessionId) { this(out, sessionId, null); }
        SseClient(OutputStream out, String sessionId, Socket socket) {
            this.out = out;
            this.sessionId = sessionId;
            this.socket = socket;
        }
        synchronized void send(String json) {
            if (!open) return;
            try {
                out.write(("event: message\ndata: " + json + "\n\n")
                    .getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException e) {
                open = false;
            }
        }

        /** 服务端主动关闭：置 open=false 并关 socket（唤醒读线程），兜底再关输出流。 */
        synchronized void close() {
            if (!open) return;
            open = false;
            if (socket != null) {
                try { socket.close(); } catch (IOException ignored) {}
            } else {
                try { out.close(); } catch (IOException ignored) {}
            }
        }
    }

    private void writeSseHead(OutputStream out, String sessionId) throws IOException {
        String head = "HTTP/1.1 200 OK\r\n"
            + "Content-Type: text/event-stream; charset=utf-8\r\n"
            + "Cache-Control: no-cache\r\n"
            + "Connection: close\r\n"
            + "Access-Control-Allow-Origin: *\r\n"
            + "Access-Control-Allow-Headers: Authorization, Content-Type, Mcp-Session-Id\r\n"
            + "Access-Control-Allow-Methods: POST, GET, OPTIONS\r\n"
            + (sessionId == null ? "" : "Mcp-Session-Id: " + sessionId + "\r\n")
            + "\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** GET /mcp 的长连接事件流：发 tools/list_changed 等服务端通知。 */
    private void serveSse(Socket socket, InputStream in, OutputStream out, String sessionId)
        throws IOException {
        writeSseHead(out, sessionId);
        out.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
        SseClient client = new SseClient(out, sessionId, socket);
        sseClients.add(client);
        try {
            socket.setSoTimeout(1000);
            byte[] buf = new byte[256];
            while (running && client.open) {
                try {
                    int n = in.read(buf);
                    if (n < 0) break;
                } catch (java.net.SocketTimeoutException ignored) {
                    // 保持连接，继续等通知或断开
                } catch (java.net.SocketException e) {
                    // stop() 主动关 socket 会立即抛此异常：非停止态才当错误往上抛
                    if (running) throw e;
                    break;
                }
            }
        } finally {
            client.open = false;
            sseClients.remove(client);
        }
    }

    /** 带 progressToken 的 tools/call：用 SSE 先发进度再发最终结果。 */
    private void serveToolCallSse(OutputStream out, Object id, Map<String, Object> params,
                                  String sessionId, final Object progressToken) throws IOException {
        writeSseHead(out, sessionId);
        SseClient client = new SseClient(out, sessionId);
        ProgressSink sink = (current, total) -> client.send(Json.obj(
            "jsonrpc", "2.0", "method", "notifications/progress",
            "params", new Json.Raw(Json.obj("progressToken", progressToken,
                "progress", current, "total", total))));
        String name = Json.str(params, "name", "");
        Map<String, Object> args = Json.asObject(params.get("arguments"));
        try {
            String result = runTool(name, args, sessionId, sink);
            client.send(Json.obj("jsonrpc", "2.0", "id", id, "result", new Json.Raw(result)));
        } catch (McpToolSpec.McpError e) {
            failures.incrementAndGet();
            logger.log(e.code == -32601 ? "warn" : "error",
                "SSE RPC tools/call 失败 [" + e.code + "]: " + e.getMessage());
            client.send(errorBody(id, e.code, e.getMessage(), e.kindOrDefault()));
        } catch (Throwable e) {
            failures.incrementAndGet();
            logger.log("error", "SSE RPC tools/call 抛异常: " + e);
            client.send(errorBody(id, -32000, String.valueOf(e)));
        }
    }

    private String toolsList() {
        List<String> items = new ArrayList<>();
        for (McpToolSpec t : host.listTools()) {
            items.add(Json.obj(
                "name", t.name,
                "description", t.description,
                "inputSchema", new Json.Raw(t.inputSchema)));
        }
        return Json.obj("tools", new Json.Raw("[" + String.join(",", items) + "]"));
    }

    private static String errorBody(Object id, int code, String message) {
        return errorBody(id, code, message, null);
    }

    /**
     * 带语义分类的错误体。{@code kind} 为 null 时输出与旧版逐字节相同，
     * 不破坏已有客户端；非 null 时多一个 {@code error.data.kind}。
     */
    private static String errorBody(Object id, int code, String message, String kind) {
        String err = kind == null
            ? Json.obj("code", code, "message", message)
            : Json.obj("code", code, "message", message,
                "data", new Json.Raw(Json.obj("kind", kind)));
        return Json.obj("jsonrpc", "2.0",
            "id", id == null ? new Json.Raw("null") : id,
            "error", new Json.Raw(err));
    }

    // ------------------------------------------------------------ 收发字节

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 8192) {
                // 超长行必须消费到行尾，否则剩下的字节会被当成下一行的开头，后续 header 全部错位
                int d;
                while ((d = in.read()) != -1 && d != '\n') { }
                break;
            }
        }
        if (c == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private boolean authorized(String auth) {
        if (token == null || token.isEmpty()) return true;
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        byte[] got = (auth == null ? "" : auth).getBytes(StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(expected, got);
    }

    /** 解析 Transfer-Encoding: chunked 请求体；超过 MAX_BODY 直接拒绝。 */
    private static byte[] readChunkedBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String line = readLine(in);
            if (line == null) throw new IOException("chunked body 提前结束");
            int semi = line.indexOf(';');
            if (semi >= 0) line = line.substring(0, semi);
            line = line.trim();
            if (line.isEmpty()) continue;
            int n;
            try {
                n = Integer.parseInt(line, 16);
            } catch (NumberFormatException e) {
                throw new IOException("非法 chunk 长度: " + line);
            }
            if (n < 0) throw new IOException("非法 chunk 长度: " + line);
            if (n == 0) {
                String trailer;
                while ((trailer = readLine(in)) != null && !trailer.isEmpty()) { }
                break;
            }
            if (out.size() + n > MAX_BODY) throw new IOException("请求体超过上限 " + MAX_BODY);
            byte[] buf = new byte[n];
            int off = 0;
            while (off < n) {
                int r = in.read(buf, off, n - off);
                if (r < 0) throw new IOException("chunked body 提前结束");
                off += r;
            }
            out.write(buf);
            readLine(in); // 吃掉 chunk 后的 CRLF
        }
        return out.toByteArray();
    }

    private static byte[] readBody(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(data, read, length - read);
            if (n < 0) break;
            read += n;
        }
        if (read == length) return data;
        byte[] trimmed = new byte[read];
        System.arraycopy(data, 0, trimmed, 0, read);
        return trimmed;
    }

    private void writeJson(OutputStream out, int code, String body) throws IOException {
        writeResponse(out, code, "ok", body, null);
    }

    private void writeResponse(OutputStream out, int code, String reason, String body,
                               String sessionId) throws IOException {
        byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        head.append("Content-Type: application/json; charset=utf-8\r\n");
        head.append("Content-Length: ").append(payload.length).append("\r\n");
        head.append("Connection: close\r\n");
        head.append("Access-Control-Allow-Origin: *\r\n");
        head.append("Access-Control-Allow-Headers: Authorization, Content-Type, Mcp-Session-Id\r\n");
        head.append("Access-Control-Allow-Methods: POST, GET, OPTIONS\r\n");
        if (sessionId != null) head.append("Mcp-Session-Id: ").append(sessionId).append("\r\n");
        head.append("\r\n");
        out.write(head.toString().getBytes(StandardCharsets.UTF_8));
        if (payload.length > 0) out.write(payload);
        out.flush();
    }

    /** 最近调用：只留两条，设置页的「最近调用」直接读它。 */
    public static final class RecentCalls {

        private static final int CAP = 8;
        private static final String[] NAMES = new String[CAP];
        private static final long[] COSTS = new long[CAP];

        private RecentCalls() {}

        public static synchronized void record(String name, long ms) {
            for (int i = CAP - 1; i > 0; i--) {
                NAMES[i] = NAMES[i - 1];
                COSTS[i] = COSTS[i - 1];
            }
            NAMES[0] = name;
            COSTS[0] = ms;
        }

        public static synchronized String[] snapshot() {
            List<String> out = new ArrayList<>();
            for (int i = 0; i < NAMES.length; i++) {
                if (NAMES[i] != null) out.add(NAMES[i] + "\u0000" + COSTS[i]);
            }
            return out.toArray(new String[0]);
        }
    }
}
