#!/usr/bin/env python3
"""按职责把类移入子包：移动文件 + 改 package + 全量重建 import + publicize 指定成员。
用法：python3 group_subpkgs.py <config.json>
"""
import os, re, json, sys

BASE = '/workspace/termux-mcp-refactored'
JBASE = os.path.join(BASE, 'app/src/main/java')
MCP = os.path.join(JBASE, 'com/termux/app/mcp')

cfg = json.load(open(sys.argv[1], encoding='utf-8'))
MOVES = cfg['moves']        # {简单类名: '相对com/termux/app/mcp的子包路径'}
PUBLICIZE = cfg.get('publicize', {})  # {简单类名: [成员名...]}

def newpkg(sub):
    return 'com.termux.app.mcp.' + sub.replace('/', '.') if sub else 'com.termux.app.mcp'

# --- 1) publicize：把包级成员改 public（供跨包访问）---
for cname, members in PUBLICIZE.items():
    p = None
    for r, _, fs in os.walk(MCP):
        if cname + '.java' in fs:
            p = os.path.join(r, cname + '.java'); break
    if not p:
        print("WARN publicize 找不到", cname); continue
    lines = open(p, encoding='utf-8').read().split('\n')
    changed = 0
    for i, l in enumerate(lines):
        m = re.match(r'^    (?!private|public|protected|@|//|/\*|\*)(\S.*?\b(' + '|'.join(re.escape(x) for x in members) + r')\s*[=(;])', l)
        if m:
            lines[i] = '    public ' + l[4:]
            changed += 1
    open(p, 'w', encoding='utf-8').write('\n'.join(lines))
    print(f"publicize {cname}: {changed} 处")

# --- 2) 移动文件 + 改 package ---
for cname, sub in MOVES.items():
    src = None
    for r, _, fs in os.walk(MCP):
        if cname + '.java' in fs:
            src = os.path.join(r, cname + '.java'); break
    if not src:
        print("WARN move 找不到", cname); continue
    s = open(src, encoding='utf-8').read()
    s = re.sub(r'^package\s+[\w.]+\s*;', 'package ' + newpkg(sub) + ';', s, count=1, flags=re.M)
    dst_dir = os.path.join(MCP, sub) if sub else MCP
    os.makedirs(dst_dir, exist_ok=True)
    if src != os.path.join(dst_dir, cname + '.java'):
        open(os.path.join(dst_dir, cname + '.java'), 'w', encoding='utf-8').write(s)
        os.remove(src)
    print(f"move {cname} -> {sub or '.'}")

# --- 3) 建立类索引（移动后）---
classes = {}
for r, _, fs in os.walk(JBASE):
    for f in fs:
        if f.endswith('.java'):
            src = open(os.path.join(r, f), encoding='utf-8', errors='replace').read()
            m = re.search(r'^package\s+([\w.]+)\s*;', src, re.M)
            classes[f[:-5]] = ((m.group(1) if m else '') + '.' + f[:-5])

# --- 4) 全量重建 import（保守：先删 mcp import，再按词匹配补）---
alljava = []
for r, _, fs in os.walk(JBASE):
    for f in fs:
        if f.endswith('.java'):
            alljava.append(os.path.join(r, f))

for p in alljava:
    src = open(p, encoding='utf-8').read()
    m = re.search(r'^package\s+([\w.]+)\s*;', src, re.M)
    mypkg = m.group(1) if m else ''
    me = os.path.basename(p)[:-5]
    # 删除所有 mcp 内部 import
    src2 = re.sub(r'^import\s+com\.termux\.app\.mcp\.[\w.]+\s*;\s*\n', '', src, flags=re.M)
    # 正文（含字符串，保守匹配）
    body = '\n'.join(l for l in src2.split('\n') if not l.startswith('package '))
    add = set()
    for c, fq in classes.items():
        if c == me or fq.rsplit('.', 1)[0] == mypkg:
            continue
        if re.search(r'(?<![\w.])' + re.escape(c) + r'\b', body):
            add.add(fq)
    if add:
        lines = src2.split('\n')
        idx = next(i for i, l in enumerate(lines) if l.startswith('package '))
        lines[idx+1:idx+1] = [f'import {x};' for x in sorted(add)]
        src2 = '\n'.join(lines)
    if src2 != src:
        open(p, 'w', encoding='utf-8').write(src2)

print("迁移与 import 重建完成")
