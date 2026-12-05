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


KEY_FILE = os.path.expanduser("~/.lx04_deepseek_key")
HERMES_ENV = os.path.expanduser("~/.hermes/.env")


def _parse_env_file(path: str, name: str) -> str:
    """从 .env 里取一行 NAME=value，容忍 export 前缀和引号。取不到返回空串。"""
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                line = line.strip()
                if line.startswith("export "):
                    line = line[7:]
                if line.startswith(name + "="):
                    v = line.split("=", 1)[1].strip()
                    return v.strip('"').strip("'")
    except OSError:
        pass
    return ""


def load_key() -> str:
    """按优先级找一个能用的 key，尽量免配置：

    1. 环境变量 DEEPSEEK_API_KEY
    2. ~/.lx04_deepseek_key（用 scripts/set_key.sh 写入，chmod 600）
    3. ~/.hermes/.env 里的 DEEPSEEK_API_KEY —— Hermes 自己就用这个 key，
       大多数人不需要单独配置，装好就能显示余额

    用文件而不是只靠 export：launchd / 开机自启的进程拿不到 shell 环境变量。
    """
    for candidate in (
        os.environ.get("DEEPSEEK_API_KEY", "").strip(),
        _read_file(KEY_FILE),
        _parse_env_file(HERMES_ENV, "DEEPSEEK_API_KEY"),
    ):
        if candidate:
            return candidate
    return ""


def _read_file(path: str) -> str:
    try:
        with open(path, "r", encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def fetch_balance(api_key: str = None, timeout: float = 8.0) -> dict:
    """返回 {"balance": "92.50", "available": True, "currency": "CNY", "raw": {...}}

    失败时抛异常，由调用方决定如何降级（不要伪造 0.00）。
    """
    key = api_key or load_key()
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
        # is_available 在响应顶层，不在 balance_infos 数组里 —— 读错会让面板误报"不可用"
        "available": bool(raw.get("is_available", info.get("is_available", False))),
        "raw": raw,
    }


if __name__ == "__main__":
    print(json.dumps(fetch_balance(), ensure_ascii=False, indent=2))
