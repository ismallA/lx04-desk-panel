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


Pinyin_SCRIPT = "/tmp/lx04_pinyin.jxa"
PINYIN_JXA = """ObjC.import('Foundation');
function run(argv) {
  var out = [];
  for (var i = 0; i < argv.length; i++) {
    var s = $.NSString.alloc.initWithUTF8String(argv[i]);
    out.push(ObjC.unwrap(s.stringByApplyingTransformReverse('Any-Latin; Latin-ASCII', false)));
  }
  return out.join('|');
}
"""


def _pinyin_initials(labels):
    """批量把中文名转成拼音首字母。

    用 JXA 调 Foundation 的 CFStringTransform（系统自带，无需装包）：
    天气 → tian qi → T。一次传所有名字，避免 98 次进程启动。
    失败就返回空字典，调用方回退到"首字"分组。
    """
    if not labels:
        return {}
    try:
        with open(Pinyin_SCRIPT, "w", encoding="utf-8") as f:
            f.write(PINYIN_JXA)
        out = subprocess.run(
            ["osascript", "-l", "JavaScript", Pinyin_SCRIPT] + list(labels),
            capture_output=True, text=True, timeout=20,
        )
        parts = (out.stdout or "").strip().split("|")
        if len(parts) != len(labels):
            return {}
        return {label: _initial_of(parts[i]) for i, label in enumerate(labels)}
    except Exception:
        return {}


def _initial_of(text: str) -> str:
    t = (text or "").strip()
    if not t:
        return "#"
    ch = t[0].upper()
    return ch if ("A" <= ch <= "Z") else "#"


def _index_key(label: str) -> str:
    """拉丁开头的直接用首字母；中文留给 _pinyin_initials 补。"""
    t = (label or "").strip()
    if not t:
        return "#"
    ch = t[0].upper()
    return ch if ("A" <= ch <= "Z") else ""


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
        items.append({"name": bundle, "label": label, "vendor": _vendor_of(label),
                      "idx": "", "_path": path, "v": mtime})

    if extra:
        for name in extra:
            if name not in seen_names:
                items.append({"name": name, "label": name, "vendor": ""})

    # 只有被 ≥3 个应用共享的前缀才算"厂商"，剥掉后按厂商排队
    counts = {}
    for it in items:
        v = it.get("vendor") or ""
        if v:
            counts[v] = counts.get(v, 0) + 1
    for it in items:
        v = it.get("vendor") or ""
        if v and counts.get(v, 0) >= VENDOR_MIN:
            rest = it["label"][len(v):].strip()
            it["label"] = rest or it["label"]
            it["vendor"] = v
        else:
            it["vendor"] = ""

    # 首字母必须在"剥掉厂商前缀之后"算，否则 Adobe Lightroom → A 会排错组
    label_cache = cache.get("__labels__", {})
    for it in items:
        it["idx"] = _index_key(it["label"]) or label_cache.get(it["label"], "")

    need = sorted({it["label"] for it in items if not it["idx"]})
    if need:
        mapping = _pinyin_initials(need)
        for label, idx in mapping.items():
            label_cache[label] = idx
        for it in items:
            if not it["idx"]:
                it["idx"] = mapping.get(it["label"], "#")
    cache["__labels__"] = label_cache

    exclude = {x.strip() for x in os.environ.get("LX04_APP_EXCLUDE", "").split(",") if x.strip()}
    items = [it for it in items if it["label"] not in exclude and it["name"] not in exclude]

    for it in items:
        it["path"] = it.pop("_path", "")

    # 按拼音首字母排序：侧边索引条要能单调跳转，不能按厂商排
    items.sort(key=lambda it: (it["idx"] or "Z", it["label"].lower()))

    # 清掉已经不存在的路径，缓存别无限长
    cache = {k: v for k, v in cache.items()
             if k == "__labels__" or os.path.exists(k)}
    _save_cache(cache)

    return items
