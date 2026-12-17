# termux-mcp 架构重构说明

按目标架构把 `app/src/main/java/com/termux/app/mcp/` 从扁平 53 类重组为 `core / tools / infra / ui / server` 五层分包，并引入 `ToolSet` 抽象基类、按职责拆分 dev 域。

## 目标结构对照

| 架构目标 | 落地文件 |
|---|---|
| core/ 工具框架 | `Tool` `ToolRegistry` `ToolContext` `ToolSet`(新) `AllTools` `Specs` `SpecSlim` |
| tools/fs | `FsToolSet` |
| tools/web | `WebToolSet` + `WebOverlayManager`（原 McpWeb） |
| tools/ble | `BleToolSet` + `BleManager`（原 McpBle）+ `GattConn`（连接层） |
| tools/dev | `DevToolSet` + `SystemStateReader` `SensorReader` `LocationReader` `DeviceSetter`(原 McpDev 拆分) + `DevSupport` + `SysToolSet` |
| tools/adb | `AdbToolSet` + `AdbClient`（原 McpAdb） |
| tools/usb | `UsbToolSet` + `UsbSession`（原 McpUsb） |
| tools/session | `SessionToolSet` + `ShellSessions`（原 McpShell） |
| tools/exec | `ExecToolSet` |
| tools/job | `JobToolSet` + `JobManager`（原 McpJobs） |
| tools/pkg | `PkgToolSet` |
| tools/net | `NetToolSet` |
| tools/notify | `NotifyToolSet` + `MediaControl`（媒体控制门面） + `NotifyService`（原 McpNotify） |
| infra/ | `BridgeLog` `SysLog` `StatsStore` `TermuxEnv` 及 `Entry` `CrashFiles` `McpCrash` `AnrWatchdog` `McpPrefs` `McpTunnel` `TunnelLog` `TunnelBeacon` + `tunnel/` |
| ui/ | `McpSettingsActivity`、悬浮窗（`McpIconView` `McpSparkView` `McpToggle` `McpUi`）、保活服务（`McpKeepAliveService` `McpReviveReceiver` `McpBootstrap`）等 |
| server/ | `TermuxMcpServer`（门面） `TermuxToolHost`（分发，只调注册表） |

## 关键改动

1. **ToolSet 抽象基类**（`core/ToolSet.java`）：统一 `make(spec, call)` 与参数解析入口，13 个 `*ToolSet` 继承它，删除各自重复的 `make` / `Call` / `ctx` 样板。`WebToolSet` 覆写 `make` 保留多窗口 select/checkpoint 逻辑。
2. **dev 域职责拆分**：原无状态工具类 `McpDev`（0 个 static 字段）按职责拆成 `SystemStateReader`（电量/温度/CPU/内存/网络/屏幕/音频）、`SensorReader`、`LocationReader`（含 gnss）、`DeviceSetter`，共享叶子辅助收敛到 `DevSupport`；`DeviceState` 保留为 7 入口门面，行为等价。
3. **GattConn / MediaControl**：把 GATT 连接能力、媒体控制按职责分离为独立门面类，工具集按职责调用，实现委托到底层单例。
4. **可见性与引用**：跨包访问的类成员提升为 public；全局修正类名、package、import、AndroidManifest 组件名、`TermuxApplication`/`SettingsActivity` 全限定引用、5 个代码生成脚本。

## 验证结果

- **javac 全量编译通过（0 错误）**：使用完整 Android API（robolectric android-all 14）+ androidx（recyclerview/core/appcompat/annotation）+ BuildConfig stub，对 67 个源文件编译，无错误。
- **静态校验通过**：包声明/目录一致、import 无悬空、无旧包名残留、跨包类与成员可见性正确。
- **工具数一致**：重构前后均注册 106 个工具，各领域数量逐一对应（源码注释里的 119 为历史数字）。

## 构建与崩溃修复记录

- **构建**：搭建 Android SDK（platform 36 / build-tools 36 / NDK 29）后，`./gradlew :app:assembleDebug` 成功，产出 `termux-app_apt-android-7-debug_arm64-v8a.apk`（48MB，v1+v2 签名有效）。构建前修复了沙箱预置的损坏 `/root/.gradle/init.gradle`（已备份为 init.gradle.bak 并移除）。
- **崩溃修复（ActivityNotFoundException）**：首版 APK 点击「MCP 设置」崩溃。根因：重构时 AndroidManifest 组件名写成 `.mcp.ui.McpSettingsActivity`，而 Manifest 的 namespace/package 是 `com.termux`，解析成 `com.termux.mcp.ui.McpSettingsActivity`（少了 `app.`），与代码 `startActivity(com.termux.app.mcp.ui.McpSettingsActivity.class)` 不匹配。已将全部 6 个组件名补上 `app.` 前缀，重新构建并验证：Manifest 注册名、代码引用、dex 中的类三者完全一致。`check_manifest.py` 可复现该校验。

## 第二轮：真正解耦（用户反馈后）

第一轮只是物理摆放，本轮做了实质改动：

1. **static 单例 → 真实例**：`WebOverlayManager` / `BleManager` 的几十个 static 状态字段与全部方法改为实例成员，静态回调类（WatchBridge/Client/Chrome/Downloader / BleManager.Js）改为内部类，通过 `get()` 单例访问；所有调用点改为 `Xxx.get().method()`。现在状态可被实例持有、生命周期可控、可依赖注入。
2. **巨型文件按职责拆分**（方法体真正迁移，非门面）：
   - `McpSettingsActivity` 3309 → 2309 行，日志屏（~960行）拆到 `LogScreen`：持有 owner 引用访问共享 UI 状态。
   - `WebOverlayManager` 2363 → 2131 行，Watch 监听模块拆到 `WebWatcher`。
   - `BleManager` 2761 → 2651 行，SPP 串口模块拆到 `SppLink`。
3. **清理无用 import**：移除 255 个拆分/抽取后遗留的未使用 import。

验证：javac 全量编译 0 错误；`assembleDebug` 构建成功；APK 内 Manifest 组件名、dex 中新类、签名均校验通过。

## 第三轮：逐条修复 review 意见

1. **文档注释**：Tool.java/AllTools.java 119→106；WebToolSet 15→18。
2. **校验脚本**：verify_refactor.py 不再把 `java.util.Map.Entry` 误报为缺 import（排除前置 `.` 的限定用法）；check_manifest.py 只校验 mcp 包组件，原生组件不再误报。
3. **命名统一**：ui/infra 全部去掉 Mcp 前缀（McpSettingsActivity→BridgeSettingsActivity、McpCrash→CrashReporter、McpPrefs→BridgePrefs、McpTunnel→TunnelManager、McpKeepAliveService→KeepAliveService 等 12 个），Manifest/全限定引用/生成脚本同步。
4. **消除全局静态**：
   - BleManager 回调 `INSTANCE.cmd()`/`INSTANCE::scanStart` → 外层实例引用（BleManager.this）；INSTANCE 仅保留 get() 入口。
   - TermuxToolHost 的 CALLS/COSTS/FAILS/ERRORS/LAST_COUNT 收敛到 `ToolStats` 实例，静态门面纯转发。
   - 工具层 DeviceState/SystemStateReader/DeviceSetter/AdbClient/UsbSession/ShellSessions 从静态工具类改为实例类（get() + 实例方法），由能力对象承载状态。
   - 注：Ble/Web 保留 get() 单例入口（Android 进程级单例是场景所需）；TunnelEngine 本就是实例类（由 ToolDependencies 持有，无 get()），回调内的 INSTANCE 自引用已全部清除。
5. **继续拆巨型类**：拆出 SessionsScreen（会话屏）和 GattServerLink（GATT 服务端）。BridgeSettingsActivity 2309→1992、BleManager 2651→2481。
6. **测试**：新增 ToolStatsTest（4）、InstanceInvariantsTest（2）；全量单测 50 个通过。
7. **验证**：javac 0 错误；50 单测通过；assembleDebug 成功；APK Manifest 组件名、8 个新类的 dex、签名全部校验通过。

## 第四轮：BleManager 拆分到底

按用户要求把 BleManager 拆完。新增 4 个职责类（累计 ble 包拆出 8 个）：

| 拆出类 | 职责 | 行数 |
|---|---|---|
| BleAdvertiser | 外设广播 advStart/Stop/State | 105 |
| BlePairing | 适配器/配对/经典蓝牙 | 372 |
| BleScanner | 扫描 scanStart/Stop/devicesText | 130 |
| BleDiscovery | watch/beacons/scanFiltered | 169 |
| BleSecurity | SDP/配对确认/scanEx | 211 |
| BleBridge | 页面桥 exec/Js/JSON 快照 | 372 |
| GattServerLink | GATT 服务端 | 188 |
| SppLink | 串口通信 | 129 |

**BleManager 2761 → 1280 行**（减 54%），保留为 GATT 引擎（connect/read/write/notify/multi* + GATT_CB 同步状态）+ 初始化 + 委托入口。剩余 GATT 方法共享 opLatch/latch/回调等同步状态，保持内聚不再拆——强行拆开会跨对象传递回调状态，风险高、收益低。

所有调用点通过 `mgr.` 引用共享状态/委托方法，对外 API（BleToolSet / GattConn / WebOverlayManager）保持等价。

验证：javac 0 错误；50 单测通过；assembleDebug 成功；APK dex 含全部 8 个新类；Manifest 6 组件、签名均正确。

## 第五轮：infra/ui 按职责归组（不再平铺）

把 infra/(12) 与 ui/(14) 根目录平铺的类按职责归入子包（共移动 21 个类）：

- **infra/log/**（7）：BridgeLog, SysLog, Entry, StatsStore, CrashFiles, CrashReporter, AnrWatchdog —— 日志/崩溃/统计
- **infra/tunnel/**（原6 + 3）：+ TunnelManager, TunnelBeacon, TunnelLog —— 隧道门面/信标/日志
- **infra/ 根**（2）：BridgePrefs, TermuxEnv —— 全局配置与环境（各组共用）
- **ui/settings/**（4）：BridgeSettingsActivity, LogScreen, SessionsScreen, LogAdapter —— 设置页与各屏
- **ui/overlay/**（4）：BridgeUi, IconView, SparkView, ToggleView —— 悬浮窗与绘制
- **ui/service/**（3）：KeepAliveService, ReviveReceiver, Bootstrap —— 保活/唤醒/引导
- **ui/ 根**（3）：BridgeActivity, TermuxWelcome, UsbAttachActivity —— 其它入口 Activity

同步修正全部 package/import/全限定引用、包外（TermuxApplication/SettingsActivity）引用、**AndroidManifest 组件名**（这次用 apkanalyzer 从构建后 APK 反查确认，避免上次漏改导致的 ActivityNotFoundException）。

验证：javac 0 错误；50 单测通过；assembleDebug 成功；APK 内 Manifest 6 组件名与 dex 类一致；签名有效。

## 第六轮：一次改完（review 清单）

先核实真实状态：用户清单里 AdbClient/UsbSession（早已实例化）、119 注释/12 个 Mcp*（已改完）、BleManager 实际 1277 行（非2651）都是旧数据。真正处理的：

1. **反向依赖全消除**（3→0）：
   - TokenStore 抽到 infra，消除 infra/tunnel→server（TunnelBeacon 不再读 TermuxMcpServer）
   - BridgeActivity 移到 tools/web（解开与 WebOverlayManager 的双向依赖）、BridgeUi 移到 infra/ui，消除 tools/web→ui
   - AllTools 移到 tools 层；ToolContext 的 requireSession/requireJob/startPkgJob/accentArg 内联到各 ToolSet，消除 core→tools
2. **无用 import**：逐条编译验证，确认 mcp 包内剩余候选全是误报（`catch`/注解/成员调用），实际已清理干净。
3. **吞异常**：206 个空 catch 里 205 个是 `catch(X ignored){}`（约定俗成的有意忽略），仅 1 个变量名不一致（BleManager PHY 降级）已统一为 ignored。机械加日志会制造海量噪音，故不盲目改。
4. **单测**：新增 ArchitectureTest（6 个），把分层方向/命名/新类存在/无 119 注释固化为断言防回归；总测试 50→56。
5. **WebOverlayManager**：拆出 WebDisplay（窗口外观与页面操作，397 行），2129→1766 行。剩余为多窗口状态机核心（capture/load/showOnUi/mountWeb/Client 回调），共享窗口镜像状态，保持内聚。

验证：javac 0 错误；56 单测通过；assembleDebug 成功；APK Manifest 6 组件名与 dex 类一致（BridgeActivity 已移到 tools/web）；签名有效。

## 第七轮：WebOverlayManager 一次拆完

按用户要求把 WebOverlayManager 彻底拆完。2129 → 883 行（减 58%），拆出 5 个职责类：

| 拆出类 | 职责 | 行数 |
|---|---|---|
| WebDisplay | 窗口外观与页面操作（最小化/模糊/缩放/导航/输入） | 397 |
| WebGeometry | 几何工具（dp/圆角/颜色混合/裁剪） | 227 |
| WebGestures | 拖放缩放手势（resize/pill 拖动/dragListener） | 282 |
| WebPages | 页面信息与导航（back/forward/info/console/downloads） | 90 |
| WebClients | WebView 创建与回调（mountWeb/Client/Chrome/Downloader/handOff） | 398 |

加上之前的 WebWatcher，web 包每个文件都在 90–398 行。剩余 883 行是多窗口状态机核心（capture/load/activate/select/checkpoint/winOf/put* + show/showOnUi + 权限对话框），共享 Win 镜像状态，保持内聚完整。

各职责类持有 owner 引用访问共享窗口状态；对外 API（WebToolSet/BridgeActivity）通过主类委托保持等价。共享字段/方法按需提升为包级可见。

验证：javac 0 错误；56 单测通过（ArchitectureTest 已纳入新类）；assembleDebug 成功；APK dex 含全部 6 个 web 职责类；Manifest 6 组件、签名有效。

## 第八轮：tools 三包按职责归子包

把多轮拆分后平铺的 tools/dev(8)、tools/ble(11)、tools/web(9) 按职责归入子包，中心类与工具入口留根：

- **tools/dev**：`reader/`（SystemStateReader/SensorReader/LocationReader/DevSupport）—— 数据采集；根留 DeviceState 门面/DeviceSetter/DevToolSet/SysToolSet。
- **tools/ble**：`scan/`（BleScanner/BleDiscovery）、`gatt/`（GattConn/GattServerLink/SppLink）、`ctrl/`（BlePairing/BleSecurity/BleAdvertiser）、`bridge/`（BleBridge）；根留 BleManager/BleToolSet。
- **tools/web**：`render/`（WebDisplay/WebGeometry/WebGestures）、`page/`（WebPages/WebWatcher）、`client/`（WebClients）；根留 WebOverlayManager/WebToolSet/BridgeActivity。

跨包协作的成员（owner 状态字段与委托方法）按需提升为 public；修复 import 重建脚本把 Javadoc 注释里的类名误补成 import 的问题（core/Specs、infra/TokenStore、infra/tunnel/TunnelManager 的反向 import 已清除）。每个子包 2–4 个类，职责单一。

验证：javac 0 错误；架构测试期望路径已更新；全量单测 + assembleDebug 见下；Manifest/dex/签名校验通过。

## 第九轮：收尾——状态归位与生命周期对齐

前八轮解决"物理分层/命名/可见性/巨型类拆分"，本轮解决"状态放在谁的生命周期里"：

1. **lastOutput 下沉**：会话输出缓存从 `ToolContext` 移到 `ToolDependencies.lastOutput()`。原来 `reloadHost()`（切高危开关）会 `new TermuxToolHost` → 新 `ToolContext`，会话实体因 deps 共享而存活，但输出缓存随 ctx 重建被清空，`session_read` 读不到历史输出——这是重构引入的功能回归。现在缓存与 `sessions()` 同生命周期，热替换不丢。
2. **JobManager 实例纳管**：静态 `JOBS/SEQ` 改为实例字段，`start/get/all/kill/listJson/logJson/prune` 改为实例方法，由 `ToolDependencies.jobs()` 按需构造复用。`ExecToolSet`/`PkgToolSet`/`JobToolSet` 统一走 `deps.jobs()`；`JobToolSet` 构造新增 deps 参数。任务表不再是进程级静态状态。
3. **SSE 资源纳入 stop 生命周期**：`HttpMcpServer.stop()` 关闭所有 SSE 长连接（逐个 `SseClient.close()` 唤醒读线程）并 `shutdownNow()` 广播线程池；广播线程池改为 `broadcaster()` 懒创建，`restart`（stop→start）后 `notifyToolsChanged` 不再被静默丢弃。
4. **文档/测试口径统一**：`ArchitectureTest` 里无意义的 `TunnelEngine.get()` 断言改为 `JobManager.get()`（TunnelEngine 本就是实例类，无 get 单例）；新增 `sessionOutputOwnedByDependencies`、`jobManagerHasNoStaticTable` 两条防回归断言；`InstanceInvariantsTest` 补 jobs 复用与跨 ctx 状态可见断言。
5. **文档修正**：第三轮"TunnelEngine 单例保留"更正为"TunnelEngine 由 ToolDependencies 持有、无 get()"。

验证：javac 全量编译 0 错误；单测全绿；静态校验与 Manifest 校验通过。

## 第十轮：review 后续点 + 4 个遗留 bug

按 review 清单处理：

1. **lastOutput 归 ShellSessions 管**：不再由 ToolDependencies 暴露可变 Map，改为 `ShellSessions.putOutput/getOutput/removeOutput/retainOutputs` 方法封装；`killSession/killAll` 一并清理输出缓存，避免残留。热替换仍不丢（deps 共享），但外部无法再随意清空。
2. **notifyToolsChanged 加 guard**：`stop()` 后或没有 SSE 订阅者时直接返回，不再懒建空线程池。
3. **SSE stop 立即回收**：`SseClient` 持有 socket 引用，`stop()` 关闭 socket 立即唤醒 `in.read()`（不再依赖 1 秒 soTimeout）；读循环对非停止态的 SocketException 仍上抛。
4. **修 BleBridge.Js.cmd 自递归**：`return cmd(json)` 会遮蔽外层 `BleBridge.cmd` 导致无限递归，改为 `BleBridge.this.cmd(json)`。
5. **修 fs_find / 压缩软链越界**：抽出 `PathGuard.within()`（checkRoot 复用同一判断）；`fs_find` 用 FOLLOW_LINKS 遍历时逐节点按规范路径校验，界外目录 SKIP_SUBTREE；`zipTree` 对软链目标做 withinRoots 校验，界外跳过（`Files.copy` 默认跟随软链会把界外文件打进 zip）。
6. **ShellSession 超时残留加固**：超时后增加宽限期尝试读到 marker 完成同步，避免下次写入读到残留输出造成会话错位；超时提示明确告知用户。
7. **防回归断言**：新增 `bleBridgeJsCmdNotRecursive`、`traversalChecksRootPerNode`，更新状态归属断言。

未改（产品取舍，需用户拍板）：WebView 的 `MIXED_CONTENT_ALWAYS_ALLOW` + `file://` 互访 + JS 桥暴露 BLE/剪贴板（本地调试工具的设计暴露面，收紧会破坏合法用例）；DangerGuard 防手滑口径；公网 + CORS 全开。
