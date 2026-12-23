#!/usr/bin/env bash
# macOS / Linux build-and-install helper for this workspace.
# Usage: ./install.sh <project-folder> [release] [clean]

set -euo pipefail

usage() {
    cat <<'EOF'
Usage: ./install.sh <project-folder> [release] [clean]

Parameters:
  project-folder   Project folder name (required), relative to the workspace root
  release          Build release APK (default: debug)
  clean            Clean before building

Environment overrides:
  JAVA_HOME        JDK to run Gradle (defaults to Android Studio's bundled JBR)
  ANDROID_HOME     Android SDK path (defaults to ~/Library/Android/sdk)
  ADB              adb executable path
  ADB_SERIAL       Device serial to use when multiple devices are connected
                   (ANDROID_SERIAL is also respected)

Examples:
  ./install.sh KuaishouCheckIn
  ./install.sh KuaishouCheckIn release clean
  ADB_SERIAL=192.168.1.23:37045 ./install.sh KuaishouCheckIn
EOF
}

if [ "$#" -eq 0 ]; then
    usage
    exit 1
fi

case "$1" in
    -h|--help|"/?")
        usage
        exit 0
        ;;
esac

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT="$1"
shift

BUILD_TYPE="debug"
DO_CLEAN=0

while [ "$#" -gt 0 ]; do
    arg_lower="$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')"
    case "$arg_lower" in
        release) BUILD_TYPE="release" ;;
        clean) DO_CLEAN=1 ;;
        *)
            echo "[ERROR] Unknown parameter: $1" >&2
            usage >&2
            exit 1
            ;;
    esac
    shift
done

PROJECT_DIR="$SCRIPT_DIR/$PROJECT"
if [ ! -d "$PROJECT_DIR" ]; then
    echo "[ERROR] Project folder not found: $PROJECT" >&2
    exit 1
fi
if [ ! -f "$PROJECT_DIR/gradlew" ]; then
    if [ -f "$PROJECT_DIR/android/gradlew" ]; then
        PROJECT_DIR="$PROJECT_DIR/android"
        echo "       Detected Android subproject: $PROJECT/android"
    else
        echo "[ERROR] gradlew not found in $PROJECT" >&2
        exit 1
    fi
fi

# ---------- Toolchain discovery ----------

JAVA_OK=0
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVA_OK=1
fi
if [ "$JAVA_OK" -eq 0 ]; then
    STUDIO_JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    if [ -x "$STUDIO_JBR/bin/java" ]; then
        export JAVA_HOME="$STUDIO_JBR"
        JAVA_OK=1
    fi
fi
if [ "$JAVA_OK" -eq 0 ] && [ -x /usr/libexec/java_home ]; then
    DETECTED_JAVA_HOME="$(/usr/libexec/java_home -v 17+ 2>/dev/null || true)"
    if [ -n "$DETECTED_JAVA_HOME" ] && [ -x "$DETECTED_JAVA_HOME/bin/java" ]; then
        export JAVA_HOME="$DETECTED_JAVA_HOME"
        JAVA_OK=1
    fi
fi
if [ "$JAVA_OK" -eq 0 ]; then
    echo "[ERROR] No usable JDK found. Install Android Studio (bundled JBR) or set JAVA_HOME." >&2
    exit 1
fi

if [ -z "${ANDROID_HOME:-}" ] && [ -z "${ANDROID_SDK_ROOT:-}" ]; then
    for candidate in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
        if [ -d "$candidate" ]; then
            export ANDROID_HOME="$candidate"
            break
        fi
    done
elif [ -z "${ANDROID_HOME:-}" ]; then
    export ANDROID_HOME="$ANDROID_SDK_ROOT"
fi
if [ -z "${ANDROID_HOME:-}" ] || [ ! -d "$ANDROID_HOME" ]; then
    echo "[ERROR] Android SDK not found. Set ANDROID_HOME (for example ~/Library/Android/sdk)." >&2
    exit 1
fi
export ANDROID_SDK_ROOT="$ANDROID_HOME"

ADB_BIN="${ADB:-}"
if [ -z "$ADB_BIN" ] && [ -x "$ANDROID_HOME/platform-tools/adb" ]; then
    ADB_BIN="$ANDROID_HOME/platform-tools/adb"
fi
if [ -z "$ADB_BIN" ]; then
    ADB_BIN="$(command -v adb || true)"
fi
if [ -z "$ADB_BIN" ] || [ ! -x "$ADB_BIN" ]; then
    echo "[ERROR] adb not found. Install Android SDK Platform-Tools or set ADB." >&2
    exit 1
fi

echo "       Java:   $JAVA_HOME"
echo "       SDK:    $ANDROID_HOME"
echo "       adb:    $ADB_BIN"

# ---------- [1/5] Devices ----------

collect_devices() {
    DEVICE_LIST=""
    OTHER_DEVICES=""
    while IFS= read -r line; do
        [ -n "$line" ] || continue
        # 新版本 adb 的 mDNS 序列号可能含空格，例如
        # "adb-XXXX (2)._adb-tls-connect._tcp\tdevice"；状态取最后一列，
        # 序列号是去掉末尾 "空白+状态" 后的剩余部分。
        state="$(printf '%s' "$line" | awk '{print $NF}')"
        serial="$(printf '%s' "$line" | sed -E 's/[[:space:]]+[^[:space:]]+$//')"
        [ -n "$serial" ] || continue
        if [ "$state" = "device" ]; then
            DEVICE_LIST="${DEVICE_LIST}${serial}"$'\n'
        else
            OTHER_DEVICES="${OTHER_DEVICES}  ${serial} (${state})"$'\n'
        fi
    done <<EOF
$("$ADB_BIN" devices 2>/dev/null | awk 'NR>1 && NF>=2')
EOF
    DEVICE_COUNT="$(printf '%s\n' "$DEVICE_LIST" | awk 'NF {n++} END {print n+0}')"
}

# macOS does not ship GNU timeout; use a small portable wrapper so a stale mDNS
# address cannot make the script hang forever.
run_with_timeout() {
    local seconds="$1"
    shift
    "$@" &
    local cmd_pid=$!
    local waited=0
    while kill -0 "$cmd_pid" 2>/dev/null; do
        if [ "$waited" -ge "$seconds" ]; then
            kill "$cmd_pid" 2>/dev/null || true
            wait "$cmd_pid" 2>/dev/null || true
            return 124
        fi
        sleep 1
        waited=$((waited + 1))
    done
    local rc=0
    wait "$cmd_pid" || rc=$?
    return "$rc"
}

# Wireless devices paired once show up in adb mdns; reconnect without re-pairing.
mdns_reconnect() {
    local addresses addr connected
    addresses="$(run_with_timeout 5 "$ADB_BIN" mdns services 2>/dev/null | awk '/_adb-tls-connect\._tcp/ {print $NF}' || true)"
    if [ -z "$addresses" ]; then
        return 1
    fi
    connected=0
    while IFS= read -r addr; do
        [ -n "$addr" ] || continue
        case "$addr" in
            *:*) ;;
            *) continue ;;
        esac
        echo "       Trying wireless reconnect: $addr"
        if run_with_timeout 8 "$ADB_BIN" connect "$addr" >/dev/null 2>&1; then
            connected=1
        fi
    done <<EOF
$addresses
EOF
    if [ "$connected" -eq 1 ]; then
        sleep 1
        collect_devices
        return 0
    fi
    return 1
}

device_state() {
    "$ADB_BIN" -s "$1" get-state 2>/dev/null || true
}

echo "[1/5] Checking device connection..."
collect_devices
PREFERRED_SERIAL="${ADB_SERIAL:-${ANDROID_SERIAL:-}}"

if [ "$DEVICE_COUNT" -eq 0 ]; then
    echo "       No device connected. Trying adb mDNS auto-reconnect..."
    mdns_reconnect || true
fi

if [ "$DEVICE_COUNT" -eq 0 ]; then
    echo "[ERROR] No authorized device connected." >&2
    if [ -n "$OTHER_DEVICES" ]; then
        echo "        Devices in other states:" >&2
        printf '%s' "$OTHER_DEVICES" >&2
        echo "        Unlock the phone and accept the debugging prompt, or re-pair if unauthorized." >&2
    else
        echo "        Connect by USB or wireless debugging first (adb pair / adb connect)." >&2
        echo "        If the phone was connected before, unlock it, reopen Wireless debugging, then run again." >&2
    fi
    exit 1
fi

DEVICE_ID=""
if [ -n "$PREFERRED_SERIAL" ]; then
    if printf '%s\n' "$DEVICE_LIST" | grep -Fxq "$PREFERRED_SERIAL"; then
        DEVICE_ID="$PREFERRED_SERIAL"
        echo "       Device: $DEVICE_ID (from ADB_SERIAL)"
    else
        echo "[ERROR] Requested device is not connected/authorized: $PREFERRED_SERIAL" >&2
        echo "        Authorized devices:" >&2
        printf '%s' "$DEVICE_LIST" | sed 's/^/          /' >&2
        exit 1
    fi
elif [ "$DEVICE_COUNT" -eq 1 ]; then
    DEVICE_ID="$(printf '%s\n' "$DEVICE_LIST" | sed -n '1p')"
    echo "       Device: $DEVICE_ID"
else
    echo "       Found $DEVICE_COUNT devices:"
    index=0
    while IFS= read -r serial; do
        [ -n "$serial" ] || continue
        index=$((index + 1))
        echo "         [$index] $serial"
    done <<EOF
$DEVICE_LIST
EOF
    printf 'Select device [1-%d]: ' "$DEVICE_COUNT"
    read -r choice || choice=""
    case "$choice" in
        ''|*[!0-9]*)
            echo "[ERROR] Invalid selection." >&2
            exit 1
            ;;
    esac
    if [ "$choice" -lt 1 ] || [ "$choice" -gt "$DEVICE_COUNT" ]; then
        echo "[ERROR] Invalid selection." >&2
        exit 1
    fi
    DEVICE_ID="$(printf '%s\n' "$DEVICE_LIST" | sed -n "${choice}p")"
    echo "       Selected: $DEVICE_ID"
fi

# ---------- [2/5] Build ----------

echo "[2/5] Building $BUILD_TYPE APK..."

PRE_BUILD_HOOK="$PROJECT_DIR/hooks/pre-build.sh"
if [ -f "$PRE_BUILD_HOOK" ]; then
    echo "       [hook] hooks/pre-build.sh"
    (cd "$PROJECT_DIR" && bash "$PRE_BUILD_HOOK" "$BUILD_TYPE")
fi

if [ "$DO_CLEAN" -eq 1 ]; then
    echo "       Cleaning previous build..."
    (cd "$PROJECT_DIR" && bash ./gradlew clean)
fi

if [ "$BUILD_TYPE" = "release" ]; then
    (cd "$PROJECT_DIR" && bash ./gradlew assembleRelease)
else
    (cd "$PROJECT_DIR" && bash ./gradlew assembleDebug)
fi

# 首次构建可能耗时数分钟，期间手机可能休眠断开；安装前再确认一次。
if [ "$(device_state "$DEVICE_ID")" != "device" ]; then
    echo "       Device disconnected during build. Trying adb mDNS auto-reconnect..."
    mdns_reconnect || true
    if ! printf '%s\n' "$DEVICE_LIST" | grep -Fxq "$DEVICE_ID"; then
        if [ -n "$PREFERRED_SERIAL" ] &&
            printf '%s\n' "$DEVICE_LIST" | grep -Fxq "$PREFERRED_SERIAL"; then
            DEVICE_ID="$PREFERRED_SERIAL"
        elif [ "$DEVICE_COUNT" -eq 1 ]; then
            DEVICE_ID="$(printf '%s\n' "$DEVICE_LIST" | sed -n '1p')"
        else
            echo "[ERROR] Device is no longer connected: $DEVICE_ID" >&2
            echo "        Unlock the phone / reopen Wireless debugging, then run the script again." >&2
            exit 1
        fi
        echo "       Reconnected device: $DEVICE_ID"
    fi
fi

# ---------- [3/5] Find APK ----------

echo "[3/5] Finding APK..."
APK_DIR="$PROJECT_DIR/app/build/outputs/apk/$BUILD_TYPE"
APK_PATH=""
if [ -d "$APK_DIR" ]; then
    for candidate in "$APK_DIR"/*.apk; do
        [ -f "$candidate" ] || continue
        if [ -z "$APK_PATH" ] || [ "$candidate" -nt "$APK_PATH" ]; then
            APK_PATH="$candidate"
        fi
    done
fi
if [ -z "$APK_PATH" ]; then
    echo "[ERROR] APK not found in $APK_DIR" >&2
    exit 1
fi
APK_SIZE="$(du -h "$APK_PATH" | awk '{print $1}')"
echo "       APK:  $APK_PATH"
echo "       Size: $APK_SIZE"

# ---------- [4/5] Install ----------

echo "[4/5] Installing APK..."
if ! "$ADB_BIN" -s "$DEVICE_ID" install -r "$APK_PATH"; then
    echo "[ERROR] Install failed." >&2
    echo "        If it failed with INSTALL_FAILED_UPDATE_INCOMPATIBLE, the installed app was signed" >&2
    echo "        with a different key. Uninstall it once, then run this script again." >&2
    exit 1
fi

# ---------- [5/5] Launch ----------

echo "[5/5] Launching app..."
PKG_NAME=""
GRADLE_FILE="$PROJECT_DIR/app/build.gradle.kts"
if [ -f "$GRADLE_FILE" ]; then
    PKG_NAME="$(grep -E '^[[:space:]]*applicationId[[:space:]]*=' "$GRADLE_FILE" \
        | head -n 1 | sed -E 's/.*"([^"]+)".*/\1/' || true)"
fi

if [ -z "$PKG_NAME" ]; then
    echo "       [WARN] Could not read applicationId from app/build.gradle.kts, skipping launch."
else
    if "$ADB_BIN" -s "$DEVICE_ID" shell monkey -p "$PKG_NAME" \
        -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; then
        echo "       App launched: $PKG_NAME"
    else
        echo "       [WARN] Failed to launch app automatically."
    fi
fi

echo
echo "===== Done ====="
echo "Project:  $PROJECT"
echo "Build:    $BUILD_TYPE"
echo "APK:      $APK_PATH"
echo "Device:   $DEVICE_ID"
echo
