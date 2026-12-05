"""把 Mac 应用的图标抽成 PNG，并通过本机 HTTP 供音箱按需拉取。

为什么不走控制通道塞 base64：98 个图标按 96px 约 3–6KB/个，塞进 JSON 会让
每次推送多几百 KB，弱设备解析会卡；而且大多数图标用户根本不会翻到。
改成 **adb reverse + HTTP 按需拉取**：设备滚到哪一格就拉哪一个，带磁盘缓存。

依赖 macOS 自带的 `sips` 做 icns → png 转换（无需 Pillow）。
"""

import hashlib
import http.server
import os
import plistlib
import socketserver
import subprocess
import threading
import urllib.parse
from typing import Dict, Optional

PORT = 17892
CACHE_DIR = os.path.expanduser("~/.cache/lx04_icons")
SIZE = 96


def _icon_source(app_path: str) -> Optional[str]:
    """从 Info.plist 找图标文件（icns），找不到就试 Resources 里的常见名字。"""
    res = os.path.join(app_path, "Contents", "Resources")
    name = ""
    try:
        with open(os.path.join(app_path, "Contents", "Info.plist"), "rb") as f:
            info = plistlib.load(f)
        name = info.get("CFBundleIconFile") or info.get("CFBundleIconName") or ""
    except Exception:
        pass
    if name:
        for cand in (name, name + ".icns"):
            p = os.path.join(res, cand)
            if os.path.exists(p):
                return p
    for cand in ("AppIcon.icns", "app.icns", "icon.icns", "AppIcon.png"):
        p = os.path.join(res, cand)
        if os.path.exists(p):
            return p
    return None


def icon_png(app_path: str) -> Optional[bytes]:
    """返回 96x96 PNG 字节；失败返回 None（调用方显示字母占位）。"""
    os.makedirs(CACHE_DIR, exist_ok=True)
    try:
        mtime = int(os.path.getmtime(app_path))
    except OSError:
        return None
    key = hashlib.sha1(("%s|%d" % (app_path, mtime)).encode()).hexdigest()[:16]
    out = os.path.join(CACHE_DIR, key + ".png")
    if os.path.exists(out):
        try:
            with open(out, "rb") as f:
                return f.read()
        except OSError:
            pass

    src = _icon_source(app_path)
    if not src:
        return None
    tmp = os.path.join(CACHE_DIR, key + ".tmp.png")
    try:
        subprocess.run(["sips", "-s", "format", "png", "-z", str(SIZE), str(SIZE),
                        src, "--out", tmp],
                       capture_output=True, timeout=15)
    except Exception:
        return None
    if not os.path.exists(tmp):
        return None
    try:
        data = open(tmp, "rb").read()
        with open(out, "wb") as f:
            f.write(data)
    finally:
        try:
            os.remove(tmp)
        except OSError:
            pass
    return data


class _Handler(http.server.BaseHTTPRequestHandler):
    app_paths: Dict[str, str] = {}

    def log_message(self, fmt, *args):  # 静音：每个图标一条日志会刷屏
        pass

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        if parsed.path != "/icon":
            self.send_error(404)
            return
        qs = urllib.parse.parse_qs(parsed.query)
        path = (qs.get("p") or [""])[0]
        if not path or not os.path.isdir(path):
            self.send_error(404)
            return
        data = icon_png(path)
        if not data:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        try:
            self.wfile.write(data)
        except BrokenPipeError:
            pass


def start_server(app_paths: Dict[str, str], bind: str = "127.0.0.1") -> threading.Thread:
    """在后台线程起 HTTP 服务。app_paths 预留给未来的名字查找。"""
    _Handler.app_paths = app_paths or {}
    socketserver.TCPServer.allow_reuse_address = True
    httpd = socketserver.ThreadingTCPServer((bind, PORT), _Handler)
    httpd.daemon_threads = True
    t = threading.Thread(target=httpd.serve_forever, name="icons", daemon=True)
    t.start()
    return t
