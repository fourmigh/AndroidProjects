#!/system/bin/sh
# 自研 shell 桥启动脚本（阶段 A：手动 adb 启动）
#
# 电脑侧用法：
#   adb push scripts/start-shellbridge.sh /data/local/tmp/
#   adb shell sh /data/local/tmp/start-shellbridge.sh <宿主包名>
#
# 例：
#   adb shell sh /data/local/tmp/start-shellbridge.sh org.caojun.autoocrtask
#
# 成功后可在 /data/local/tmp/shellbridge.log 查看服务端日志。
set -u

PKG="${1:-}"
if [ -z "$PKG" ]; then
  echo "usage: sh start-shellbridge.sh <host-package>"
  exit 1
fi

APK_PATH="$(pm path "$PKG" 2>/dev/null | sed -n 's/^package://p' | head -n 1)"
if [ -z "$APK_PATH" ]; then
  echo "package not found or no apk: $PKG"
  exit 1
fi

HOST_UID="$(cmd package list packages -U "$PKG" 2>/dev/null | sed -n 's/.*uid:\([0-9][0-9]*\).*/\1/p' | head -n 1)"
if [ -z "$HOST_UID" ]; then
  HOST_UID=-1
fi

AUTHORITY="$PKG.shizuku"
LOG=/data/local/tmp/shellbridge.log

echo "start shell bridge: pkg=$PKG uid=$HOST_UID"
echo "apk=$APK_PATH"
echo "authority=$AUTHORITY"

if command -v setsid >/dev/null 2>&1; then
  setsid env CLASSPATH="$APK_PATH" \
    app_process /system/bin org.caojun.shizuku.server.ShellBridgeServer \
    "$AUTHORITY" "$HOST_UID" "$PKG" >"$LOG" 2>&1 &
else
  nohup env CLASSPATH="$APK_PATH" \
    app_process /system/bin org.caojun.shizuku.server.ShellBridgeServer \
    "$AUTHORITY" "$HOST_UID" "$PKG" >"$LOG" 2>&1 &
fi

echo "started, log: $LOG"