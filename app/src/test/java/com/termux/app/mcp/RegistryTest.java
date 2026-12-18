package com.termux.app.mcp;
import com.termux.app.mcp.tools.AllTools;
import com.termux.app.mcp.tools.adb.AdbSpecs;
import com.termux.app.mcp.tools.ble.BleSpecs;
import com.termux.app.mcp.tools.dev.DevSpecs;
import com.termux.app.mcp.tools.dev.SysSpecs;
import com.termux.app.mcp.tools.exec.ExecSpecs;
import com.termux.app.mcp.tools.fs.FsSpecs;
import com.termux.app.mcp.tools.job.JobSpecs;
import com.termux.app.mcp.tools.net.NetSpecs;
import com.termux.app.mcp.tools.notify.NotifySpecs;
import com.termux.app.mcp.tools.pkg.PkgSpecs;
import com.termux.app.mcp.tools.session.SessionSpecs;
import com.termux.app.mcp.tools.usb.UsbSpecs;
import com.termux.app.mcp.tools.web.WebSpecs;
import com.termux.app.mcp.core.Tool;
import com.termux.app.mcp.core.ToolRegistry;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 注册表一致性测试：不用连手机，纯 JVM 跑。
 * 覆盖三件最容易悄悄坏的事：Specs 声明漏注册/重名、schema 不是合法 JSON、SpecSlim 丢工具或弄坏描述。
 */
public class RegistryTest {

    private static final Class<?>[] SPEC_GROUPS = {
        AdbSpecs.class, UsbSpecs.class, BleSpecs.class, WebSpecs.class,
        FsSpecs.class, NetSpecs.class, ExecSpecs.class, SessionSpecs.class,
        JobSpecs.class, PkgSpecs.class, DevSpecs.class, SysSpecs.class, NotifySpecs.class
    };

    private static List<McpToolSpec> declaredSpecs() throws Exception {
        List<McpToolSpec> out = new ArrayList<>();
        for (Class<?> group : SPEC_GROUPS) {
            for (Field f : group.getDeclaredFields()) {
                int mod = f.getModifiers();
                if (Modifier.isStatic(mod) && Modifier.isFinal(mod) && f.getType() == McpToolSpec.class) {
                    McpToolSpec s = (McpToolSpec) f.get(null);
                    assertNotNull(group.getSimpleName() + "." + f.getName() + " 为 null", s);
                    out.add(s);
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    private static ToolRegistry buildRegistry() {
        return AllTools.build(null, 12000, 60000, false, Collections.<String>emptyList(),
            new com.termux.app.mcp.tools.ToolDependencies());
    }

    @Test
    public void specsFieldNamesMatchToolNames_andNoDuplicates() throws Exception {
        List<String> names = new ArrayList<>();
        for (Class<?> group : SPEC_GROUPS) {
            for (Field f : group.getDeclaredFields()) {
                int mod = f.getModifiers();
                if (Modifier.isStatic(mod) && Modifier.isFinal(mod) && f.getType() == McpToolSpec.class) {
                    McpToolSpec s = (McpToolSpec) f.get(null);
                    assertEquals("字段名与工具名不一致: " + f.getName() + " vs " + s.name, f.getName(), s.name);
                    names.add(s.name);
                }
            }
        }
        assertFalse("Specs 里应当有工具声明", names.isEmpty());
        Set<String> uniq = new HashSet<>(names);
        assertEquals("Specs 里有重复工具名", names.size(), uniq.size());
    }

    @Test
    public void everyDeclaredSpecIsRegistered_andNothingExtra() throws Exception {
        List<McpToolSpec> declared = declaredSpecs();
        ToolRegistry reg = buildRegistry();
        Set<String> regNames = reg.names();

        List<String> missing = new ArrayList<>();
        for (McpToolSpec s : declared) {
            if (!regNames.contains(s.name)) missing.add(s.name);
        }
        assertTrue("Specs 里声明了但没注册到注册表: " + missing, missing.isEmpty());
        assertEquals("注册表数量应等于 Specs 声明数", declared.size(), reg.size());
    }

    @Test
    public void everySpec_hasValidSchemaAndDescription() throws Exception {
        for (McpToolSpec s : declaredSpecs()) {
            assertNotNull(s.name);
            assertFalse("工具名为空", s.name.trim().isEmpty());
            assertNotNull("工具 " + s.name + " 没有描述", s.description);
            assertFalse("工具 " + s.name + " 描述为空", s.description.trim().isEmpty());
            Object parsed;
            try {
                parsed = Json.parse(s.inputSchema);
            } catch (Throwable t) {
                throw new AssertionError("工具 " + s.name + " 的 inputSchema 不是合法 JSON: " + t.getMessage(), t);
            }
            Map<String, Object> schema = map(parsed);
            assertEquals("工具 " + s.name + " 的 schema 顶层不是 object", "object", schema.get("type"));
            assertTrue("工具 " + s.name + " 的 schema 缺少 properties",
                schema.get("properties") instanceof Map);
            Object props = schema.get("properties");
            for (String key : map(props).keySet()) {
                Object def = map(props).get(key);
                assertTrue("工具 " + s.name + " 参数 " + key + " 定义不是对象", def instanceof Map);
                Object enumDef = map(def).get("enum");
                if (enumDef != null) {
                    assertTrue("工具 " + s.name + " 参数 " + key + " 的 enum 应为数组", enumDef instanceof List);
                    assertFalse("工具 " + s.name + " 参数 " + key + " 的 enum 为空",
                        ((List<?>) enumDef).isEmpty());
                }
            }
            if (schema.containsKey("required")) {
                Object req = schema.get("required");
                assertTrue("工具 " + s.name + " 的 required 应为数组", req instanceof List);
                for (Object r : (List<?>) req) {
                    assertTrue("工具 " + s.name + " required 里的 " + r + " 不在 properties 中",
                        map(props).containsKey(String.valueOf(r)));
                }
            }
        }
    }

    @Test
    public void slimmedList_keepsAllToolsAndValidSchemas() throws Exception {
        ToolRegistry reg = buildRegistry();
        List<McpToolSpec> slim = reg.list();
        List<McpToolSpec> declared = declaredSpecs();

        assertEquals("瘦身不该丢工具", declared.size(), slim.size());
        Set<String> slimNames = new HashSet<>();
        for (McpToolSpec s : slim) {
            assertTrue("瘦身后出现重复工具: " + s.name, slimNames.add(s.name));
            assertNotNull("瘦身工具 " + s.name + " 描述为 null", s.description);
            assertFalse("瘦身工具 " + s.name + " 描述为空", s.description.trim().isEmpty());
            Map<String, Object> schema = map(Json.parse(s.inputSchema));
            assertEquals("瘦身后 " + s.name + " schema 不再是 object", "object", schema.get("type"));
            assertTrue("瘦身后 " + s.name + " schema 丢了 properties", schema.get("properties") instanceof Map);
        }
        Set<String> declaredNames = new HashSet<>();
        for (McpToolSpec s : declared) declaredNames.add(s.name);
        assertEquals(declaredNames, slimNames);
    }

    @Test
    public void registryLookupByName_returnsSpecBoundTool() throws Exception {
        ToolRegistry reg = buildRegistry();
        Tool t = reg.get("sys_info");
        assertNotNull("sys_info 应当能按名字查到", t);
        assertEquals("sys_info", t.spec().name);
        assertTrue(reg.has("location"));
        assertFalse(reg.has("no_such_tool"));
    }

    @Test
    public void declaredToolNamesSnapshot_isStable() throws Exception {
        // 工具数变了要显式改这里：避免改 Specs / 注册表时悄悄多一个少一个
        assertEquals("注册工具数变了：确认是有意增删后更新本断言", 106, declaredSpecs().size());
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("termux_exec", "exec");
        expected.put("location", "dev");
        expected.put("sensor", "dev");
        expected.put("web_show", "web");
        expected.put("ble_scan", "ble");
        ToolRegistry reg = buildRegistry();
        for (Map.Entry<String, String> e : expected.entrySet()) {
            Tool t = reg.get(e.getKey());
            assertNotNull("关键工具不见了: " + e.getKey(), t);
        }
    }

    @Test
    public void listSnapshotIsCachedUntilRegistrationChanges() throws Exception {
        ToolRegistry reg = buildRegistry();
        List<McpToolSpec> first = reg.list();
        assertSame("未变更注册表时应复用缓存", first, reg.list());

        McpToolSpec extra = new McpToolSpec("zz_extra", "临时测试工具", McpToolSpec.NO_ARGS);
        reg.register(new Tool() {
            @Override public McpToolSpec spec() { return extra; }
            @Override public String call(Map<String, Object> args) { return ""; }
        });
        List<McpToolSpec> second = reg.list();
        assertNotSame("注册新工具后应失效缓存", first, second);
        assertEquals("新工具应进入下一次清单", first.size() + 1, second.size());
    }

    @Test
    public void fsToolsDeclareLogArgsButOtherToolsDoNot() throws Exception {
        ToolRegistry reg = buildRegistry();
        assertTrue("fs_* 应由 Tool.logArgs 声明记录路径", reg.get("fs_read").logArgs());
        assertFalse("非文件工具不应记录路径参数", reg.get("termux_exec").logArgs());
    }
}