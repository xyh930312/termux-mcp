# termux-mcp

基于 Termux 的 Android 端 MCP（Model Context Protocol）服务，跑在 App 进程里，用 HTTP + JSON-RPC 暴露 **119 个工具**，覆盖蓝牙、BLE、WebView 悬浮窗、ADB、USB、文件系统与 shell。

## 结构

```
app/src/main/java/com/termux/app/mcp/
├── TermuxMcpServer.java     门面：token、端口、启停、隧道
├── TermuxToolHost.java      分发：注册表优先，未迁移的工具走 switch
├── AllTools.java            装配：把各 ToolSet 注册进 ToolRegistry
├── ToolRegistry.java        名字 → 实现 的映射
├── Tool.java                工具单元接口（spec + call + group）
├── ToolContext.java         横切能力（超时、高危拦截、会话/文件校验）
├── Specs.java               全部工具的声明（名字 / 描述 / JSON Schema）
├── FsTools / SessionTools / ExecTools / JobTools / PkgTools / NetTools / SysTools
├── McpBle / McpWeb / McpAdb / McpUsb   尚未迁移的工具组
└── McpShell / McpJobs / McpTunnel / BridgeLog ...
termux-shared/src/main/java/com/termux/shared/mcp/
├── HttpMcpServer.java       协议层：socket、Bearer 鉴权、RPC 分发
├── McpToolSpec.java         工具描述 + Host 接口
└── Json.java                极简 JSON
```

## 工具分组

| 前缀 | 数量 | 用途 |
|---|---|---|
| `ble_` | 26 | BLE 扫描 / 连接 / 读写 / 通知 / MTU / 多设备 |
| `bt_` | 24 | 蓝牙开关、广播、配对、HID、SPP |
| `web_` | 15 | WebView 悬浮窗：显示、尺寸、导航、注入 JS、下载 |
| `adb_` | 10 | adb 连接、shell、install、push/pull、截屏 |
| `fs_` | 9 | 文件读写、列目录、删除、移动、查找 |
| `usb_` | 9 | USB 枚举、权限、批量/中断传输 |
| `session_` | 6 | 常驻 shell 会话 |
| `pkg_` | 4 | 应用安装 / 卸载 / 查询 |
| `gatt_` | 4 | GATT 服务与特征 |
| `job_` | 3 | 后台任务 |
| 其他 | 9 | `termux_exec` `job_list` `net_probe` `port_check` `http_download` `archive` `logcat` `sys_info` `open_settings` |

## 协议

- 单路径 `POST /mcp`，Bearer token 鉴权，CORS 全开
- 协议版本 `2025-06-18`，能力只有 `tools`
- `Connection: close`，每请求一个 TCP；并发上限 32，超了返回 503
- 工具返回纯文本，包在 `content[0].text`

## 构建

需要 JDK 17 + Android SDK。

```bash
# bootstrap 归档不进 git（30MB × 4），从 Release 下载
mkdir -p app/src/main/cpp
for abi in aarch64 arm i686 x86_64; do
  curl -fL -o app/src/main/cpp/bootstrap-$abi.zip \
    https://github.com/xyh930312/termux-mcp/releases/download/bootstrap-v1/bootstrap-$abi.zip
done

./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/*.apk
```

签名用仓库内的 `app/testkey_untrusted.jks`（测试密钥）；CI 可用 `KEYSTORE_B64` secret 覆盖。

## CI

`.github/workflows/build.yml`：push 到 `main` 或手动触发，自动拉 bootstrap、编译、验签、上传 APK artifact（保留 14 天）。

## 许可

基于 [Termux](https://github.com/termux/termux-app)（GPLv3）修改，见 `LICENSE.md`。
