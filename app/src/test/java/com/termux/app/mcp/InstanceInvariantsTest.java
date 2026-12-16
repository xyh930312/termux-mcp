package com.termux.app.mcp;
import com.termux.app.mcp.tools.ToolDependencies;
import org.junit.Test;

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
        assertNotNull(deps.stats());
        assertNotNull(deps.tunnel());
    }
}
