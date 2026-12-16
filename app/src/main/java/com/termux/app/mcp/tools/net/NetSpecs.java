package com.termux.app.mcp.tools.net;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：NetSpecs。 */
public final class NetSpecs {
    private NetSpecs() {}

    public static final McpToolSpec net_probe = new McpToolSpec("net_probe",
            "并发探多个 URL：状态码、耗时、重定向目标。验隧道、测站点通不通都用它。不用：要响应正文用 http_download；测端口通不通用 port_check。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "urls", new Json.Raw(Json.obj("type", "array",
                        "items", new Json.Raw(Json.obj("type", "string")))),
                    "url", new Json.Raw(Json.obj("type", "string", "description", "单个地址时的简写")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr())));

    public static final McpToolSpec port_check = new McpToolSpec("port_check",
            "测本机（或指定主机）端口能不能连上，含 connect 耗时。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "ports", new Json.Raw(Json.obj("type", "array",
                        "items", new Json.Raw(Json.obj("type", "integer")))),
                    "port", new Json.Raw(Json.obj("type", "integer", "description", "单个端口时的简写")),
                    "host", new Json.Raw(Json.obj("type", "string", "description", "默认 127.0.0.1")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr())));

    public static final McpToolSpec archive = new McpToolSpec("archive",
            "压缩/解压：.tar / .tar.gz / .tgz / .zip。action=compress 传 out，action=extract 传 to。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "action", new Json.Raw(Json.obj("type", "string", "enum", new Json.Raw(Json.arr("compress", "extract")))),
                    "path", new Json.Raw(Json.obj("type", "string", "description", "要压缩的源，或要解压的包")),
                    "out", new Json.Raw(Json.obj("type", "string", "description", "压缩产物路径")),
                    "to", new Json.Raw(Json.obj("type", "string", "description", "解压目标目录")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("action", "path"))));

    public static final McpToolSpec http_download = new McpToolSpec("http_download",
            "下载文件到指定路径，自动重试，可校验 sha256，写失败不留半截文件。不用：只探活用 net_probe；下完不解压，要解压接 archive。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "url", new Json.Raw(Json.obj("type", "string")),
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "sha256", new Json.Raw(Json.obj("type", "string")),
                    "retries", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("url", "path"))));
}
