#!/usr/bin/env bash
# 可复现编译验证：用完整 Android API + androidx 依赖编译所有 mcp 源文件。
set -e
SRC="${1:-/workspace/termux-mcp-refactored}"
AX="$(cat /tmp/androidx.cp)"
rm -rf /tmp/javacheck/out && mkdir -p /tmp/javacheck/out
find "$SRC/app/src/main/java/com/termux/app/mcp" -name '*.java' > /tmp/srcs.txt
find "$SRC/termux-shared/src/main/java/com/termux/shared/mcp" -name '*.java' >> /tmp/srcs.txt
javac -nowarn -proc:none -cp "/tmp/android-all.jar:$AX" -d /tmp/javacheck/out \
  @/tmp/srcs.txt /tmp/javacheck/stubsrc/com/termux/BuildConfig.java
echo "编译验证通过"
