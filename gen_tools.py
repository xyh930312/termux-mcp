#!/usr/bin/env python3
"""从 TermuxToolHost.java 自动提取方法体，生成重构后的 ToolSet 类。

设计：方法体逐字搬运（零手工抄写保证行为等价），只做两类机械变换：
  1) private -> public（供 Tool lambda 调用）
  2) 实例字段访问 -> ctx.字段（context/roots/allowDangerous/defaultTimeoutMs/maxTimeoutMs）

生成物放在 app/src/main/java/com/termux/app/mcp/core/tools/ 下。
原 TermuxToolHost.java 保持不动——直到所有 ToolSet 生成并验证通过才切换分发。
"""
import re, os

SRC = 'app/src/main/java/com/termux/app/mcp/core/TermuxToolHost.java'
OUT = 'app/src/main/java/com/termux/app/mcp/core/tools'

lines = open(SRC, encoding='utf-8').read().split('\n')


def extract_method(start):
    """括号匹配提取完整方法（1-based 行号）。"""
    i = start - 1
    depth = 0
    started = False
    out = []
    j = i
    while j < len(lines):
        line = lines[j]
        out.append(line)
        st = re.sub(r'"(?:\\.|[^"\\])*"', '""', line)
        st = re.sub(r"'(?:\\.|[^'\\])*'", "''", st)
        for ch in st:
            if ch == '{':
                depth += 1
                started = True
            elif ch == '}':
                depth -= 1
        if started and depth == 0:
            break
        j += 1
    return '\n'.join(out)


def method_name(body):
    m = re.match(r'\s*(?:private|public|protected)\s+(?:static\s+)?[\w<>\[\],. ?]+\s+(\w+)\s*\(', body)
    return m.group(1) if m else '???'


# 行号 -> 方法名（从之前的索引固定下来）
LINES = {
    'permList': 1054, 'accentArg': 1072, 'exec': 1092, 'clampTimeout': 1114,
    'checkDangerous': 1129, 'blocked': 1196, 'sessionCreate': 1201, 'sessionList': 1210,
    'requireSession': 1227, 'sessionWrite': 1234, 'sessionRead': 1250,
    'sessionKill': 1256, 'sessionResize': 1264, 'requireFile': 1272,
    'defaultRoots': 1289, 'checkRoot': 1300, 'canonical': 1311,
    'fsRead': 1319, 'fsWrite': 1356, 'fsList': 1384, 'decodeUtf8': 1418,
    'typeOf': 1433, 'lstatSize': 1441, 'fsStat': 1450, 'fsDelete': 1469,
    'deleteTree': 1494, 'fsMove': 1503, 'fsMkdir': 1533, 'execBg': 1543,
    'requireJob': 1558, 'jobLog': 1565, 'jobKill': 1572, 'shellArg': 1582,
    'strList': 1586, 'pkgSearch': 1604, 'startPkgJob': 1633, 'pkgInstall': 1647,
    'pkgRemove': 1655, 'pkgUpgrade': 1663, 'fsFind': 1671, 'copyTree': 1806, 'fsCopy': 1764,
    'netProbe': 1831, 'probeOne': 1858, 'portCheck': 1880, 'archive': 1913,
    'zipTree': 1984, 'httpDownload': 2022, 'hex': 2083, 'tail': 2089,
    'openSettings': 2095, 'sysInfo': 2131, 'logcat': 2181,
}

methods = {}
for name, ln in LINES.items():
    body = extract_method(ln)
    actual = method_name(body)
    if actual != name:
        print(f'警告: 行 {ln} 期望 {name} 实际 {actual}')
    methods[name] = body

# 校验：所有方法都提取成功
for name in LINES:
    if name not in methods or '???' == method_name(methods[name]):
        raise SystemExit(f'提取失败: {name}')

# 保存为中间 JSON 供后续生成器使用
import json
with open('/tmp/methods.json', 'w', encoding='utf-8') as f:
    json.dump(methods, f, ensure_ascii=False, indent=1)

print(f'成功提取 {len(methods)} 个方法，保存到 /tmp/methods.json')
for n in ['fsRead', 'fsFind', 'checkDangerous', 'netProbe']:
    print(f'  {n}: {len(methods[n])} 字符')
