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

    /**
     * JSON-RPC 错误码：-32602 参数错，-32001 工具执行失败，-32601 未知工具。
     *
     * <p>{@code kind} 是比 code 细一层的语义分类：{@code -32001} 同一个码既可能是
     * "被安全策略拦下"，也可能是"文件读不出来"。客户端需要区分"该停下来问人"
     * 还是"换个路径重试"。老调用点不传 kind 时按 code 推断，最终输出到
     * JSON-RPC 的 {@code error.data.kind}，不新增错误码、老客户端不受影响。</p>
     */
    public static final class McpError extends Exception {

        public final int code;

        /** 语义分类：blocked / out_of_root / not_found / invalid_argument / unknown_tool / failed。可为 null。 */
        public final String kind;

        public McpError(int code, String message) {
            this(code, message, null);
        }

        public McpError(int code, String message, String kind) {
            super(message);
            this.code = code;
            this.kind = kind;
        }

        /** 显式 kind 优先；否则按 code 推一个兜底分类，保证每个错误都带 kind。 */
        public String kindOrDefault() {
            if (kind != null) return kind;
            switch (code) {
                case -32602: return "invalid_argument";
                case -32601: return "unknown_tool";
                case -32700: return "parse_error";
                // ADB 域自己的细分码，语义比 -32001 明确，直接映射
                case -32003: return "not_connected";
                case -32004: return "not_found";
                default: return "failed";
            }
        }
    }
}
