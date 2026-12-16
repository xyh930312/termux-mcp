#!/usr/bin/env python3
"""生成 FsToolSet.java —— 文件类工具集。

方法体从 TermuxToolHost 逐字提取（methods.json），包装成 Tool 实现。
实例字段/方法调用改为 ctx.（因为共享方法都在 ToolContext 里）。
"""
import json, re

methods = json.load(open('/tmp/methods.json', encoding='utf-8'))

# fs 组工具：方法名 -> spec 字段名（Specs.java 里的下划线命名）
FS_TOOLS = [
    ('fsRead', 'fs_read'), ('fsWrite', 'fs_write'), ('fsList', 'fs_list'),
    ('fsStat', 'fs_stat'), ('fsDelete', 'fs_delete'), ('fsMove', 'fs_move'),
    ('fsMkdir', 'fs_mkdir'), ('fsFind', 'fs_find'), ('fsCopy', 'fs_copy'),
]

# 需要改写成 ctx.xxx 的：ToolContext 里的方法 + Host 的字段
CTX_METHODS = {'requireFile','checkRoot','canonical','decodeUtf8','typeOf','lstatSize',
               'deleteTree','copyTree','shellArg','strList','clampTimeout','checkDangerous','blocked',
               'permList','accentArg','requireSession','probeOne','zipTree','hex','tail','defaultRoots'}
FIELDS = {'context','defaultTimeoutMs','maxTimeoutMs','allowDangerous','roots'}

def rewrite(body):
    """把方法身份证换：private->public；ctx 方法/字段调用加 ctx. 前缀。"""
    # private -> public
    body = re.sub(r'^(\s*)private\s+(static\s+)?', r'\1public \2', body, count=1)
    # 去掉 static（实例方法要在 ctx 上调用；静态的保留也行，但统一走 ctx 更安全）
    body = re.sub(r'^(\s*)public\s+static\s+', r'\1public ', body, count=1)
    # 方法调用：ctx.method(  —— 跳过定义行自身和 new 后
    lines = body.split('\n')
    out = []
    for idx, line in enumerate(lines):
        stripped = re.sub(r'"(?:\\.|[^"\\])*"','""',line)  # 屏蔽字符串
        if idx == 0:
            # 定义行：public String fsRead(...) —— 方法名不加 ctx
            out.append(line)
            continue
        # 对共享方法调用加 ctx.
        for m in sorted(CTX_METHODS, key=len, reverse=True):
            stripped2 = re.sub(r'\b'+m+r'\s*\(', f'ctx.{m}(', stripped)
            if stripped2 != stripped:
                # 用同样位置替换原 line（按列对齐风险低，因为只是插前缀）
                line = re.sub(r'\b'+m+r'\s*\(', f'ctx.{m}(', line)
                stripped = stripped2
        # 字段访问加 ctx.
        for fld in FIELDS:
            # 只替换裸字段访问，避免已经 ctx. 的
            line = re.sub(r'(?<![\w.])'+fld+r'\b(?!\s*\()', f'ctx.{fld}', line)
        out.append(line)
    return '\n'.join(out)

# 生成每个工具方法（改写后）
tool_methods = []
for name, _ in FS_TOOLS:
    body = rewrite(methods[name])
    tool_methods.append(body.rstrip())

methods_java = '\n\n'.join(tool_methods)

# 工具声明引用 Specs.java 的静态字段
registrations = '\n'.join(
    f'        reg.register(make(Specs.{spec}, this::{name}));' for name, spec in FS_TOOLS
)

java = f'''package com.termux.app.mcp.core;

import com.termux.app.mcp.Json;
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

/** 文件类工具集（9 个）。方法体由代码生成器从 TermuxToolHost 逐字提取。 */
public final class FsToolSet {{

    public static final String GROUP = "fs";
    private static final int MAX_FILE = ToolContext.MAX_FILE;

    private final ToolContext ctx;

    public FsToolSet(ToolContext ctx) {{ this.ctx = ctx; }}

    public void register(ToolRegistry reg) {{
{registrations}
    }}

    private Tool make(final McpToolSpec spec, final Call call) {{
        return new Tool() {{
            public McpToolSpec spec() {{ return spec; }}
            public String call(Map<String,Object> args) throws McpToolSpec.McpError {{
                return call.run(args);
            }}
            public String group() {{ return GROUP; }}
        }};
    }}

    @FunctionalInterface
    interface Call {{ String run(Map<String,Object> args) throws McpToolSpec.McpError; }}

{methods_java}
}}
'''

# 去掉重复 import
java = java.replace('import com.termux.app.mcp.Json;\n', '')
out = 'app/src/main/java/com/termux/app/mcp/core/FsToolSet.java'
open(out, 'w', encoding='utf-8').write(java)
print(f'生成 {out}: {len(java)} 字符, {len(FS_TOOLS)} 个工具')
