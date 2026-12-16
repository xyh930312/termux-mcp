package com.termux.app.mcp.tools.pkg;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 工具声明：PkgSpecs。 */
public final class PkgSpecs {
    private PkgSpecs() {}

    public static final McpToolSpec pkg_search = new McpToolSpec("pkg_search",
            "在 Termux 仓库里搜包（pkg search），每行是 包名/源、版本、架构；不含包简介。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "query", new Json.Raw(Json.obj("type", "string")),
                    "timeout_ms", new Json.Raw(Json.obj("type", "integer")))),
                "required", new Json.Raw(Json.arr("query"))));

    public static final McpToolSpec pkg_install = new McpToolSpec("pkg_install",
            "装包（pkg install -y），走后台任务，返回 job_id 用 job_log 看进度。不用：只查有没有用 pkg_search；升级已装的用 pkg_upgrade。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "packages", new Json.Raw(Json.obj("type", "array",
                    "items", new Json.Raw(Json.obj("type", "string")))))),
                "required", new Json.Raw(Json.arr("packages"))));

    public static final McpToolSpec pkg_remove = new McpToolSpec("pkg_remove",
            "卸包（pkg uninstall -y），后台任务。",
            Json.obj("type", "object", "properties", new Json.Raw(Json.obj(
                "packages", new Json.Raw(Json.obj("type", "array",
                    "items", new Json.Raw(Json.obj("type", "string")))))),
                "required", new Json.Raw(Json.arr("packages"))));

    public static final McpToolSpec pkg_upgrade = new McpToolSpec("pkg_upgrade",
            "升级已装的包（pkg upgrade -y）；update_only=true 只刷新索引。后台任务。",
            Json.obj("type", "object",
                "properties", new Json.Raw(Json.obj(
                    "update_only", new Json.Raw(Json.obj("type", "boolean"))))));
}
