"""枚举 Mac 上可启动的应用，并给出**中文显示名**。

两个要点：

1. **本地化**：macOS 在 Finder 里显示的是本地化名字（VoiceMemos → 语音备忘录），
   存在 `Contents/Resources/zh_CN.lproj/InfoPlist.strings` 的 `CFBundleDisplayName` 里。
   启动仍然用 `.app` 的包名（`open -a VoiceMemos`），所以 name / label 必须分开。

2. **厂商前缀合并**：同一家的产品（Adobe 一堆、Microsoft 一堆、Blackmagic 一堆）在
   小屏上会把厂商名重复刷屏。若某个前缀被 ≥3 个应用共享，就从显示名里剥掉，
   并按厂商排队，让它们挨在一起。

扫的目录：
- `/Applications`、`/System/Applications`、`~/Applications` 及其一层 `Utilities` 子目录

想临时隐藏某些应用，设 `LX04_APP_EXCLUDE="Siri,Voice Control"`。
"""

import json
import os
import plistlib
import subprocess
from typing import Dict, List, Set

ROOTS = [
    "/Applications",
    "/System/Applications",
    os.path.expanduser("~/Applications"),
]
MAX_DEPTH = 1

CACHE_PATH = os.path.expanduser("~/.cache/lx04_app_labels.json")
VENDOR_MIN = 3          # 至少 3 个应用共享才算"厂商前缀"
LOCALES = ("zh_CN", "zh-Hans", "zh")


def _collect(root: str, depth: int, out: Dict[str, str]) -> None:
    """收集 {应用路径: 包名}，最多往下钻一层。"""
    if depth > MAX_DEPTH:
        return
    try:
        entries = os.listdir(root)
    except (PermissionError, FileNotFoundError):
        return
    for e in entries:
        path = os.path.join(root, e)
        if e.endswith(".app"):
            out[path] = e[:-4]
        elif os.path.isdir(path) and not e.startswith("."):
            _collect(path, depth + 1, out)


def _load_cache() -> dict:
    try:
        with open(CACHE_PATH, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def _save_cache(cache: dict) -> None:
    try:
        os.makedirs(os.path.dirname(CACHE_PATH), exist_ok=True)
        with open(CACHE_PATH, "w", encoding="utf-8") as f:
            json.dump(cache, f, ensure_ascii=False)
    except OSError:
        pass


def _plist_get(path: str, key: str) -> str:
    try:
        with open(path, "rb") as f:
            data = plistlib.load(f)
        v = data.get(key)
        return v if isinstance(v, str) else ""
    except Exception:
        return ""


def _mdls_display_name(app_path: str) -> str:
    """用 Spotlight 元数据取本地化显示名。

    为什么需要：macOS 13+ 的 /System/Applications 里，`zh_CN.lproj` 常是空目录，
    本地化名字不在 bundle 里了；`mdls kMDItemDisplayName` 仍返回系统显示名
    （Weather → 天气、VoiceMemos → 语音备忘录）。
    """
    try:
        out = subprocess.run(
            ["mdls", "-name", "kMDItemDisplayName", "-raw", app_path],
            capture_output=True, text=True, timeout=3,
        )
        name = (out.stdout or "").strip()
        if name and name != "(null)":
            return name
    except Exception:
        pass
    return ""


def _localized(app_path: str, bundle: str) -> str:
    """显示名优先级：bundle 内 zh_CN 本地化 → mdls 系统显示名 → Info.plist → 包名。"""
    res = os.path.join(app_path, "Contents", "Resources")
    for loc in LOCALES:
        p = os.path.join(res, loc + ".lproj", "InfoPlist.strings")
        if os.path.exists(p):
            name = _plist_get(p, "CFBundleDisplayName") or _plist_get(p, "CFBundleName")
            if name:
                return name
    name = _mdls_display_name(app_path)
    if name:
        return name
    name = _plist_get(os.path.join(app_path, "Contents", "Info.plist"), "CFBundleDisplayName")
    return name or bundle


def _vendor_of(label: str) -> str:
    """取显示名的第一个词作为候选厂商前缀（Adobe / Microsoft / Blackmagic …）。"""
    parts = label.split()
    return parts[0] if len(parts) > 1 else ""


def list_apps(extra: List[str] = None) -> List[str]:
    """兼容旧接口：只返回用于启动的包名。"""
    return [x["name"] for x in list_apps_detailed(extra)]


def list_apps_detailed(extra: List[str] = None) -> List[dict]:
    """返回 [{"name": 包名, "label": 显示名, "vendor": 厂商或 ""}]，已排序去重。"""
    found: Dict[str, str] = {}
    for r in ROOTS:
        _collect(r, 0, found)

    cache = _load_cache()
    items: List[dict] = []
    seen_names: Set[str] = set()
    for path, bundle in found.items():
        if bundle in seen_names:
            continue
        seen_names.add(bundle)
        mtime = 0
        try:
            mtime = int(os.path.getmtime(path))
        except OSError:
            pass
        hit = cache.get(path)
        if hit and hit.get("mtime") == mtime:
            label = hit["label"]
        else:
            label = _localized(path, bundle)
            cache[path] = {"mtime": mtime, "label": label}
        items.append({"name": bundle, "label": label, "vendor": _vendor_of(label)})

    if extra:
        for name in extra:
            if name not in seen_names:
                items.append({"name": name, "label": name, "vendor": ""})

    # 只有被 ≥3 个应用共享的前缀才算"厂商"，其余保留完整名字
    counts: Dict[str, int] = {}
    for it in items:
        if it["vendor"]:
            counts[it["vendor"]] = counts.get(it["vendor"], 0) + 1
    for it in items:
        v = it["vendor"]
        if v and counts.get(v, 0) >= VENDOR_MIN:
            rest = it["label"][len(v):].strip()
            it["label"] = rest or it["label"]
        else:
            it["vendor"] = ""      # 不算厂商的，前缀不参与排序

    exclude = {x.strip() for x in os.environ.get("LX04_APP_EXCLUDE", "").split(",") if x.strip()}
    items = [it for it in items if it["label"] not in exclude and it["name"] not in exclude]

    items.sort(key=lambda it: (it["vendor"].lower(), it["label"].lower()))

    # 清掉已经不存在的路径，缓存别无限长
    cache = {k: v for k, v in cache.items() if os.path.exists(k)}
    _save_cache(cache)

    return items
