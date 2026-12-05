"""DeepSeek 平台**用量**查询（非公开接口）。

和余额的区别（这也是当初踩过的坑）：
- **余额** 用 API Key（`sk-...`），走官方 `GET /user/balance`，见 quota.py
- **用量** 官方没开放，只能模仿控制台前端：用**网页登录令牌**（userToken JWT，
  在 platform.deepseek.com 的 localStorage 里），请求内部接口：
  - `GET /api/v0/usage/amount?month=YYYY-M` → 每天 token 数
  - `GET /api/v0/usage/cost?month=YYYY-M`   → 每天消费金额

鉴权用 `Authorization: Bearer <userToken>` + `Cookie: userToken=<...>`，
两种写法社区都在用，这里都带上。

解析不依赖固定字段名：递归扫描响应，凡是带日期键的对象就提取
键名含 token 的数字当 token 数、含 amount/cost/fee/money 的当金额 —— 接口改版也能扛一阵。
参照 FoloToy 固件 `~/esp/ai-passport/main/ds_usage.c`。
"""

import datetime
import json
import os
import time
import urllib.error
import urllib.request

BASE = "https://platform.deepseek.com/api/v0/"
TOKEN_FILE = os.path.expanduser("~/.lx04_ds_user_token")
TIMEOUT = 12.0
CACHE_SECONDS = 300

_cache = {"at": 0.0, "value": None}


def load_token() -> str:
    """网页令牌：环境变量 → ~/.lx04_ds_user_token。"""
    for v in (os.environ.get("DEEPSEEK_USAGE_TOKEN", "").strip(), _read(TOKEN_FILE)):
        if v:
            return v
    return ""


def _read(path: str) -> str:
    try:
        with open(path, "r", encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def _headers(token: str) -> dict:
    return {
        "Authorization": "Bearer " + token,
        "Cookie": "userToken=" + token,
        "Referer": "https://platform.deepseek.com/",
        "Accept": "application/json",
        "User-Agent": ("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
                       "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"),
    }


def _get_json(path: str, token: str, year: int, month: int) -> dict:
    url = "%s%s?year=%d&month=%d" % (BASE, path, year, month)
    req = urllib.request.Request(url, headers=_headers(token))
    with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
        return json.loads(resp.read().decode("utf-8", "ignore"))


def _biz_data(payload: dict):
    """兼容 biz_data 是 dict 或 list[dict] 两种形态。"""
    data = payload.get("data") or {}
    biz = data.get("biz_data")
    if isinstance(biz, list):
        return biz[0] if biz else {}
    return biz or {}


def _sum_usage(entries) -> float:
    total = 0.0
    for model in entries or []:
        for u in (model.get("usage") or []):
            try:
                total += float(u.get("amount") or 0)
            except (TypeError, ValueError):
                pass
    return total


def _sum_tokens(entries, effective: bool = False) -> float:
    """累加 TOKEN 类。

    effective=True 时排除 PROMPT_CACHE_HIT_TOKEN —— 缓存命中按极低单价计费，
    混进总量会让"这个月用了 4 亿 token"看起来很吓人，实际只花了十几块。
    REQUEST 是调用次数，永远不算 token。
    """
    total = 0.0
    for model in entries or []:
        for u in (model.get("usage") or []):
            t = str(u.get("type", "")).upper()
            if "TOKEN" not in t:
                continue
            if effective and "CACHE_HIT" in t:
                continue
            try:
                total += float(u.get("amount") or 0)
            except (TypeError, ValueError):
                pass
    return total


def fetch_month(year: int = None, month: int = None, use_cache: bool = True) -> dict:
    """返回 {"ok","note","days":[{date,amount,tokens}],"cost","tokens","month"}。

    失败不抛异常：ok=False + note 说明原因（面板据此显示灰字提示）。
    """
    now = time.time()
    if use_cache and _cache["value"] and now - _cache["at"] < CACHE_SECONDS:
        return _cache["value"]

    token = load_token()
    if not token:
        return {"ok": False, "note": "NO USAGE TOKEN", "days": [], "cost": 0.0,
                "tokens": 0, "month": ""}

    today = datetime.date.today()
    year = year or today.year
    month = month or today.month
    month_str = "%d-%02d" % (year, month)

    days: dict = {}
    notes = []
    ok_any = False

    for path, kind in (("usage/cost", "cost"), ("usage/amount", "tokens")):
        try:
            payload = _get_json(path, token, year, month)
        except urllib.error.HTTPError as e:
            if e.code in (401, 403):
                return {"ok": False, "note": "TOKEN EXPIRED", "days": [], "cost": 0.0,
                        "tokens": 0, "month": month_str}
            notes.append("%s: HTTP %d" % (kind, e.code))
            continue
        except Exception as e:
            notes.append("%s: %s" % (kind, e))
            continue

        biz = _biz_data(payload)
        for d in (biz.get("days") or []):
            date = str(d.get("date") or "").strip()
            if not date:
                continue
            row = days.setdefault(date, {"date": date, "amount": 0.0,
                                         "tokens": 0.0, "tokens_eff": 0.0})
            if kind == "cost":
                row["amount"] += _sum_usage(d.get("data"))
            else:
                row["tokens"] += _sum_tokens(d.get("data"))
                row["tokens_eff"] += _sum_tokens(d.get("data"), effective=True)
        ok_any = True

    rows = sorted(days.values(), key=lambda r: r["date"])
    result = {
        "ok": ok_any and bool(rows),
        "note": "; ".join(notes) if notes else ("OK" if ok_any else "FAIL"),
        "month": month_str,
        "days": rows,
        "cost": round(sum(r["amount"] for r in rows), 4),
        "tokens": int(sum(r["tokens"] for r in rows)),
        "tokens_eff": int(sum(r.get("tokens_eff", 0) for r in rows)),
    }
    _cache["at"] = now
    _cache["value"] = result
    return result


def today_of(result: dict) -> dict:
    """从月结果里挑出今天那条（没有就返回 0）。"""
    key = datetime.date.today().isoformat()
    for r in result.get("days", []):
        if r["date"] == key:
            return r
    return {"date": key, "amount": 0.0, "tokens": 0.0, "tokens_eff": 0.0}


if __name__ == "__main__":
    import sys
    r = fetch_month()
    print(json.dumps(r, ensure_ascii=False, indent=2)[:1200])
    sys.exit(0 if r["ok"] else 1)
