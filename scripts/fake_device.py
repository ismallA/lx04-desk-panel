#!/usr/bin/env python3
"""假音箱：在没有 LX04 的时候模拟音箱端，用来验证 Mac 侧 host 的逻辑。

它开 17890/17891 两个 ServerSocket，行为和真 APK 一致：
  - 17891 收 JSON 行，收到 apps/quota 就打印
  - 每 5 秒发一个 {"type":"launch","app":"TextEdit"}
  - 17890 每秒推 1 秒静音 PCM（48k mono s16le），让音频通道有流量

用法：
    python3 scripts/fake_device.py            # 前台跑
    # 另开一个终端：
    python3 host/panel_host.py --skip-adb --no-audio --once --dry-run --log-level debug
"""

import json
import socket
import sys
import threading
import time

AUDIO_PORT = 17890
CTRL_PORT = 17891
RATE = 48000
SILENCE = b"\x00\x00" * RATE  # 1 秒静音


def serve_ctrl() -> None:
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", CTRL_PORT))
    srv.listen(1)
    print("[fake] ctrl listening on %d" % CTRL_PORT, flush=True)

    while True:
        conn, _ = srv.accept()
        print("[fake] host connected (ctrl)", flush=True)

        def reader(c):
            buf = b""
            try:
                while True:
                    chunk = c.recv(4096)
                    if not chunk:
                        break
                    buf += chunk
                    while b"\n" in buf:
                        line, buf = buf.split(b"\n", 1)
                        if line.strip():
                            print("[fake] ← " + line.decode("utf-8"), flush=True)
            except OSError:
                pass
            finally:
                print("[fake] host disconnected (ctrl)", flush=True)

        threading.Thread(target=reader, args=(conn,), daemon=True).start()

        # 模拟用户在音箱上点按
        for _ in range(60):
            time.sleep(5)
            try:
                msg = json.dumps({"type": "launch", "app": "TextEdit"}) + "\n"
                conn.sendall(msg.encode("utf-8"))
                print("[fake] → launch TextEdit", flush=True)
            except OSError:
                break


def serve_audio() -> None:
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", AUDIO_PORT))
    srv.listen(1)
    print("[fake] audio listening on %d" % AUDIO_PORT, flush=True)

    while True:
        conn, _ = srv.accept()
        print("[fake] host connected (audio), streaming silence", flush=True)
        try:
            while True:
                conn.sendall(SILENCE)
                time.sleep(1)
        except OSError:
            print("[fake] host disconnected (audio)", flush=True)


if __name__ == "__main__":
    try:
        threading.Thread(target=serve_ctrl, daemon=True).start()
        serve_audio()
    except KeyboardInterrupt:
        sys.exit(0)
