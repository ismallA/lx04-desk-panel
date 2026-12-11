#!/usr/bin/env bash
# WiFi ADB 小工具：不插数据线也能装 APK、跑命令。
#
# 这台设备的官改固件在 /vendor/build.prop 里写死了 service.adb.tcp.port=5555，
# 所以开机 adbd 就监听 TCP，重启也不会丢。
#
#   ./scripts/adb_wifi.sh                  # 连接
#   ./scripts/adb_wifi.sh status           # 看连接状态
#   ./scripts/adb_wifi.sh install x.apk    # 装 APK
#   ./scripts/adb_wifi.sh shell "pm list packages | grep lx04"
#   ./scripts/adb_wifi.sh reboot
set -euo pipefail

IP="${LX04_IP:-}"
if [ -z "$IP" ]; then
    # 依次尝试：环境变量 → host 缓存的设备 IP → 命令行参数
    if [ -f "$HOME/.lx04_device_ip" ]; then
        IP="$(cat "$HOME/.lx04_device_ip")"
    fi
fi
if [ -z "$IP" ]; then
    echo "✗ 不知道音箱 IP。用 LX04_IP=192.168.8.56 $0 或在 Mac App 里先连一次" >&2
    exit 1
fi

SERIAL="$IP:5555"
CMD="${1:-connect}"
[ $# -gt 0 ] && shift

case "$CMD" in
    connect)
        adb connect "$SERIAL"
        adb -s "$SERIAL" getprop ro.product.model
        ;;
    status)
        adb devices -l | grep -E "5555|List of devices" || true
        ;;
    install)
        [ $# -ge 1 ] || { echo "用法: $0 install <apk>" >&2; exit 1; }
        adb -s "$SERIAL" install -r "$1"
        ;;
    shell)
        adb -s "$SERIAL" shell "$@"
        ;;
    reboot)
        adb -s "$SERIAL" reboot
        ;;
    disconnect)
        adb disconnect "$SERIAL"
        ;;
    *)
        sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'
        exit 1
        ;;
esac
