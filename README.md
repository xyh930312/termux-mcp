# termux-mcp

基于 Termux 的 Android 端 MCP（Model Context Protocol）服务，跑在 App 进程里，用 HTTP + JSON-RPC 暴露 **106 个工具**，覆盖蓝牙、BLE、WebView 悬浮窗、ADB、USB、文件系统、Shell 与设备能力。

## 结构

```
app/src/main/java/com/termux/app/mcp/
├── core/       工具接口、注册表、上下文、安全守卫、ToolStats、各域 Specs*
├── infra/      日志与崩溃、配置、Token、隧道引擎、UI 基础组件
├── server/     进程门面 TermuxMcpServer、工具宿主 TermuxToolHost
├── tools/      AllTools、ToolDependencies 及 13 个 ToolSet
│   ├── adb/ usb/ fs/ net/ session/ job/ exec/ pkg/
│   ├── ble/    BleManager + scan/gatt/ctrl/bridge 子包
│   ├── web/    WebOverlayManager + render/page/client 子包 + BridgeActivity
│   ├── dev/    DeviceState/DeviceSetter/SysToolSet + reader 子包
│   └── notify/
└── ui/         settings/ overlay/ service/ 及入口 Activity

termux-shared/src/main/java/com/termux/shared/mcp/
├── HttpMcpServer.java       协议层：socket、Bearer 鉴权、RPC 分发
├── McpToolSpec.java         工具描述 + Host 接口
└── Json.java                极简 JSON
```

## 工具分组

全部 106 个工具由 `AllTools.build()` 装配进 `ToolRegistry`，`TermuxToolHost` 只负责停用过滤、查表和统计分发：

| 前缀/域 | 说明 |
|---|---|
| `fs_` | 文件读写、列目录、删除、移动、查找、压缩 |
| `ble_` / `bt_` / `gatt_` | BLE 扫描/连接/GATT、经典蓝牙、广播、配对、SPP、GATT 服务端 |
| `web_` | WebView 悬浮窗：显示、尺寸、导航、注入 JS、下载、多窗口 |
| `adb_` | ADB over USB：连接、shell、install、push/pull、截屏 |
| `usb_` | USB 枚举、权限、控制/批量/中断传输 |
| `session_` / `job_` / `termux_exec` / `exec_bg` | 常驻 shell、后台任务与一次性命令 |
| `pkg_` | 应用安装 / 卸载 / 查询 / 升级 |
| 其他 | `net_probe` `port_check` `archive` `http_download` `logcat` `open_settings` `sys_info` `dev_state` `dev_set` `sensor` `clip` `location` `app_fg` `notify` `media` |

## 协议

- 单路径 `POST /mcp`，Bearer token 鉴权，CORS 全开
- 协议版本 `2025-06-18`，能力：`tools`（支持 `notifications/tools/list_changed`）、`resources`、`prompts`
- `GET /mcp` + `Accept: text/event-stream` 可订阅工具列表变更通知；带 `_meta.progressToken` 的 `tools/call` 通过 SSE 推送 `notifications/progress`
- `Connection: close`，每请求一个 TCP；并发上限 32，超了返回 503
- 工具返回纯文本，包在 `content[0].text`

## 构建

需要 JDK 17 + Android SDK。

```bash
mkdir -p app/src/main/cpp
for abi in aarch64 arm i686 x86_64; do
  curl -fL -o app/src/main/cpp/bootstrap-$abi.zip \
    https://github.com/xyh930312/termux-mcp/releases/download/bootstrap-v1/bootstrap-$abi.zip
done

./gradlew :app:assembleRelease -PfullAbis
# 产物：app/build/outputs/apk/release/*.apk
```

签名用仓库内的 `app/testkey_untrusted.jks`（测试密钥）；CI 可用 `KEYSTORE_B64` secret 覆盖。

## CI

`.github/workflows/build.yml`：push 到 `main` 或 tag `v*` 时自动拉 bootstrap、编译、验签、上传 artifact；tag 触发会创建 GitHub Release。

## 校验

```bash
python3 verify_refactor.py
python3 check_manifest.py
./gradlew :app:testDebugUnitTest :termux-shared:testDebugUnitTest
```

## 许可

基于 [Termux](https://github.com/termux/termux-app)（GPLv3）修改，见 `LICENSE.md`。
