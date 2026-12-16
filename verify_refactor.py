#!/usr/bin/env python3
"""重构静态校验：包/目录一致、import 完整、无旧包名残留、跨包成员可见性。"""
import os, re, sys

ROOT = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.abspath(__file__))
MCP = os.path.join(ROOT, 'app/src/main/java/com/termux/app/mcp')

errors, warnings = [], []

def java_files(base):
    return [os.path.join(r,f) for r,_,fs in os.walk(base) for f in fs if f.endswith('.java')]

def strip_noise(src):
    src = re.sub(r'/\*.*?\*/', ' ', src, flags=re.S)
    src = re.sub(r'//[^\n]*', ' ', src)
    src = re.sub(r'"(?:\\.|[^"\\])*"', ' ', src)
    src = re.sub(r"'(?:\\.|[^'\\])*'", ' ', src)
    return src

files = java_files(MCP)
classes = {}
for f in files:
    src = open(f, encoding='utf-8', errors='replace').read()
    m = re.search(r'^package\s+([\w.]+)\s*;', src, re.M)
    pkg = m.group(1) if m else None
    cname = os.path.basename(f)[:-5]
    top = re.search(r'^(public\s+)?(final\s+)?(abstract\s+)?(class|interface|enum)\s+' + re.escape(cname) + r'\b', src, re.M)
    classes[cname] = {'path': f, 'pkg': pkg, 'public': bool(top and top.group(1)), 'src': src, 'code': strip_noise(src)}

# 1) 包/目录一致
for c, i in classes.items():
    rel = os.path.relpath(os.path.dirname(i['path']), os.path.join(ROOT,'app/src/main/java'))
    expect = rel.replace(os.sep,'.')
    if i['pkg'] != expect:
        errors.append(f"[包路径不一致] {c}: {i['pkg']} 应为 {expect}")

# 2) import 的类必须存在
for f in files:
    src = open(f, encoding='utf-8', errors='replace').read()
    for imp in re.findall(r'^import\s+(com\.termux\.app\.mcp\.[\w.]+)\s*;', src, re.M):
        c = imp.split('.')[-1]
        if c not in classes:
            errors.append(f"[悬空import] {os.path.relpath(f,ROOT)}: {imp}")

# 3) 真实代码（去注释/字符串）中跨包使用须有 import 且类 public
for f in files:
    src = open(f, encoding='utf-8', errors='replace').read()
    m = re.search(r'^package\s+([\w.]+)\s*;', src, re.M)
    mypkg = m.group(1) if m else ''
    me = os.path.basename(f)[:-5]
    code = classes[me]['code']
    for c, info in classes.items():
        if c == me or info['pkg'] == mypkg:
            continue
        # 排除全限定/成员引用（如 java.util.Map.Entry 里的 Entry）：前面带 . 的不算裸用
        if not re.search(r'(?<![\w.])'+re.escape(c)+r'\b', code):
            continue
        if not info['public']:
            errors.append(f"[跨包可见性-类] {os.path.relpath(f,ROOT)} 用 {c}，但它是 {info['pkg']} 的非 public 类")
        if f"import {info['pkg']}.{c};" not in src:
            errors.append(f"[缺import] {os.path.relpath(f,ROOT)} 用 {c}，未 import {info['pkg']}.{c}")

# 4) 无旧扁平包名残留
for f in java_files(os.path.join(ROOT,'app/src/main/java')):
    src = open(f, encoding='utf-8', errors='replace').read()
    for imp in re.findall(r'^import\s+(com\.termux\.app\.mcp\.(?!core\.|tools\.|infra\.|ui\.|server\.)[\w]+)\s*;', src, re.M):
        errors.append(f"[旧包名残留] {os.path.relpath(f,ROOT)}: import {imp}")

print(f"扫描 {len(files)} 文件 / {len(classes)} 类")
if warnings:
    print(f"\n--- 警告 {len(warnings)} ---")
    for w in warnings[:40]: print(w)
if errors:
    print(f"\n--- 错误 {len(errors)} ---")
    for e in errors[:150]: print(e)
    print(f"\n共 {len(errors)} 错误（前 150）")
    sys.exit(1)
print("\n✅ 静态校验通过")
