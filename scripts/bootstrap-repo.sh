#!/usr/bin/env bash
# 创建 GitHub 仓库并推送。需要先装 gh 并 gh auth login。
#
#   brew install gh && gh auth login
#   scripts/bootstrap-repo.sh [仓库名] [--public|--private]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

NAME="${1:-lx04-desk-panel}"
VIS="--private"
[[ "${2:-}" == "--public" ]] && VIS="--public"

if ! command -v gh >/dev/null 2>&1; then
  cat <<'EOF'
没有找到 gh CLI。两种做法：

A) 装 gh（推荐）
   brew install gh && gh auth login
   然后 重跑本脚本

B) 手动
   在 GitHub 网页上新建一个空仓库，然后：
     git init
     git add -A
     git commit -m "init: LX04 desk panel"
     git branch -M main
     git remote add origin git@github.com:<你的用户名>/REPO.git
     git push -u origin main
EOF
  exit 1
fi

if [[ ! -d .git ]]; then
  git init -q
fi

if ! git rev-parse --verify HEAD >/dev/null 2>&1; then
  git add -A
  git -c user.name="${GIT_AUTHOR_NAME:-lx04-desk-panel}" \
      -c user.email="${GIT_AUTHOR_EMAIL:-dev@example.com}" \
      commit -q -m "init: LX04 desk panel (mic + app launcher + quota)"
fi

git branch -M main 2>/dev/null || true

gh repo create "$NAME" $VIS --source=. --remote=origin --push
echo
echo "完成："
gh repo view --json url -q .url
