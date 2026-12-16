#!/usr/bin/env python3
"""一次性生成所有 ToolSet 类。

每个 ToolSet：
  - 持有 ToolContext ctx（构造函数注入）
  - register(ToolRegistry) 把本组工具注册进去
  - 工具方法体从 methods.json 逐字提取

groups: group名 -> [(spec字段名, 实现方法名), ...]
直接内联调用外部模块的（usb/adb/ble/web/job_list），单独生成委托方法。
"""
import json, re

methods = json.load(open('/tmp/methods.json', encoding='utf-8'))

# 有独立实现方法的工具，按组分类
GROUPS = {
    'ExecToolSet': [
        ('termux_exec', 'exec'), ('exec_bg', 'execBg'),
    ],
    'SessionToolSet': [
        ('session_create', 'sessionCreate'), ('session_list', 'sessionList'),
        ('session_write', 'sessionWrite'), ('session_read', 'sessionRead'),
        ('session_kill', 'sessionKill'), ('session_resize', 'sessionResize'),
    ],
    'JobToolSet': [
        ('job_log', 'jobLog'), ('job_kill', 'jobKill'),
    ],
    'PkgToolSet': [
        ('pkg_search', 'pkgSearch'), ('pkg_install', 'pkgInstall'),
        ('pkg_remove', 'pkgRemove'), ('pkg_upgrade', 'pkgUpgrade'),
    ],
    'NetToolSet': [
        ('net_probe', 'netProbe'), ('port_check', 'portCheck'),
        ('archive', 'archive'), ('http_download', 'httpDownload'),
    ],
    'SysToolSet': [
        ('logcat', 'logcat'), ('open_settings', 'openSettings'), ('sys_info', 'sysInfo'),
    ],
}

CTX_METHODS = {'requireFile','checkRoot','canonical','decodeUtf8','typeOf','lstatSize',
               'deleteTree','copyTree','shellArg','strList','clampTimeout','checkDangerous',
               'blocked','permList','accentArg','requireSession','probeOne','zipTree',
               'hex','tail','defaultRoots','requireJob','startPkgJob'}
FIELDS = {'context','defaultTimeoutMs','maxTimeoutMs','allowDangerous','roots','MAX_FILE','lastOutput'}

# 全量 import（多 import 不报错）
IMPORTS = '''import android.content.Context;
import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import java.util.zip.*;
'''

def rewrite(body):
    body = re.sub(r'^(\s*)private\s+(static\s+)?', r'\1public \2', body, count=1)
    # 保留 static 的方法引用前缀处理
    lines = body.split('\n')
    out=[]
    for idx,line in enumerate(lines):
        if idx==0:
            out.append(line); continue
        stripped=re.sub(r'"(?:\\.|[^"\\])*"','""',line)
        for m in sorted(CTX_METHODS,key=len,reverse=True):
            s2=re.sub(r'\b'+m+r'\s*\(',f'ctx.{m}(',stripped)
            if s2!=stripped:
                line=re.sub(r'\b'+m+r'\s*\(',f'ctx.{m}(',line); stripped=s2
        for fld in FIELDS:
            line=re.sub(r'(?<![\w.])'+fld+r'\b(?!\s*\()',f'ctx.{fld}',line)
        out.append(line)
    return '\n'.join(out)

for gname, tools in GROUPS.items():
    meth_java=[]
    regs=[]
    for spec,meth in tools:
        if meth not in methods:
            print(f'警告: {gname} 缺方法 {meth}'); continue
        meth_java.append(rewrite(methods[meth]).rstrip())
        # 无 Map 参数的方法用 lambda 包一层
        sig = methods[meth].split('\n')[0]
        if 'Map<String, Object> args' not in sig and 'Map<String,Object> args' not in sig:
            regs.append(f'        reg.register(make(Specs.{spec}, a -> {meth}()));')
        else:
            regs.append(f'        reg.register(make(Specs.{spec}, this::{meth}));')
    java=f'''package com.termux.app.mcp.core;

{IMPORTS}
/** {gname}：由 gen_all_tools.py 从 TermuxToolHost 逐字提取生成。 */
public final class {gname} {{

    private final ToolContext ctx;
    public {gname}(ToolContext ctx) {{ this.ctx = ctx; }}

    public void register(ToolRegistry reg) {{
{chr(10).join(regs)}
    }}

    private Tool make(final McpToolSpec spec, final Call call) {{
        return new Tool() {{
            public McpToolSpec spec() {{ return spec; }}
            public String call(Map<String,Object> a) throws McpToolSpec.McpError {{ return call.run(a); }}
        }};
    }}
    @FunctionalInterface interface Call {{ String run(Map<String,Object> a) throws McpToolSpec.McpError; }}

{chr(10).join(meth_java)}
}}
'''
    out=f'app/src/main/java/com/termux/app/mcp/core/{gname}.java'
    open(out,'w',encoding='utf-8').write(java)
    print(f'生成 {gname}: {len(tools)} 工具, {len(java)} 字符')
