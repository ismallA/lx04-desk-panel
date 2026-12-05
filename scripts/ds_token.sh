#!/usr/bin/env bash
# 从 Chrome 里取 DeepSeek 平台令牌（userToken）并存到 ~/.lx04_ds_user_token
#
#   scripts/ds_token.sh
#
# 前提：
#   1. Chrome 打开着 https://platform.deepseek.com 并且已登录（任意页面都行）
#   2. Chrome 需要允许 AppleScript 执行 JS：
#      菜单栏 视图(View) → 开发者(Developer) → 允许 Apple 事件中的 JavaScript
#      没有这一项就先在 Chrome 设置里打开「开发者模式」
#
# 用途：平台令牌会过期（一般几十天），过期后用量显示不出来，
# 重跑一次这个脚本即可；余额用的是 API Key，不受影响。

set -euo pipefail

TOKEN_FILE="$HOME/.lx04_ds_user_token"

raw=$(osascript -e 'tell application "Google Chrome" to execute front window'"'"'s active tab javascript "localStorage.getItem(\"userToken\")"' 2>/dev/null || true)

tok=$(printf '%s' "$raw" | python3 -c "
import json,sys
s=sys.stdin.read().strip()
if not s:
    sys.exit(0)
try:
    print(json.loads(s).get('value') or '')
except Exception:
    print('')
")

if [[ -z "$tok" ]]; then
    echo "❌ 取不到令牌。检查：" >&2
    echo "   • Chrome 是否打开着 platform.deepseek.com 且已登录" >&2
    echo "   • Chrome 菜单：视图 → 开发者 → 允许 Apple 事件中的 JavaScript" >&2
    exit 1
fi

printf '%s' "$tok" > "$TOKEN_FILE"
chmod 600 "$TOKEN_FILE"
echo "已保存 ${TOKEN_FILE}（${#tok} 字符）"

cd "$(dirname "${BASH_SOURCE[0]}")/../host"
python3 - <<'PY'
import ds_usage
r = ds_usage.fetch_month(use_cache=False)
if r["ok"]:
    print("✅ 验证通过：%s 本月 ¥%.2f，%s tokens" % (r["month"], r["cost"], format(r["tokens"], ",")))
else:
    print("⚠️  保存了令牌但查询失败：%s" % r["note"])
PY
