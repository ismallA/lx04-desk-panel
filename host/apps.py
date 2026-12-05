"""枚举 Mac 上可启动的应用。

为什么要扫三个根目录 + 一层子目录：

- `/Applications`            你自己装的应用
- `/System/Applications`     Mail、Music、Photos 这类系统应用（macOS 10.15 起从 /Applications 移过来）
- `~/Applications`           拖到用户目录的应用
- 各自的 `Utilities` 子目录   终端、活动监视器等

只取 `.app` 名字就够 —— 启动用的是 `open -a <名字>`，不需要 bundle id。
想临时隐藏某些应用，设环境变量 `LX04_APP_EXCLUDE="Siri,Voice Control"`。
"""

import os
from typing import List, Set

ROOTS = [
    "/Applications",
    "/System/Applications",
    os.path.expanduser("~/Applications"),
]

# 只往下钻一层，够覆盖 Utilities，又不会掉进 .app 包里
MAX_DEPTH = 1


def _collect(root: str, depth: int, names: Set[str]) -> None:
    if depth > MAX_DEPTH:
        return
    try:
        entries = os.listdir(root)
    except (PermissionError, FileNotFoundError):
        return
    for e in entries:
        path = os.path.join(root, e)
        if e.endswith(".app"):
            names.add(e[:-4])
        elif os.path.isdir(path) and not e.startswith("."):
            _collect(path, depth + 1, names)


def list_apps(extra: List[str] = None) -> List[str]:
    """返回形如 ["Cursor", "Safari"] 的应用名列表，已去重排序。"""
    names: Set[str] = set()
    for r in ROOTS:
        _collect(r, 0, names)

    if extra:
        names.update(extra)

    exclude = {x.strip() for x in os.environ.get("LX04_APP_EXCLUDE", "").split(",") if x.strip()}
    names -= exclude

    return sorted(names, key=str.lower)
