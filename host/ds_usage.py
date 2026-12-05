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
import urllib.error
import urllib.request

BASE = "https://platform.deepseek.com/api/v0/"
TOKEN_FILE = os.path.expanduser("~/.lx04_ds_user_token")
TIMEOUT = 10.0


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


def _looks_like_date(key: str) -> bool:
    k = key.strip()
    return len(k) >= 8 and k[:4].isdigit() and ("-" in k or "/" in k)


def _num(v):
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def _walk(node, days: dict) -> None:
    """宽松抽取：{date: {"amount": x, "tokens": y}}。"""
    if isinstance(node, dict):
        date_key = None
        for k in node.keys():
            if isinstance(k, str) and _looks_like_date(k):
                date_key = k.strip().replace("/", "-")
                break
        if date_key is not None:
            amount = tokens = None
            for k, v in node.items():
                if not isinstance(k, str):
                    continue
                lk = k.lower()
                val = _num(v)
                if val is None:
                    continue
                if "token" in lk:
                    tokens = val if tokens is None else tokens + val
                elif any(w in lk for w in ("amount", "cost", "fee", "money", "price")):
                    amount = val if amount is None else amount + val
            if amount is not None or tokens is not None:
                d = days.setdefault(date_key, {"amount": 0.0, "tokens": 0.0})
                if amount:
                    d["amount"] += amount
                if tokens:
                    d["tokens"] += tokens
        for v in node.values():
            _walk(v, days)
    elif isinstance(node, list):
        for v in node:
            _walk(v, days)


def _fetch(token: str, path: str, year: int, month: int):
    """按四种参数写法依次尝试，成功返回 (days, note)。"""
    variants = [
        "?month=%d-%d" % (year, month),
        "?month=%d" % month,
        "",
        "?year=%d&month=%d" % (year, month),
    ]
    note = ""
    for i, q in enumerate(variants):
        url = BASE + path + q
        req = urllib.request.Request(url, headers={
            "Authorization": "Bearer " + token,
            "Cookie": "userToken=" + token,
            "Referer": "https://platform.deepseek.com/",
            "Accept": "application/json",
            "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)",
        })
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
                body = resp.read().decode("utf-8", "ignore")
        except urllib.error.HTTPError as e:
            if e.code in (401, 403):
                return None, "TOKEN EXPIRED"
            note = "HTTP %d" % e.code
            continue
        except Exception as e:
            note = "HTTP FAIL: %s" % e
            continue

        try:
            data = json.loads(body)
        except ValueError:
            note = "NOT JSON"
            continue

        days: dict = {}
        _walk(data, days)
        if days:
            return days, "VARIANT %d OK" % i
        note = "PARSE EMPTY"
    return None, note or "FAIL"


def fetch_month(year: int = None, month: int = None) -> dict:
    """返回 {"days": [...], "cost": 总金额, "tokens": 总token, "ok": bool, "note": str}。"""
    token = load_token()
    if not token:
        return {"ok": False, "note": "NO USAGE TOKEN", "days": [], "cost": 0.0, "tokens": 0.0}

    today = datetime.date.today()
    year = year or today.year
    month = month or today.month

    merged: dict = {}
    notes = []
    for path in ("usage/cost", "usage/amount"):
        days, note = _fetch(token, path, year, month)
        notes.append("%s:%s" % (path.split("/")[-1], note))
        if not days:
            continue
        for date, d in days.items():
            m = merged.setdefault(date, {"date": date, "amount": 0.0, "tokens": 0.0})
            m["amount"] += d["amount"]
            m["tokens"] += d["tokens"]

    rows = sorted(merged.values(), key=lambda r: r["date"])
    return {
        "ok": bool(rows),
        "note": "; ".join(notes),
        "month": "%d-%02d" % (year, month),
        "days": rows,
        "cost": round(sum(r["amount"] for r in rows), 4),
        "tokens": int(sum(r["tokens"] for r in rows)),
    }


def today_of(result: dict) -> dict:
    """从月结果里挑出今天那条（没有就返回 0）。"""
    key = datetime.date.today().isoformat()
    for r in result.get("days", []):
        if r["date"] == key:
            return r
    return {"date": key, "amount": 0.0, "tokens": 0.0}


if __name__ == "__main__":
    import sys
    r = fetch_month()
    print(json.dumps(r, ensure_ascii=False, indent=2)[:1200])
    sys.exit(0 if r["ok"] else 1)
