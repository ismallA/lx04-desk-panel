#!/usr/bin/env bash
# Mac 端安装脚本：把 panel_host.py 注册成登录自启的系统服务（launchd）。
#
#   ./scripts/install_mac.sh                    # 自动探测设备 IP（推荐先用这个）
#   ./scripts/install_mac.sh --ip 192.168.8.56  # 固定设备 IP（路由器做了静态租约时用）
#   ./scripts/install_mac.sh --uninstall        # 卸载
#
# 装完以后：Mac 开机/登录 → host 自动启动；进程意外退出 → launchd 5 秒后拉起。
set -euo pipefail

LABEL="com.ismall.lx04-host"
PLIST="$HOME/Library/LaunchAgents/${LABEL}.plist"
LOG="$HOME/Library/Logs/lx04-host.log"
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST_PY="${REPO}/host/panel_host.py"

die() { echo "✗ $*" >&2; exit 1; }
ok()  { echo "✓ $*"; }

# ---------- 参数 ----------
IP=""
UNINSTALL=0
while [ $# -gt 0 ]; do
    case "$1" in
        --ip)        IP="${2:-}"; shift 2 ;;
        --uninstall) UNINSTALL=1; shift ;;
        -h|--help)   sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *)           die "未知参数: $1" ;;
    esac
done

if [ "$UNINSTALL" = "1" ]; then
    launchctl bootout "gui/$(id -u)/${LABEL}" 2>/dev/null || true
    rm -f "$PLIST"
    ok "已卸载（日志保留在 ${LOG}）"
    exit 0
fi

# ---------- 前置检查 ----------
[ -f "${HOST_PY}" ] || die "找不到 $HOST_PY，请在仓库目录里运行本脚本"

PY="$(command -v python3 || true)"
[ -n "${PY}" ] || die "没找到 python3。装一下：xcode-select --install"

"${PY}" - <<'EOF' || die "缺少 sounddevice：${PY} -m pip install --user sounddevice"
import sounddevice
EOF
ok "python3 = ${PY}（sounddevice 可用）"

if [ -e "/Library/Audio/Plug-Ins/HAL/BlackHole2ch.driver" ]; then
    ok "BlackHole 2ch 已安装（麦克风音频出口）"
else
    echo "! 没装 BlackHole 2ch —— 麦克风推流会没有声音出口。"
    echo "  下载：https://existential.audio/blackhole/  或用 Homebrew: brew install blackhole-2ch"
fi

if ! command -v adb >/dev/null 2>&1; then
    echo "! 没找到 adb —— 只有 USB 模式需要它，WiFi 模式不受影响。"
fi

for f in "$HOME/.lx04_deepseek_key" "$HOME/.lx04_ds_user_token"; do
    [ -f "$f" ] || echo "! 缺少 $f（对应的余额/用量会显示为未配置）"
done

# ---------- 生成 LaunchAgent ----------
mkdir -p "$(dirname "$PLIST")" "$(dirname "${LOG}")"

ARGS="<string>${PY}</string><string>$HOST_PY</string>"
if [ -n "$IP" ]; then
    ARGS="$ARGS<string>--direct</string><string>$IP</string>"
fi

launchctl bootout "gui/$(id -u)/${LABEL}" 2>/dev/null || true

cat > "$PLIST" <<PLIST_EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>${LABEL}</string>

    <key>ProgramArguments</key>
    <array>
        $ARGS
    </array>

    <key>WorkingDirectory</key>
    <string>${REPO}</string>

    <!-- 登录就启动；进程意外退出由 launchd 拉起 -->
    <key>RunAtLoad</key>
    <true/>
    <key>KeepAlive</key>
    <true/>
    <key>ThrottleInterval</key>
    <integer>5</integer>

    <key>EnvironmentVariables</key>
    <dict>
        <key>PATH</key>
        <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin</string>
    </dict>

    <key>StandardOutPath</key>
    <string>${LOG}</string>
    <key>StandardErrorPath</key>
    <string>${LOG}</string>
</dict>
</plist>
PLIST_EOF

plutil -lint "$PLIST" >/dev/null || die "plist 格式不对"

# bootout 之后 launchd 需要一点时间真正释放，立刻 bootstrap 会报 EIO(5)
for i in 1 2 3; do
    if launchctl bootstrap "gui/$(id -u)" "$PLIST" 2>/dev/null; then
        break
    fi
    [ "$i" = "3" ] && die "launchctl 加载失败（看 plutil -lint 或 ~/Library/Logs/lx04-host.log）"
    sleep 3
done
sleep 6

STATE="$(launchctl print "gui/$(id -u)/${LABEL}" 2>/dev/null | awk '/state = /{print $3; exit}')"
[ "$STATE" = "running" ] && ok "服务已启动（${LABEL}）" || die "服务状态 = ${STATE:-unknown}，看日志：${LOG}"

echo
echo "  日志：  tail -f ${LOG}"
echo "  重启：  launchctl kickstart -k gui/$(id -u)/${LABEL}"
echo "  卸载：  $0 --uninstall"
echo
tail -5 "${LOG}" | sed 's/^/  /'
