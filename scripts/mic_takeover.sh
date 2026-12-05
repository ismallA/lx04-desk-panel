#!/usr/bin/env bash
# 小爱让麦 / 还麦
#
# 背景：LX04 的 MTK audio HAL 不支持并发采集。小爱桌面
# (com.xiaomi.micolauncher) 的唤醒引擎常驻持有麦克风，第三方 App
# 再申请只能拿到静音零帧。推流前必须让它释放，结束后还回去。
#
#   scripts/mic_takeover.sh on     # 让麦：停用小爱桌面
#   scripts/mic_takeover.sh off    # 还麦：恢复小爱桌面
#   scripts/mic_takeover.sh status # 看当前状态
#
# 需要音箱已开 USB 调试且 adb 可用。让麦期间小爱的唤醒词和桌面不可用，
# 这是硬件限制（同一时刻只有一路采集），不是本项目能绕过的。

set -euo pipefail

PKG="com.xiaomi.micolauncher"
ADB="${ADB:-adb}"

usage() {
    echo "用法: $0 {on|off|status}" >&2
    exit 2
}

[[ $# -eq 1 ]] || usage

case "$1" in
    on)
        echo "让麦：停用 $PKG"
        $ADB shell "pm disable-user $PKG" >/dev/null 2>&1 || true
        sleep 2
        left=$($ADB shell "ps | grep -c $PKG" 2>/dev/null | tr -d '\r' || echo 0)
        echo "  小爱残留进程: ${left}"
        echo "  现在可以开始推流（最高 48k 单声道，约 96000 B/s）"
        ;;
    off)
        echo "还麦：恢复 $PKG"
        $ADB shell "pm enable $PKG" >/dev/null 2>&1 || true
        $ADB shell "am start -n $PKG/.module.initialize.IntroMovieActivity" >/dev/null 2>&1 || true
        echo "  小爱已恢复（唤醒词可用）"
        ;;
    status)
        state=$($ADB shell "pm list packages -d | grep -c $PKG" 2>/dev/null | tr -d '\r' || echo 0)
        if [[ "$state" == "0" ]]; then
            echo "小爱桌面：已启用（推流会被静音）"
        else
            echo "小爱桌面：已停用（麦克风可用）"
        fi
        ;;
    *)
        usage
        ;;
esac
