#!/usr/bin/env python3
"""成员级跨包可见性检查：找出"类 public 但被调用成员是包级私有"的情况。"""
import os, re, sys
BASE = '/workspace/termux-mcp-refactored'
JBASE = os.path.join(BASE,'app/src/main/java/com/termux/app/mcp')

files = [os.path.join(r,f) for r,_,fs in os.walk(JBASE) for f in fs if f.endswith('.java')]

def strip_noise(src):
    src = re.sub(r'/\*.*?\*/',' ',src,flags=re.S)
    src = re.sub(r'//[^\n]*',' ',src)
    src = re.sub(r'"(?:\\.|[^"\\])*"',' ',src)
    src = re.sub(r"'(?:\\.|[^'\\])*'",' ',src)
    return src

# 每个类：pkg、非public顶层成员名集合、public成员名集合
info = {}
for f in files:
    src = open(f,encoding='utf-8',errors='replace').read()
    m = re.search(r'^package\s+([\w.]+)\s*;',src,re.M)
    pkg = m.group(1) if m else ''
    cname = os.path.basename(f)[:-5]
    code = strip_noise(src)
    # 顶层成员声明：行首4空格，形如 [modifiers] Type name( 或 [modifiers] Type name =
    nonpub, pub = set(), set()
    for line in code.split('\n'):
        if not re.match(r'^ {4}\S', line): continue
        s = line.strip()
        # 方法: 找 name( ；字段: 找 name =/;
        mm = re.match(r'^(?:public|private|protected|static|final|volatile|synchronized|abstract|native|transient|strictfp|\s)*?([\w<>\[\],?.]+)\s+(\w+)\s*\(', s)
        mf = re.match(r'^(?:public|private|protected|static|final|volatile|transient|\s)*?([\w<>\[\],?.]+)\s+(\w+)\s*(?:=|;)', s)
        hit = mm or mf
        if not hit: continue
        name = hit.group(2)
        if re.match(r'^public\b', s): pub.add(name)
        elif re.match(r'^(private|protected)\b', s): nonpub.add(name)
        else: nonpub.add(name)  # 包级私有
        # 无论可见性都记入 pub 判断：private 的跨包调用更严重，统一记 nonpub
        if re.match(r'^private\b', s): nonpub.add(name)
    info[cname] = {'pkg':pkg,'nonpub':nonpub,'pub':pub,'path':f}

problems = []
for f in files:
    src = open(f,encoding='utf-8',errors='replace').read()
    m = re.search(r'^package\s+([\w.]+)\s*;',src,re.M)
    mypkg = m.group(1) if m else ''
    me = os.path.basename(f)[:-5]
    code = info[me] and strip_noise(src)
    for c, ci in info.items():
        if c == me or ci['pkg'] == mypkg: continue
        if not re.search(r'\b'+re.escape(c)+r'\b', code): continue
        # 找 Class.member( 或 Class.member 形式
        for member in re.findall(r'\b'+re.escape(c)+r'\.(\w+)', code):
            if member in ci['nonpub'] and member not in ci['pub']:
                problems.append(f"{os.path.relpath(f,BASE)}: {c}.{member}  (成员非public, 定义在 {ci['pkg']}.{c})")

seen=set()
print(f"跨包非public成员调用：{len(problems)} 处")
for p in sorted(set(problems))[:200]: print(p)
