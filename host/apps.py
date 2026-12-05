"""枚举 Mac 上可启动的应用。

只扫 /Applications 和 ~/Applications 两层，够用且快。
刻意不解析 Info.plist —— 我们只需要应用名（用于 `open -a`），不需要 bundle id。
"""

import os
from typing import List

DIRS = [
    "/Applications",
    os.path.expanduser("~/Applications"),
]


def list_apps(extra: List[str] = None) -> List[str]:
    """返回形如 ["Cursor", "Safari"] 的应用名列表，已去重排序。"""
    names = set()
    for d in DIRS:
        if not os.path.isdir(d):
            continue
        try:
            entries = os.listdir(d)
        except PermissionError:
            continue
        for e in entries:
            if e.endswith(".app"):
                names.add(e[:-4])
    if extra:
        names.update(extra)
    return sorted(names, key=str.lower)
