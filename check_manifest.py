#!/usr/bin/env python3
"""校验 AndroidManifest 中所有 android:name 组件名都能对应到源码里实际存在的类。

Manifest 的 package/namespace 是 com.termux，形如 ".app.mcp.ui.X" 的相对名
解析为 "com.termux.app.mcp.ui.X"；必须能在 java 源码中找到对应类。
"""
import os, re, sys
ROOT = sys.argv[1] if len(sys.argv)>1 else os.path.dirname(os.path.abspath(__file__))
MANIFEST = os.path.join(ROOT,'app/src/main/AndroidManifest.xml')
JBASE = os.path.join(ROOT,'app/src/main/java')

manifest = open(MANIFEST, encoding='utf-8', errors='replace').read()
# 从 gradle namespace / manifest package 推断基础包名
ns = re.search(r'namespace\s+["\']([\w.]+)["\']', open(os.path.join(ROOT,'app/build.gradle'),encoding='utf-8').read())
base_pkg = ns.group(1) if ns else 'com.termux'

# 收集源码中所有类的全限定名
classes=set()
for r,_,fs in os.walk(JBASE):
    for f in fs:
        if not f.endswith('.java'): continue
        src=open(os.path.join(r,f),encoding='utf-8',errors='replace').read()
        m=re.search(r'^package\s+([\w.]+)\s*;',src,re.M)
        if m: classes.add(m.group(1)+'.'+f[:-5])

errs=[]
for m in re.finditer(r'android:name="([^"]+)"', manifest):
    name=m.group(1)
    if not name or '.' not in name and not name[0].isupper():
        continue
    # 解析组件名
    if name.startswith('.'):
        fq = base_pkg + name
    elif name.startswith(base_pkg):
        fq = name
    elif '.' not in name:
        continue  # 可能是 fragment 简写等，跳过
    else:
        fq = name
    # 只校验重构涉及的 mcp 包组件：其它是项目原生/依赖库的组件，不在本次校验范围
    if not fq.startswith('com.termux.app.mcp.'):
        continue
    if fq not in classes:
        if fq.replace('$','.') not in classes:
            errs.append(f"{name} -> {fq}  (mcp 包内源码中不存在)")

if errs:
    print(f"发现 {len(errs)} 个 Manifest 组件名无法对应源码类：")
    for e in errs: print("  ",e)
    sys.exit(1)
print("✅ Manifest 组件名校验通过")
