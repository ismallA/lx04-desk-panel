#!/usr/bin/env bash
# 一条龙：编译 APK → 安装 → 授权 → 启动 → 起 host
#
# 用法:
#   scripts/dev.sh              # 全流程
#   scripts/dev.sh --build-only # 只编译
#   scripts/dev.sh --no-host    # 只装，不起 host
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

PKG="com.lx04.panel"
ACTIVITY=".MainActivity"
ADB="${ADB:-adb}"

BUILD_ONLY=0
NO_HOST=0
for arg in "$@"; do
  case "$arg" in
    --build-only) BUILD_ONLY=1 ;;
    --no-host)    NO_HOST=1 ;;
  esac
done

step() { printf '\n\033[1;32m==>\033[0m %s\n' "$*"; }

step "检查 JDK / Gradle"
if ! command -v java >/dev/null 2>&1; then
  echo "缺少 JDK。安装 JDK 17：brew install openjdk@17" >&2
  exit 1
fi

if [[ ! -x ./gradlew ]]; then
  if command -v gradle >/dev/null 2>&1; then
    step "生成 Gradle Wrapper"
    gradle wrapper --gradle-version 8.7
  else
    echo "缺少 gradlew 和 gradle。用 Android Studio 打开本目录一次，或先 brew install gradle" >&2
    exit 1
  fi
fi

step "编译 Debug APK"
./gradlew :app:assembleDebug --console=plain
APK="app/build/outputs/apk/debug/app-debug.apk"
[[ -f "$APK" ]] || { echo "找不到 APK: $APK" >&2; exit 1; }

if [[ "$BUILD_ONLY" == "1" ]]; then
  echo "APK: $APK"
  exit 0
fi

step "检查设备"
if ! $ADB get-state >/dev/null 2>&1; then
  echo "adb 没检测到设备。确认：USB 调试已开、数据线能传数据、音箱上已授权" >&2
  exit 1
fi
$ADB shell getprop ro.product.cpu.abi

step "安装 APK"
$ADB install -r "$APK"

step "授予权限并启动"
$ADB shell pm grant $PKG android.permission.RECORD_AUDIO || true
$ADB shell am start -n "$PKG/$ACTIVITY"

step "配置 adb forward"
$ADB forward tcp:17890 tcp:17890
$ADB forward tcp:17891 tcp:17891

if [[ "$NO_HOST" == "1" ]]; then
  echo "已安装并启动。手动跑 host: python3 host/panel_host.py"
  exit 0
fi

step "启动 Mac 上位机"
exec python3 host/panel_host.py "$@"
