#!/usr/bin/env python3
"""移除未使用的 import：若 import 的简单名（或静态方法名）未在正文出现，则删除。

保守策略：只删明确无引用的；对静态 import（import static）按成员名判断。
"""
import os, re, sys
BASE=sys.argv[1] if len(sys.argv)>1 else '/workspace/termux-mcp-refactored'
JBASE=os.path.join(BASE,'app/src')

def strip_noise(src):
    src=re.sub(r'/\*.*?\*/',' ',src,flags=re.S)
    src=re.sub(r'//[^\n]*',' ',src)
    src=re.sub(r'"(?:\\.|[^"\\])*"',' ',src)
    src=re.sub(r"'(?:\\.|[^'\\])*'",' ',src)
    return src

removed_total=0
for r,_,fs in os.walk(JBASE):
    for fn in fs:
        if not fn.endswith('.java'): continue
        p=os.path.join(r,fn)
        src=open(p,encoding='utf-8').read()
        lines=src.split('\n')
        # 正文（去 import/package/注释/字符串）
        body='\n'.join(l for l in lines if not l.startswith('import ') and not l.startswith('package '))
        # 不做 strip_noise：宁可因字符串提及而保留，也不误删在用的 import
        kept=[]
        removed=[]
        for l in lines:
            m=re.match(r'\s*import\s+(static\s+)?([\w.]+)\s*;',l)
            if not m:
                kept.append(l); continue
            simple=m.group(2).split('.')[-1]
            if simple=='*':
                kept.append(l); continue
            # 正文里是否用到该标识符
            if re.search(r'\b'+re.escape(simple)+r'\b', body):
                kept.append(l)
            else:
                removed.append(l.strip())
        if removed:
            open(p,'w',encoding='utf-8').write('\n'.join(kept))
            removed_total+=len(removed)
            print(f"{os.path.relpath(p,BASE)}: 移除 {len(removed)} 个")
            for x in removed[:6]: print("   -",x)
print(f"\n共移除 {removed_total} 个未使用 import")
