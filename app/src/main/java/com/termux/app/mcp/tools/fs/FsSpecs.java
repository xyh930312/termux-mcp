package com.termux.app.mcp.tools.fs;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：FsSpecs。 */
public final class FsSpecs {
    private FsSpecs() {}

    public static final McpToolSpec fs_read = new McpToolSpec("fs_read",
            "读文件。mode=auto 按 UTF-8 解码，内容含 NUL 字节时改返回 base64；要强制二进制请传 mode=base64。不用：要整目录列表用 fs_list；远程文件用 http_download。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "mode", new Json.Raw(Json.obj("type", "string", "enum", new Json.Raw(Json.arr("auto", "text", "base64")))),
                    "offset", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "limit", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_write = new McpToolSpec("fs_write",
            "写文件，默认覆盖。用：内容已在手里、路径确定。不用：追加请传 append=true；二进制必须走 content_base64，传成别的字段会写出 0 字节。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "content", new Json.Raw(Json.obj("type", "string")),
                    "content_base64", new Json.Raw(Json.obj("type", "string")),
                    "append", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_list = new McpToolSpec("fs_list",
            "列目录（单层），用 lstat，符号链接不会被当成它指向的文件。不用：要找深层文件用 fs_find；只看单个路径属性用 fs_stat。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "limit", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_stat = new McpToolSpec("fs_stat",
            "看路径属性：类型、大小、权限、mtime。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_delete = new McpToolSpec("fs_delete",
            "删除文件或空目录；recursive=true 时才递归删目录。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "recursive", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_move = new McpToolSpec("fs_move",
            "移动或重命名；目标存在时需 overwrite=true。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "from", new Json.Raw(Json.obj("type", "string")),
                    "to", new Json.Raw(Json.obj("type", "string")),
                    "overwrite", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("from", "to"))));

    public static final McpToolSpec fs_mkdir = new McpToolSpec("fs_mkdir",
            "建目录，parents=true 等价于 mkdir -p。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string")),
                    "parents", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("path"))));

    public static final McpToolSpec fs_find = new McpToolSpec("fs_find",
            "按 glob、大小、修改时间在目录里找文件，最大深度默认 6，结果按时间倒序。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "path", new Json.Raw(Json.obj("type", "string", "description", "起点目录，默认 ~")),
                    "pattern", new Json.Raw(Json.obj("type", "string", "description", "glob，如 *.log、a*.txt")),
                    "max_depth", new Json.Raw(Json.obj("type", "integer", "minimum", 1)),
                    "type", new Json.Raw(Json.obj("type", "string", "enum", new Json.Raw(Json.arr("file", "dir", "any")))),
                    "min_size", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "max_size", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "newer_than_minutes", new Json.Raw(Json.obj("type", "integer", "minimum", 0)),
                    "limit", new Json.Raw(Json.obj("type", "integer", "minimum", 1)))),
                "required", new Json.Raw(Json.arr("pattern"))));

    public static final McpToolSpec fs_copy = new McpToolSpec("fs_copy",
            "复制文件或整个目录（默认不覆盖，覆盖请传 overwrite=true）。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "from", new Json.Raw(Json.obj("type", "string")),
                    "to", new Json.Raw(Json.obj("type", "string")),
                    "overwrite", new Json.Raw(Json.obj("type", "boolean")))),
                "required", new Json.Raw(Json.arr("from", "to"))));
}
