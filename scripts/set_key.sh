#!/usr/bin/env bash
# 一步配置 DeepSeek API Key（输入不回显，写完自动验证余额）
#
#   scripts/set_key.sh            # 交互式：粘贴 key
#   scripts/set_key.sh --check    # 只测试当前 key 能不能用
#   scripts/set_key.sh --remove   # 删掉项目专用 key（回退到读 ~/.hermes/.env）
#
# key 存在 ~/.lx04_deepseek_key（chmod 600），不进仓库。

set -euo pipefail

KEY_FILE="$HOME/.lx04_deepseek_key"
HOST_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../host" && pwd)"

verify() {
    cd "$HOST_DIR"
    python3 - <<'PY'
import sys
try:
    import quota
except Exception as e:
    print("导入 quota 失败:", e); sys.exit(1)
key = quota.load_key()
if not key:
    print("❌ 没有找到任何 key")
    sys.exit(1)
print("找到 key：%s…（%d 字符）" % (key[:6], len(key)))
try:
    info = quota.fetch_balance()
except Exception as e:
    print("❌ 验证失败：%s" % e)
    sys.exit(1)
print("✅ 余额 %s %s，可用=%s" % (info["balance"], info["currency"], info["available"]))
PY
}

case "${1:-}" in
    --check)
        verify
        ;;
    --remove)
        rm -f "$KEY_FILE"
        echo "已删除 $KEY_FILE（host 会回退去读 ~/.hermes/.env）"
        ;;
    "")
        printf '把 DeepSeek API Key 粘贴到这里（输入不回显，回车结束）：'
        read -rs KEY
        echo
        if [[ -z "$KEY" ]]; then
            echo "没输入内容，取消。"
            exit 1
        fi
        if [[ "$KEY" != sk-* ]]; then
            echo "⚠️  key 通常以 sk- 开头，确认一下是不是贴错了（仍会写入）"
        fi
        printf '%s' "$KEY" > "$KEY_FILE"
        chmod 600 "$KEY_FILE"
        unset KEY
        echo "已写入 $KEY_FILE（权限 600）"
        verify
        ;;
    *)
        echo "用法: $0 [--check|--remove]" >&2
        exit 2
        ;;
esac
