package com.termux.app.mcp;
import com.termux.app.mcp.core.Tool;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.tools.fs.FsToolSet;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 工具层测试：通过 ToolRegistry 真正调 fs_* 工具，外加 ToolContext 的路径越界/高危命令拦截。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FsToolsTest {

    private File root;
    private ToolContext ctx;
    private ToolRegistry reg;

    @Before
    public void setUp() throws Exception {
        root = Files.createTempDirectory("mcp-fs-test").toFile();
        ctx = new ToolContext(null, 12000, 60000, false,
            Collections.singletonList(root.getAbsolutePath()));
        reg = new ToolRegistry();
        new FsToolSet(ctx).register(reg);
    }

    @After
    public void tearDown() {
        deleteTree(root);
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] cs = f.listFiles();
        if (cs != null) for (File c : cs) deleteTree(c);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private String call(String tool, Object... kv) throws Exception {
        Tool t = reg.get(tool);
        assertNotNull("工具未注册: " + tool, t);
        return t.call(args(kv));
    }

    private McpToolSpec.McpError expectError(String tool, Object... kv) {
        try {
            call(tool, kv);
            fail("应当抛 McpError: " + tool);
            return null;
        } catch (McpToolSpec.McpError e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError("抛了非 McpError: " + e, e);
        }
    }

    private String p(String rel) {
        return new File(root, rel).getAbsolutePath();
    }

    // ------------------------------------------------------------ fs_*

    @Test
    public void writeRead_textAppendAndSlice() throws Exception {
        String f = p("a.txt");
        String w = call("fs_write", "path", f, "content", "你好 world");
        Map<String, Object> wm = Json.asObject(Json.parse(w));
        assertEquals(Boolean.FALSE, wm.get("append"));
        assertEquals(12L, wm.get("bytes")); // "你好" 6 字节 + " world" 7 字节

        call("fs_write", "path", f, "content", "!", "append", true);

        String r = call("fs_read", "path", f);
        Map<String, Object> rm = Json.asObject(Json.parse(r));
        assertEquals("text", rm.get("mode"));
        assertEquals("你好 world!", rm.get("content"));

        // 按字节切片：7 字节正好落在字符边界
        String r2 = call("fs_read", "path", f, "offset", 0, "limit", 7);
        Map<String, Object> rm2 = Json.asObject(Json.parse(r2));
        assertEquals("你好 ", rm2.get("content"));
        assertEquals(Boolean.FALSE, rm2.get("cut_char"));
        // 4 字节把一个"好"字切成两半：不出现 U+FFFD，裁掉残字并标记 cut_char
        Map<String, Object> rmCut = Json.asObject(Json.parse(call("fs_read", "path", f, "offset", 0, "limit", 4)));
        assertEquals("你", rmCut.get("content"));
        assertEquals(Boolean.TRUE, rmCut.get("cut_char"));

        // base64 模式
        String r3 = call("fs_read", "path", f, "mode", "base64");
        Map<String, Object> rm3 = Json.asObject(Json.parse(r3));
        assertEquals("base64", rm3.get("mode"));
        assertEquals("你好 world!", new String(Base64.getDecoder().decode((String) rm3.get("content")),
            StandardCharsets.UTF_8));
    }

    @Test
    public void writeRead_binaryAutoBase64() throws Exception {
        String f = p("bin.dat");
        byte[] data = new byte[]{0, 1, 2, 3, 65, 66};
        String b64 = Base64.getEncoder().encodeToString(data);
        call("fs_write", "path", f, "content_base64", b64);
        Map<String, Object> rm = Json.asObject(Json.parse(call("fs_read", "path", f)));
        assertEquals("base64", rm.get("mode"));
        assertEquals(b64, rm.get("content"));
    }

    @Test
    public void write_badBase64_rejected() {
        McpToolSpec.McpError e = expectError("fs_write", "path", p("x.bin"), "content_base64", "!!!notbase64");
        assertEquals(-32602, e.code);
        assertFalse(new File(root, "x.bin").exists());
    }

    @Test
    public void read_missingFile_notFound() {
        McpToolSpec.McpError e = expectError("fs_read", "path", p("nope.txt"));
        assertEquals("not_found", e.kindOrDefault());
    }

    @Test
    public void read_directory_notFound() {
        McpToolSpec.McpError e = expectError("fs_read", "path", root.getAbsolutePath());
        assertEquals("not_found", e.kindOrDefault());
    }

    @Test
    public void mkdirStatList() throws Exception {
        String dir = p("sub/deep");
        Map<String, Object> mk = Json.asObject(Json.parse(call("fs_mkdir", "path", dir)));
        assertEquals(Boolean.TRUE, mk.get("created"));
        // 再建一次返回 created=false
        Map<String, Object> mk2 = Json.asObject(Json.parse(call("fs_mkdir", "path", dir)));
        assertEquals(Boolean.FALSE, mk2.get("created"));

        call("fs_write", "path", p("sub/deep/f1.txt"), "content", "abc");
        call("fs_write", "path", p("sub/f2.txt"), "content", "defg");

        Map<String, Object> st = Json.asObject(Json.parse(call("fs_stat", "path", p("sub/deep/f1.txt"))));
        assertEquals("file", st.get("type"));
        assertNotNull(st.get("size"));

        Map<String, Object> ls = Json.asObject(Json.parse(call("fs_list", "path", p("sub"))));
        List<?> items = (List<?>) ls.get("entries");
        assertEquals(2, items.size());
    }

    @Test
    public void find_matchesGlobAndType() throws Exception {
        call("fs_mkdir", "path", p("d/e"));
        call("fs_write", "path", p("d/one.txt"), "content", "1");
        call("fs_write", "path", p("d/e/two.txt"), "content", "22");
        call("fs_write", "path", p("d/e/three.log"), "content", "333");

        Map<String, Object> r = Json.asObject(Json.parse(
            call("fs_find", "path", p("d"), "pattern", "*.txt", "type", "file")));
        List<?> found = (List<?>) r.get("entries");
        assertEquals(2, found.size());
    }

    @Test
    public void copyMoveDeleteRecursive() throws Exception {
        call("fs_write", "path", p("src.txt"), "content", "hello");
        call("fs_copy", "from", p("src.txt"), "to", p("copy.txt"));
        assertEquals("hello", Json.asObject(Json.parse(call("fs_read", "path", p("copy.txt")))).get("content"));

        call("fs_move", "from", p("copy.txt"), "to", p("moved.txt"));
        assertFalse(new File(root, "copy.txt").exists());
        assertTrue(new File(root, "moved.txt").exists());

        call("fs_mkdir", "path", p("trash/inner"));
        call("fs_write", "path", p("trash/inner/x.txt"), "content", "x");
        // 非空目录不带 recursive 应被拒绝
        McpToolSpec.McpError e = expectError("fs_delete", "path", p("trash"));
        assertNotNull(e);
        assertTrue(new File(root, "trash").exists());

        call("fs_delete", "path", p("trash"), "recursive", true);
        assertFalse(new File(root, "trash").exists());
    }

    @Test
    public void pathEscape_blockedWithOutOfRoot() {
        McpToolSpec.McpError e = expectError("fs_read", "path", root.getAbsolutePath() + "/../outside.txt");
        assertEquals("out_of_root", e.kindOrDefault());
        McpToolSpec.McpError e2 = expectError("fs_write", "path", "/etc/passwd", "content", "x");
        assertEquals("out_of_root", e2.kindOrDefault());
    }

    @Test
    public void checkDangerous_blocksAndAllows() {
        McpToolSpec.McpError e = ctx.blocked("test");
        assertEquals("blocked", e.kindOrDefault());

        List<String> bad = Arrays.asList(
            "rm -rf /", "rm -rf /*", "rm -fr ~", "sudo reboot", "mkfs.ext4 /dev/block/sda",
            "dd if=/dev/zero of=/dev/sda", "find / -delete", "chmod 777 /");
        for (String cmd : bad) {
            try {
                ctx.checkDangerous(cmd);
                fail("应当拦截: " + cmd);
            } catch (McpToolSpec.McpError err) {
                assertEquals("应标记 blocked: " + cmd, "blocked", err.kindOrDefault());
            }
        }
        // 正常命令不拦
        try {
            ctx.checkDangerous("ls -la /sdcard");
            ctx.checkDangerous("rm -rf ./build");
            ctx.checkDangerous("echo hello");
        } catch (McpToolSpec.McpError err) {
            fail("误拦了正常命令: " + err.getMessage());
        }
    }

    @Test
    public void allowDangerous_skipsGuard() throws Exception {
        ToolContext loose = new ToolContext(null, 12000, 60000, true,
            Collections.singletonList(root.getAbsolutePath()));
        loose.checkDangerous("rm -rf /"); // 不抛异常
    }

    @Test
    public void permList_mapsAliases() {
        String[] p = ToolContext.permList("camera,mic,gps");
        List<String> list = new ArrayList<>(Arrays.asList(p));
        assertTrue(list.contains("android.permission.CAMERA"));
        assertTrue(list.contains("android.permission.RECORD_AUDIO"));
        assertTrue(list.contains("android.permission.ACCESS_FINE_LOCATION"));
        assertEquals(0, ToolContext.permList("  ").length);
    }
}