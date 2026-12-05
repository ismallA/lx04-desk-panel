"""DeepSeek 余额查询。

DeepSeek 是预充值制，没有"5 小时窗口配额"这回事。
所以这里取的是账户余额 + 是否可调用，而不是剩余百分比 —— 做成进度条会误导人。

接口：GET https://api.deepseek.com/user/balance
"""

import json
import os
import urllib.error
import urllib.request

URL = "https://api.deepseek.com/user/balance"


def fetch_balance(api_key: str = None, timeout: float = 8.0) -> dict:
    """返回 {"balance": "92.50", "available": True, "currency": "CNY", "raw": {...}}

    失败时抛异常，由调用方决定如何降级（不要伪造 0.00）。
    """
    key = api_key or os.environ.get("DEEPSEEK_API_KEY", "")
    if not key:
        raise RuntimeError("DEEPSEEK_API_KEY 未设置")

    req = urllib.request.Request(URL, headers={
        "Authorization": "Bearer " + key,
        "Accept": "application/json",
    })
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = json.loads(resp.read().decode("utf-8"))

    infos = raw.get("balance_infos") or []
    if not infos:
        raise RuntimeError("响应里没有 balance_infos: " + json.dumps(raw, ensure_ascii=False))

    info = infos[0]
    return {
        "balance": str(info.get("total_balance", "")),
        "currency": info.get("currency", "CNY"),
        "available": bool(info.get("is_available", False)),
        "raw": raw,
    }


if __name__ == "__main__":
    print(json.dumps(fetch_balance(), ensure_ascii=False, indent=2))
