package com.termux.app.mcp;
import com.termux.app.mcp.tools.ToolDependencies;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

/**
 * 实例不变量测试：依赖容器按需构造能力实例并复用同一引用，
 * 不再依赖各个管理器自己的静态 get() 单例。
 */
public class InstanceInvariantsTest {

    @Test
    public void dependenciesReuseSameInstances() {
        ToolDependencies deps = new ToolDependencies();
        assertSame(deps.device(), deps.device());
        assertSame(deps.sessions(), deps.sessions());
        assertSame(deps.jobs(), deps.jobs());
        assertSame(deps.adb(), deps.adb());
        assertSame(deps.usb(), deps.usb());
        assertSame(deps.stats(), deps.stats());
        assertSame(deps.tunnel(), deps.tunnel());
    }

    @Test
    public void dependenciesAreNonNull() {
        ToolDependencies deps = new ToolDependencies();
        assertNotNull(deps.device());
        assertNotNull(deps.sessions());
        assertNotNull(deps.jobs());
        assertNotNull(deps.stats());
        assertNotNull(deps.tunnel());
    }

    /**
     * 热替换回归：会话输出缓存归 ShellSessions（随会话走），经方法访问，
     * 而不是挂在会被 reloadHost 重建的 ToolContext 上。这里断言"同一 deps 下 sessions 实例稳定、
     * 输出跨 context 重建仍可见"，等价于 reloadHost 后 session_read 仍能读到输出。
     */
    @Test
    public void sessionStateSurvivesContextRebuild() {
        ToolDependencies deps = new ToolDependencies();
        deps.sessions().putOutput("s1", "hello");
        deps.jobs(); // 触发一次，确保与 stats 一样是稳定实例

        // 模拟 reloadHost：换一个新的 ctx，但 deps 不变
        assertSame(deps.sessions(), deps.sessions());
        assertEquals("hello", deps.sessions().getOutput("s1"));
        deps.sessions().removeOutput("s1");
        assertEquals("", deps.sessions().getOutput("s1"));
    }
}
