package com.termux.app.mcp;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 架构约束测试：把分层方向和命名规范固化成断言，防止后续改动把反向依赖加回来。
 * 纯 JVM 跑（只读源码文本），不需要 Android。
 */
public class ArchitectureTest {

    // gradle 单测工作目录是 app/ 模块根，兼容从项目根运行的情况
    private static final String SRC = resolveSrc();

    private static String resolveSrc() {
        String[] candidates = {
            "src/main/java/com/termux/app/mcp",              // app/ 模块根（gradle 默认）
            "app/src/main/java/com/termux/app/mcp",          // 项目根
        };
        for (String c : candidates) {
            if (new File(c).isDirectory()) return c;
        }
        return candidates[0];
    }

    private List<File> javaFiles(String dir) {
        List<File> out = new ArrayList<>();
        File root = new File(SRC, dir);
        assertTrue("源码目录不存在（工作目录不对）: " + root.getPath(), root.isDirectory());
        collect(root, out);
        assertFalse("源码目录里没有 java 文件: " + root.getPath(), out.isEmpty());
        return out;
    }

    private void collect(File dir, List<File> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) collect(f, out);
            else if (f.getName().endsWith(".java")) out.add(f);
        }
    }

    private String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("读文件失败: " + f, e);
        }
    }

    /** core 不得依赖 tools（装配器 AllTools 已移到 tools 层）。 */
    @Test
    public void coreDoesNotDependOnTools() {
        for (File f : javaFiles("core")) {
            assertFalse("core 不得 import tools: " + f.getName(),
                read(f).contains("import com.termux.app.mcp.tools."));
        }
    }

    /** infra 不得依赖 server（token 已抽到 infra/TokenStore）。 */
    @Test
    public void infraDoesNotDependOnServer() {
        for (File f : javaFiles("infra")) {
            assertFalse("infra 不得 import server: " + f.getName(),
                read(f).contains("import com.termux.app.mcp.server."));
        }
    }

    /** tools/web 不得依赖 ui（BridgeActivity/BridgeUi 已移出 ui）。 */
    @Test
    public void webDoesNotDependOnUi() {
        for (File f : javaFiles("tools/web")) {
            assertFalse("tools/web 不得 import ui: " + f.getName(),
                read(f).contains("import com.termux.app.mcp.ui."));
        }
    }

    /** 不得残留 Mcp* 旧命名文件。 */
    @Test
    public void noLegacyMcpPrefixFileNames() {
        for (File f : javaFiles(".")) {
            assertFalse("残留 Mcp* 旧命名: " + f.getName(), f.getName().startsWith("Mcp"));
        }
    }

    /** 新拆出的职责类都应存在。 */
    @Test
    public void extractedRoleClassesExist() {
        String[] expected = {
            "tools/ble/gatt/SppLink.java", "tools/ble/gatt/GattServerLink.java",
            "tools/ble/ctrl/BleAdvertiser.java", "tools/ble/ctrl/BlePairing.java",
            "tools/ble/scan/BleScanner.java", "tools/ble/scan/BleDiscovery.java",
            "tools/ble/ctrl/BleSecurity.java", "tools/ble/bridge/BleBridge.java",
            "tools/web/page/WebWatcher.java", "tools/web/render/WebDisplay.java",
            "tools/web/render/WebGeometry.java", "tools/web/render/WebGestures.java",
            "tools/web/page/WebPages.java", "tools/web/client/WebClients.java",
            "tools/dev/reader/SystemStateReader.java",
            "tools/dev/reader/SensorReader.java", "tools/dev/reader/LocationReader.java",
            "tools/dev/DeviceSetter.java", "ui/settings/LogScreen.java",
            "ui/settings/SessionsScreen.java", "infra/TokenStore.java",
            "core/ToolStats.java",
        };
        for (String rel : expected) {
            assertTrue("缺少拆出的类: " + rel, new File(SRC, rel).exists());
        }
    }

    /** 注释里不得再写旧的 119 工具数。 */
    @Test
    public void noStaleToolCountInComments() {
        for (File f : javaFiles(".")) {
            String src = read(f);
            assertFalse("残留过时的 119 工具注释: " + f.getName(),
                src.contains("119 个工具") || src.contains("119个工具"));
        }
    }

    /** 重构收尾：规格声明已迁到各工具包，core 不再保留 Specs*。 */
    @Test
    public void specDeclarationsLiveWithTools() {
        String[] stale = {"Specs.java", "SpecsAdb.java", "SpecsBle.java", "SpecsDev.java",
            "SpecsExec.java", "SpecsFs.java", "SpecsUsb.java", "SpecsWeb.java"};
        for (String name : stale) {
            assertFalse("core 残留旧 Specs: " + name, new File(SRC, "core/" + name).exists());
        }
        String[] domain = {
            "tools/adb/AdbSpecs.java", "tools/ble/BleSpecs.java", "tools/web/WebSpecs.java",
            "tools/usb/UsbSpecs.java", "tools/fs/FsSpecs.java", "tools/net/NetSpecs.java",
            "tools/exec/ExecSpecs.java", "tools/session/SessionSpecs.java",
            "tools/job/JobSpecs.java", "tools/pkg/PkgSpecs.java",
            "tools/dev/DevSpecs.java", "tools/dev/SysSpecs.java", "tools/notify/NotifySpecs.java"
        };
        for (String rel : domain) {
            assertTrue("缺少域规格声明: " + rel, new File(SRC, rel).exists());
        }
    }

    /** 重构收尾：管理器不再各自暴露隐式静态 .get() 单例。 */
    @Test
    public void noHiddenManagerSingletons() {
        String[] bad = {
            "BleManager.get()", "WebOverlayManager.get()", "AdbClient.get()",
            "UsbSession.get()", "ShellSessions.get()", "DeviceState.get()",
            "DeviceSetter.get()", "SystemStateReader.get()", "ToolStats.get()",
            "JobManager.get()"
        };
        for (File f : javaFiles(".")) {
            String src = read(f);
            for (String b : bad) {
                assertFalse("残留隐藏单例 " + b + ": " + f.getName(), src.contains(b));
            }
        }
    }

    /** 热替换不变量：会话输出缓存放 ShellSessions（随会话走），不放会被重建的 ToolContext。 */
    @Test
    public void sessionOutputOwnedByDependencies() {
        String ctx = read(new File(SRC, "core/ToolContext.java"));
        assertFalse("lastOutput 不得留在 ToolContext（reloadHost 重建 ctx 会丢会话输出）",
            ctx.contains("lastOutput ="));
        String ss = read(new File(SRC, "tools/session/ShellSessions.java"));
        assertTrue("lastOutput 应由 ShellSessions 持有", ss.contains("lastOutput ="));
        assertTrue("输出缓存必须经方法访问", ss.contains("putOutput(") && ss.contains("getOutput("));
        String deps = read(new File(SRC, "tools/ToolDependencies.java"));
        assertFalse("ToolDependencies 不应直接暴露可变 Map", deps.contains("lastOutput()"));
        assertTrue("jobs 应由 ToolDependencies 持有", deps.contains("jobs()"));
    }

    /** 任务表不再是进程级静态：JobManager 的实例字段由 deps 管理。 */
    @Test
    public void jobManagerHasNoStaticTable() {
        String src = read(new File(SRC, "tools/job/JobManager.java"));
        assertFalse("任务表不得是静态字段", src.contains("static final Map<String, Job> JOBS"));
    }

    /** BLE JS 桥的 cmd 必须显式委托外层实例，裸 return cmd(json) 会无限自递归。 */
    @Test
    public void bleBridgeJsCmdNotRecursive() {
        String src = read(new File(SRC, "tools/ble/bridge/BleBridge.java"));
        assertFalse("Js.cmd 不得裸调用 cmd(json)（会栈溢出）", src.contains("return cmd(json);"));
        assertTrue("Js.cmd 应显式委托 BleBridge.this.cmd", src.contains("BleBridge.this.cmd(json)"));
    }

    /** 遍历工具（fs_find / 压缩）必须逐节点做越界判断，防软链指向白名单外。 */
    @Test
    public void traversalChecksRootPerNode() {
        String finder = read(new File(SRC, "tools/fs/FsFinder.java"));
        assertTrue("fs_find 应对遍历节点做 withinRoots 校验", finder.contains("withinRoots("));
        String files = read(new File(SRC, "core/ToolFiles.java"));
        assertTrue("zipTree 应对软链目标做 withinRoots 校验", files.contains("withinRoots("));
        String guard = read(new File(SRC, "core/PathGuard.java"));
        assertTrue("PathGuard 应提供 within 判断供复用", guard.contains("static boolean within("));
    }
}
