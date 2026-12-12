package com.termux.shared.mcp;

import java.util.List;
import java.util.Map;

/** 一个工具的描述；具体执行交给宿主的 {@link Host}。 */
public final class McpToolSpec {

    public final String name;
    public final String description;
    /** 输入参数的 JSON Schema 字符串。 */
    public final String inputSchema;

    public McpToolSpec(String name, String description, String inputSchema) {
        this.name = name;
        this.description = description;
        this.inputSchema = inputSchema;
    }

    public static final String NO_ARGS = "{\"type\":\"object\",\"properties\":{}}";

    /** 工具宿主：服务端只依赖这一层，不关心工具怎么实现。 */
    public interface Host {

        List<McpToolSpec> listTools();

        /** 执行工具，返回给模型的纯文本。失败抛 {@link McpError}。 */
        String callTool(String name, Map<String, Object> args) throws McpError;

        /** 最近调用记录（工具名 + 耗时 ms），给设置页用，没有就返回 null。 */
        String[] recentCalls();
    }

    /** JSON-RPC 错误码：-32602 参数错，-32001 工具执行失败，-32601 未知工具。 */
    public static final class McpError extends Exception {

        public final int code;

        public McpError(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
