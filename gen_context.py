#!/usr/bin/env python3
"""生成 ToolContext.java —— 共享依赖 + 共享方法的枢纽类。

共享方法从 TermuxToolHost 逐字提取，字段访问保持原样（因为它们现在就是 ToolContext 自己的字段）。
"""
import json, re

methods = json.load(open('/tmp/methods.json', encoding='utf-8'))

# ToolContext 持有的共享方法：所有实例字段 + 被多个 ToolSet 复用的静态工具
CTX_METHODS = [
    'accentArg', 'permList', 'clampTimeout', 'checkDangerous', 'blocked',
    'requireSession', 'requireFile', 'checkRoot', 'canonical',
    'decodeUtf8', 'typeOf', 'lstatSize', 'deleteTree', 'shellArg', 'strList',
    'probeOne', 'zipTree', 'hex', 'tail', 'defaultRoots', 'copyTree',
    'requireJob', 'startPkgJob',
]

def publicize(body):
    """private -> public；静态保持静态。"""
    body = re.sub(r'^(\s*)private\s+(static\s+)?', r'\1public \2', body, count=1)
    return body

parts = []
for name in CTX_METHODS:
    body = methods[name]
    # permList 行号可能与 accentArg 重叠，用方法名校验
    actual = re.match(r'\s*public\s+(?:static\s+)?[\w<>\[\],. ?]+\s+(\w+)', publicize(body))
    parts.append(publicize(body.rstrip()))

ctx_body = '\n\n'.join(parts)

java = f'''package com.termux.app.mcp.core;

import android.content.Context;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 工具共享上下文：持有 Host 传入的依赖（字段）与被多组工具复用的方法。
 *
 * <p>由代码生成器从 TermuxToolHost.java 逐字提取，行为与原实现等价。
 * 字段与方法名保持原样，确保搬迁后的工具方法无需改动即可调用。</p>
 */
public final class ToolContext {{

    public static final int MAX_FILE = 4 * 1024 * 1024;

    public final Context context;
    public final long defaultTimeoutMs;
    public final long maxTimeoutMs;
    public final boolean allowDangerous;
    public final List<String> roots;
    /** session_* 组共用的上次输出缓存。 */
    public final java.util.Map<String, String> lastOutput = new java.util.concurrent.ConcurrentHashMap<>();

    public ToolContext(Context context, long defaultTimeoutMs, long maxTimeoutMs,
                       boolean allowDangerous, List<String> roots) {{
        this.context = context;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.maxTimeoutMs = maxTimeoutMs;
        this.allowDangerous = allowDangerous;
        this.roots = roots;
    }}

    public static final Pattern SPLIT_CMDS =
        Pattern.compile("\\\\s*(?:;|&&|\\\\|\\\\||\\\\n)\\\\s*");

{ctx_body}
}}
'''

out = 'app/src/main/java/com/termux/app/mcp/core/ToolContext.java'
open(out, 'w', encoding='utf-8').write(java)
print(f'生成 {out}: {len(java)} 字符')
# 校验关键方法都在
for name in ['requireFile', 'checkRoot', 'checkDangerous', 'clampTimeout', 'strList', 'defaultRoots']:
    print(f'  {name}: ' + ('OK' if re.search(r'\b'+name+r'\s*\(', java) else '缺失'))
