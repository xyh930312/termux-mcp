package com.termux.app.mcp;
import com.termux.app.mcp.tools.dev.DeviceSetter;
import com.termux.app.mcp.tools.dev.DeviceState;
import com.termux.app.mcp.tools.dev.reader.SystemStateReader;
import org.junit.Test;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

/**
 * 实例不变量测试：确认原静态工具类已改为实例持有（get() 返回稳定单例），
 * 而非每调用一次新建对象。这是"去静态方法风格"重构的核心保证。
 *
 * 注：只触碰 get() 拿引用，不调用任何 Android API，纯 JVM 可跑。
 */
public class InstanceInvariantsTest {

    @Test
    public void singletonsAreStable() {
        assertSame(DeviceSetter.get(), DeviceSetter.get());
        assertSame(SystemStateReader.get(), SystemStateReader.get());
        assertSame(DeviceState.get(), DeviceState.get());
    }

    @Test
    public void singletonsAreNonNull() {
        assertNotNull(DeviceSetter.get());
        assertNotNull(SystemStateReader.get());
        assertNotNull(DeviceState.get());
    }
}
