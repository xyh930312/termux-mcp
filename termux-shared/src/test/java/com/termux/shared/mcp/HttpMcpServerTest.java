package com.termux.shared.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** HttpMcpServer 协议层测试：起真 socket 在 127.0.0.1，用假 Host 覆盖鉴权/RPC/错误分支。 */
public class HttpMcpServerTest {

    private static final String TOKEN = "test-token-123";

    private HttpMcpServer server;
    private int port;

    private static final List<McpToolSpec> TOOLS = Arrays.asList(
        new McpToolSpec("echo", "回显", McpToolSpec.NO_ARGS),
        new McpToolSpec("boom", "总是失败", "{\"type\":\"object\",\"properties\":{}}"));

    private final List<String> logs = Collections.synchronizedList(new ArrayList<String>());

    private final McpToolSpec.Host host = new McpToolSpec.Host() {
        @Override public List<McpToolSpec> listTools() {
            return TOOLS;
        }

        @Override public String callTool(String name, Map<String, Object> args)
            throws McpToolSpec.McpError {
            if ("echo".equals(name)) return "echo:" + Json.str(args, "msg", "");
            if ("boom".equals(name)) throw new McpToolSpec.McpError(-32001, "炸了");
            throw new McpToolSpec.McpError(-32601, "未知工具: " + name);
        }

        @Override public String[] recentCalls() {
            return null;
        }
    };

    private final HttpMcpServer.Log log = new HttpMcpServer.Log() {
        @Override public void log(String level, String message) {
            logs.add(level + ":" + message);
        }

        @Override public void callBegin(String tool, String session) {
        }

        @Override public void callEnd(boolean ok, long costMs) {
        }
    };

    private static int freePort() throws IOException {
        try (ServerSocket ss = new ServerSocket(0)) {
            return ss.getLocalPort();
        }
    }

    @Before
    public void setUp() throws Exception {
        port = freePort();
        server = new HttpMcpServer("127.0.0.1", port, TOKEN, host, log);
        server.start();
        // 等 acceptLoop 起来
        long deadline = System.currentTimeMillis() + 3000;
        while (!server.isRunning() && System.currentTimeMillis() < deadline) Thread.sleep(10);
    }

    @After
    public void tearDown() {
        if (server != null) server.stop();
    }

    // ------------------------------------------------------------ HTTP helpers

    private static final class Resp {
        int code;
        String body;
        String sessionId;
    }

    private Resp request(String method, String path, String auth, String body) throws IOException {
        byte[] bodyBytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        head.append("Host: 127.0.0.1:").append(port).append("\r\n");
        head.append("Connection: close\r\n");
        if (auth != null) head.append("Authorization: ").append(auth).append("\r\n");
        if (bodyBytes != null) {
            head.append("Content-Type: application/json\r\n");
            head.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
        }
        head.append("\r\n");
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            s.setSoTimeout(5000);
            OutputStream os = s.getOutputStream();
            os.write(head.toString().getBytes(StandardCharsets.UTF_8));
            if (bodyBytes != null) os.write(bodyBytes);
            os.flush();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            InputStream is = s.getInputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = is.read(buf)) >= 0) bo.write(buf, 0, n);
            String raw = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            int sep = raw.indexOf("\r\n\r\n");
            String headPart = sep >= 0 ? raw.substring(0, sep) : raw;
            String bodyPart = sep >= 0 ? raw.substring(sep + 4) : "";
            String[] lines = headPart.split("\r\n");
            Resp r = new Resp();
            String[] status = lines[0].split(" ");
            r.code = Integer.parseInt(status[1]);
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0 && lines[i].substring(0, c).trim().equalsIgnoreCase("Mcp-Session-Id")) {
                    r.sessionId = lines[i].substring(c + 1).trim();
                }
            }
            r.body = bodyPart;
            return r;
        }
    }

    private Resp rpc(String method, String paramsJson) throws IOException {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\""
            + (paramsJson == null ? "" : ",\"params\":" + paramsJson) + "}";
        return request("POST", "/mcp", "Bearer " + TOKEN, body);
    }

    private static Map<String, Object> obj(String json) {
        return Json.asObject(Json.parse(json));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    // ------------------------------------------------------------ 用例

    @Test
    public void initialize_returnsProtocolAndCapabilities_andSessionHeader() throws Exception {
        Resp r = rpc("initialize", "{}");
        assertEquals(200, r.code);
        assertNotNull("initialize 应当回 Mcp-Session-Id 头（决定日志上下文）", r.sessionId);

        Map<String, Object> res = map(map(Json.parse(r.body)).get("result"));
        assertEquals("2025-06-18", res.get("protocolVersion"));
        assertEquals("termux-mcp", map(res.get("serverInfo")).get("name"));
        Map<String, Object> caps = map(res.get("capabilities"));
        Map<String, Object> tools = map(caps.get("tools"));
        assertEquals(Boolean.TRUE, tools.get("listChanged"));
    }

    @Test
    public void ping_returnsEmptyObject_andNoSessionHeader() throws Exception {
        Resp r = rpc("ping", null);
        assertEquals(200, r.code);
        assertNull(r.sessionId);
        assertTrue(map(Json.parse(r.body)).get("result") instanceof Map);
        assertTrue(map(map(Json.parse(r.body)).get("result")).isEmpty());
    }

    @Test
    public void auth_missingOrWrong_returns401WithKind() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";

        Resp none = request("POST", "/mcp", null, body);
        assertEquals(401, none.code);
        Map<String, Object> err = map(obj(none.body).get("error"));
        assertEquals(-32001L, err.get("code"));
        assertEquals("unauthorized", map(err.get("data")).get("kind"));

        Resp wrong = request("POST", "/mcp", "Bearer nope", body);
        assertEquals(401, wrong.code);
        assertEquals("unauthorized", map(err.get("data")).get("kind"));
        assertTrue("401 应当有日志/计数", server.getFailures() >= 1);
    }

    @Test
    public void toolsList_returnsRegisteredTools_withParsableSchema() throws Exception {
        Resp r = rpc("tools/list", "{}");
        assertEquals(200, r.code);
        Map<String, Object> res = map(map(Json.parse(r.body)).get("result"));
        List<?> list = (List<?>) res.get("tools");
        assertEquals(2, list.size());
        Map<?, ?> first = (Map<?, ?>) list.get(0);
        assertEquals("echo", first.get("name"));
        assertEquals("回显", first.get("description"));
        // inputSchema 原样嵌入，必须是合法 JSON 对象，否则客户端收不到 tools/list
        assertTrue(first.get("inputSchema") instanceof Map);
    }

    @Test
    public void toolsCall_echo_returnsTextContent() throws Exception {
        Resp r = rpc("tools/call", "{\"name\":\"echo\",\"arguments\":{\"msg\":\"你好\"}}");
        assertEquals(200, r.code);
        Map<String, Object> res = map(map(Json.parse(r.body)).get("result"));
        List<?> content = (List<?>) res.get("content");
        Map<?, ?> first = (Map<?, ?>) content.get(0);
        assertEquals("text", first.get("type"));
        assertEquals("echo:你好", first.get("text"));
    }

    @Test
    public void toolsCall_toolError_propagatesCodeKindAndMessage() throws Exception {
        Resp r = rpc("tools/call", "{\"name\":\"boom\",\"arguments\":{}}");
        assertEquals(200, r.code);
        Map<String, Object> err = map(map(Json.parse(r.body)).get("error"));
        assertEquals(-32001L, err.get("code"));
        assertEquals("炸了", err.get("message"));
        assertEquals("failed", map(err.get("data")).get("kind"));
        assertTrue(server.getFailures() >= 1);
    }

    @Test
    public void toolsCall_unknownTool_returnsUnknownToolKind() throws Exception {
        Resp r = rpc("tools/call", "{\"name\":\"nope\",\"arguments\":{}}");
        assertEquals(200, r.code);
        Map<String, Object> err = map(map(Json.parse(r.body)).get("error"));
        assertEquals(-32601L, err.get("code"));
        assertEquals("unknown_tool", map(err.get("data")).get("kind"));
    }

    @Test
    public void unknownRpcMethod_returns32601() throws Exception {
        Resp r = rpc("foo/bar", "{}");
        assertEquals(200, r.code);
        Map<String, Object> err = map(map(Json.parse(r.body)).get("error"));
        assertEquals(-32601L, err.get("code"));
    }

    @Test
    public void notificationWithoutId_returns202() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";
        Resp r = request("POST", "/mcp", "Bearer " + TOKEN, body);
        assertEquals(202, r.code);
    }

    @Test
    public void badJson_returns400ParseError() throws Exception {
        Resp r = request("POST", "/mcp", "Bearer " + TOKEN, "{\"jsonrpc\":\"2.0\",\"id\":1,");
        assertEquals(400, r.code);
        Map<String, Object> err = map(map(Json.parse(r.body)).get("error"));
        assertEquals(-32700L, err.get("code"));
    }

    @Test
    public void emptyBody_returns400() throws Exception {
        Resp r = request("POST", "/mcp", "Bearer " + TOKEN, "");
        assertEquals(400, r.code);
    }

    @Test
    public void healthGet_requiresAuth_andReturnsOkJson() throws Exception {
        assertEquals(401, request("GET", "/health", null, null).code);
        Resp r = request("GET", "/health", "Bearer " + TOKEN, null);
        assertEquals(200, r.code);
        Map<String, Object> m = obj(r.body);
        assertEquals(Boolean.TRUE, m.get("ok"));
        assertNotNull(m.get("requests"));
        assertNotNull(m.get("failures"));
        assertNotNull(m.get("authRejects"));
    }

    @Test
    public void getOtherPath_returns405_andPostUnknownPath_returns404() throws Exception {
        assertEquals(405, request("GET", "/", null, null).code);
        assertEquals(404, request("POST", "/other", "Bearer " + TOKEN, "{}").code);
    }

    @Test
    public void options_returns204() throws Exception {
        assertEquals(204, request("OPTIONS", "/mcp", null, null).code);
    }

    @Test
    public void oversizedContentLength_rejectedWithoutReadingBody() throws Exception {
        int big = 8 * 1024 * 1024 + 1;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            s.setSoTimeout(5000);
            String head = "POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer " + TOKEN
                + "\r\nContent-Length: " + big + "\r\n\r\n";
            s.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String status = br.readLine();
            assertNotNull(status);
            assertTrue("应回 400，实际: " + status, status.contains(" 400 "));
        }
    }

    @Test
    public void tooManyConnections_returns503() throws Exception {
        List<Socket> hold = new ArrayList<>();
        try {
            for (int i = 0; i < 32; i++) {
                Socket s = new Socket();
                s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
                hold.add(s);
            }
            // 等 acceptLoop 把 CONNS 记满
            String status = null;
            long deadline = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < deadline) {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress("127.0.0.1", port), 500);
                    s.setSoTimeout(1000);
                    BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    status = br.readLine();
                    if (status != null && status.contains("503")) break;
                } catch (IOException ignored) {
                }
                Thread.sleep(50);
            }
            assertNotNull("第 33 个连接应当收到 503", status);
            assertTrue("应回 503，实际: " + status, status.contains("503"));
        } finally {
            for (Socket s : hold) {
                try { s.close(); } catch (IOException ignored) {
                }
            }
        }
    }

    @Test
    public void resourcesAndPrompts_listReturnEmptyArrays() throws Exception {
        Resp r1 = rpc("resources/list", "{}");
        assertEquals(200, r1.code);
        Map<String, Object> res1 = map(map(Json.parse(r1.body)).get("result"));
        assertTrue(((List<?>) res1.get("resources")).isEmpty());

        Resp r2 = rpc("prompts/list", "{}");
        assertEquals(200, r2.code);
        Map<String, Object> res2 = map(map(Json.parse(r2.body)).get("result"));
        assertTrue(((List<?>) res2.get("prompts")).isEmpty());
    }
}
