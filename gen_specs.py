#!/usr/bin/env python3
"""从 listTools() 提取所有 McpToolSpec 声明，生成 Specs.java。

每个 spec 逐字提取，包装成 public static final McpToolSpec <name>。
保证工具清单（名字/描述/schema）与原版完全一致。
"""
import re

SRC = 'app/src/main/java/com/termux/app/mcp/core/TermuxToolHost.java'
s = open(SRC, encoding='utf-8').read()
lines = s.split('\n')

def extract_spec(start_line):
    """从 t.add(new McpToolSpec( 开始，括号匹配到结尾 );"""
    i = start_line - 1
    buf = []
    depth = 0
    started = False
    j = i
    while j < len(lines):
        line = lines[j]
        buf.append(line)
        st = re.sub(r'"(?:\\.|[^"\\])*"', '""', line)
        for ch in st:
            if ch == '(':
                depth += 1
                started = True
            elif ch == ')':
                depth -= 1
        if started and depth == 0:
            break
        j += 1
    return '\n'.join(buf), j + 1

specs = {}  # tool_name -> Java 字段声明
j = 0
while j < len(lines):
    m = re.search(r't\.add\(new McpToolSpec\("([a-z0-9_]+)"', lines[j])
    if m:
        name = m.group(1)
        block, nxt = extract_spec(j + 1)
        # 去掉 t.add( 前缀和 ); 后缀，提取 new McpToolSpec(...) 内部
        # block 形如:  t.add(new McpToolSpec("name",
        #                 "desc", schema));
        # 转成: new McpToolSpec("name", "desc", schema)
        inner = block.strip()
        inner = re.sub(r'^t\.add\(', '', inner)
        inner = re.sub(r'\);\s*$', '', inner)
        specs[name] = inner
        j = nxt
    else:
        j += 1

print(f'提取到 {len(specs)} 个 spec')

# 生成 Specs.java —— 每个工具一个静态字段
fields = []
for name, expr in specs.items():
    # expr 形如 new McpToolSpec("fs_read", "desc", Json.obj(...))
    fields.append(f'    public static final McpToolSpec {name} = {expr};')

java = '''package com.termux.app.mcp.core;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

/** 所有工具声明，逐字提取自原 TermuxToolHost.listTools()，保证清单等价。 */
public final class Specs {

''' + '\n\n'.join(fields) + '\n}\n'

out = 'app/src/main/java/com/termux/app/mcp/core/Specs.java'
open(out, 'w', encoding='utf-8').write(java)
print(f'生成 {out}: {len(java)} 字符')

# 列出 fs 组的 spec 字段名，供 gen_fs 使用
fs = [n for n in specs if n.startswith('fs_')]
print('fs 组 spec 字段:', ', '.join(fs))
