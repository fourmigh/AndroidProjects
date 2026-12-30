#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# 从 go.mod 固定的 mihomo 版本编译 libcore.aar（gomobile bind）。
# 产物：mihomo/libs/libcore.aar（不入库）。需要：Go 1.26+、gomobile、Android NDK。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
GO_DIR="$ROOT/mihomo/src/main/golang"
OUT_DIR="$ROOT/mihomo/libs"
OUT_AAR="$OUT_DIR/libcore.aar"
MIHOMO_VERSION="$(awk '/github.com\/metacubex\/mihomo/ {print $2; exit}' "$GO_DIR/go.mod")"
TARGETS="${GOMBILE_TARGETS:-android/arm64,android/arm,android/amd64}"
ANDROID_API="${ANDROID_API:-26}"

export PATH="$HOME/.local/go/bin:$HOME/go/bin:$PATH"
export GOPROXY="${GOPROXY:-https://goproxy.cn,direct}"
export GOSUMDB="${GOSUMDB:-sum.golang.google.cn}"
# gomobile 生成的 Java 源码含中文注释；Windows 中文环境 javac 默认按 GBK 读取会编译失败
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Dfile.encoding=UTF-8}"

# gomobile 需要 javac（Go 编译完成后调用 javac 生成 Java 绑定）
if [[ -z "${JAVA_HOME:-}" && -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
if [[ -n "${JAVA_HOME:-}" ]]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi
command -v javac >/dev/null || { echo "javac not found; set JAVA_HOME to a JDK 17+" >&2; exit 1; }

command -v go >/dev/null || { echo "go not found (install Go 1.24+ or add it to PATH)" >&2; exit 1; }
command -v gomobile >/dev/null || {
  echo "gomobile not found; run: go install golang.org/x/mobile/cmd/gomobile@latest golang.org/x/mobile/cmd/gobind@latest" >&2
  exit 1
}

if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  if [[ -n "${ANDROID_HOME:-}" && -d "$ANDROID_HOME/ndk" ]]; then
    ANDROID_NDK_HOME="$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
  fi
fi
[[ -n "${ANDROID_NDK_HOME:-}" && -d "$ANDROID_NDK_HOME" ]] || { echo "Android NDK not found; set ANDROID_NDK_HOME" >&2; exit 1; }
export ANDROID_NDK_HOME

echo "mihomo: $MIHOMO_VERSION"
echo "NDK:    $ANDROID_NDK_HOME"
echo "target: $TARGETS (androidapi $ANDROID_API)"

mkdir -p "$OUT_DIR"
cd "$GO_DIR"
# 固定版本 mihomo 源码位于 ./mihomo-src（go.mod replace），含 Android 适配补丁
[[ -f "$GO_DIR/mihomo-src/listener/sing_tun/server_android.go" ]] || {
  echo "missing patched mihomo source: $GO_DIR/mihomo-src" >&2; exit 1
}
go mod download

gomobile bind \
  -v \
  -target "$TARGETS" \
  -androidapi "$ANDROID_API" \
  -tags "with_gvisor" \
  -trimpath \
  -ldflags "-s -w" \
  -javapkg "org.caojun.mihomokit" \
  -o "$OUT_AAR" \
  ./core

echo "built: $OUT_AAR"
