package com.termux.app.mcp.core;
import com.termux.shared.mcp.McpToolSpec;

import java.util.Map;

/**
 * 自注册工具单元：每个工具自带声明（spec）和执行（call）。
 *
 * <p>重构目标：把原来挤在 TermuxToolHost 里的 106 个工具拆成各自独立的类，
 * 加新工具只需新建一个 Tool 实现并注册，不再改 Host 的巨型 switch。</p>
 *
 * <p>这是纯新增抽象，不改动任何现有工具的行为。{@link #call} 的语义与
 * 原 TermuxToolHost.callToolInner 里对应 case 完全一致。</p>
 */
public interface Tool {

    /** 工具声明（名字 / 描述 / 参数 schema），等价于原来 listTools() 里的一个 McpToolSpec。 */
    McpToolSpec spec();

    /**
     * 执行工具，返回给模型的纯文本；失败抛 McpError。
     * 语义等价于原 callToolInner 里对应 case 的返回值。
     */
    String call(Map<String, Object> args) throws McpToolSpec.McpError;

    /** 是否在调用成功后记录路径类参数（由工具自己声明，Host 不再按名称前缀猜）。 */
    default boolean logArgs() {
        return false;
    }

    /** 工具所属分组（fs / session / web / ble / usb / ...），仅用于 UI 分组与 profile 过滤。 */
    default String group() {
        String n = spec().name;
        int i = n.indexOf('_');
        return i > 0 ? n.substring(0, i) : n;
    }
}
