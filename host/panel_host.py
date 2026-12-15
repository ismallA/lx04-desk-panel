#!/usr/bin/env python3
"""LX04 Desk Panel — Mac 端上位机。

做三件事：
  1. adb forward + 接收音箱的 PCM，写进 BlackHole（Mac 上就能当麦克风用）
  2. 收到音箱点按 → `open -a <name>` 启动 Mac 应用
  3. 定时拉 DeepSeek 余额，推给音箱显示

调试：
    python3 panel_host.py --no-audio --once        # 只跑控制通道，看 JSON 来回
    python3 panel_host.py --dry-run                # 打印将要执行的 open 命令，不真开
    python3 panel_host.py --log-level debug        # 打印每条收到的消息
"""

import argparse
import json
import os
import signal
import socket
import subprocess
import sys
import threading
import time
from typing import Optional

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import apps
import quota
import ds_usage
import icons
from audio_out import Speaker
from mic_dsp import MicDSP

# 供 Mac 端设置面板读取的运行状态（不做 TCP 探测：音箱的通道是单客户端，
# 任何探测连接都会把 host 自己的连接踢掉）
STATUS_PATH = os.path.expanduser("~/.lx04_status.json")

AUDIO_PORT = 17890
CTRL_PORT = 17891


def log(msg: str) -> None:
    # 一律走 stderr：--audio-stdout 时 stdout 是裸 PCM，混进日志会毁掉音频流
    print("[host] " + msg, file=sys.stderr, flush=True)


class Host:
    def __init__(self, args):
        self.args = args
        self.adb = args.adb
        self.serial = args.serial
        self.connect_host = "127.0.0.1"   # WiFi 模式下是设备局域网 IP
        self.mode = "usb"                 # "wifi" | "usb"
        self.audio_ok = False
        self._last_probe = 0.0
        self.dry_run = args.dry_run
        self.level = args.log_level

        self.ctrl_sock: Optional[socket.socket] = None
        self.ctrl_lock = threading.Lock()
        self.stop_event = threading.Event()

    # ---------- adb ----------

    def adb_run(self, *cmd, check=True):
        full = [self.adb]
        if self.serial:
            full += ["-s", self.serial]
        full += list(cmd)
        r = subprocess.run(full, capture_output=True, text=True)
        if check and r.returncode != 0:
            raise RuntimeError("adb %s 失败: %s" % (" ".join(cmd), r.stderr.strip()))
        return r.stdout.strip()

    def lan_ip(self) -> str:
        """取本机在局域网里的 IP（用于 WiFi 模式下让设备来取图标）。"""
        import socket as _s
        try:
            sk = _s.socket(_s.AF_INET, _s.SOCK_DGRAM)
            sk.settimeout(0.5)
            sk.connect(("223.5.5.5", 53))   # 不会真的发包，只为让系统选出口网卡
            ip = sk.getsockname()[0]
            sk.close()
            return ip
        except Exception:
            return "127.0.0.1"

    IP_CACHE = os.path.expanduser("~/.lx04_device_ip")

    def _cached_ip(self) -> str:
        try:
            with open(self.IP_CACHE, "r", encoding="utf-8") as f:
                return f.read().strip()
        except OSError:
            return ""

    def _save_ip(self, ip: str) -> None:
        try:
            with open(self.IP_CACHE, "w", encoding="utf-8") as f:
                f.write(ip)
        except OSError:
            pass

    def _adb_device_ip(self) -> str:
        """USB 连着时顺手问一下设备 WiFi 地址。"""
        try:
            out = self.adb_run("shell", "ip -4 addr show wlan0")
            import re as _re
            m = _re.search(r"inet (\d+\.\d+\.\d+\.\d+)", out or "")
            return m.group(1) if m else ""
        except Exception:
            return ""

    def _probe_wifi(self) -> str:
        """尝试连一下设备的控制端口，通就返回 IP，不通返回空串。"""
        cands = []
        if self.args.direct and self.args.direct != "auto":
            cands.append(self.args.direct)
        cached = self._cached_ip()
        if cached:
            cands.append(cached)
        adb_ip = self._adb_device_ip()
        if adb_ip:
            cands.append(adb_ip)

        for ip in dict.fromkeys(cands):
            try:
                sk = socket.create_connection((ip, CTRL_PORT), timeout=2)
                sk.close()
                return ip
            except OSError:
                continue
        return ""

    def resolve_transport(self, force: bool = False) -> None:
        """决定走 WiFi 还是 USB。

        默认策略（自动）：USB 有 adb 转发这一条永远可用性强，但拖着线；
        所以先探 WiFi，通就用 WiFi，不通就退回 adb 转发。
        """
        if self.args.usb:
            self._use_usb()
            return
        if self.args.direct:
            ip = self._probe_wifi()
            if ip:
                self._use_wifi(ip)
            else:
                log("--direct 指定的设备连不上，退回 USB 模式")
                self._use_usb()
            return

        ip = self._probe_wifi()
        if ip:
            self._use_wifi(ip)
        else:
            self._use_usb()

    def _use_wifi(self, ip: str) -> None:
        changed = (self.mode != "wifi") or (self.connect_host != ip)
        self.mode = "wifi"
        self.connect_host = ip
        self._save_ip(ip)
        if changed or getattr(self, "_mode_logged", "") != "wifi":
            log("传输方式：WiFi 直连 %s:%d（免线）" % (ip, CTRL_PORT))
            self._mode_logged = "wifi"

    def _use_usb(self) -> None:
        if getattr(self, "_mode_logged", "") != "usb":
            log("传输方式：USB + adb 转发（WiFi 不可用时走这条）")
            self._mode_logged = "usb"
        self.mode = "usb"
        self.connect_host = "127.0.0.1"
        self.setup_forward()

    def setup_forward(self) -> None:
        if self.mode == "wifi":
            return
        if self.args.skip_adb:
            log("跳过 adb forward（--skip-adb），假定端口已就绪")
            return
        for port in (AUDIO_PORT, CTRL_PORT):
            out = self.adb_run("forward", "tcp:%d" % port, "tcp:%d" % port)
            log("adb forward tcp:%d -> tcp:%d (%s)" % (port, port, out or "ok"))
        # 图标服务：设备反过来连 Mac，所以用 reverse
        try:
            out = self.adb_run("reverse", "tcp:%d" % icons.PORT, "tcp:%d" % icons.PORT)
            log("adb reverse tcp:%d -> tcp:%d (%s)" % (icons.PORT, icons.PORT, out or "ok"))
        except Exception as e:
            log("图标端口 reverse 失败（不影响其他功能）: %s" % e)

    def forward_loop(self) -> None:
        """每 5 秒确认 adb forward 还在。

        为什么需要：`adb forward` 的规则挂在 adbd 进程上，**音箱一重启就全没了**
        （USB 重新枚举、adbd 重启），而转发规则不会自动恢复。
        没有这个看护，表现为面板一直显示「等待 Mac 连接」，哪怕 host 还活着。
        """
        while not self.stop_event.is_set():
            if self.stop_event.wait(5):
                break
            if self.mode == "usb" and not self.args.usb and not self.args.skip_adb:
                # 每 60 秒试一次 WiFi：通了就升上去（比如之前 WiFi 掉过又恢复）
                if time.time() - getattr(self, "_last_upgrade", 0) > 60:
                    self._last_upgrade = time.time()
                    ip = self._probe_wifi()
                    if ip:
                        log("WiFi 恢复（%s），切回无线传输" % ip)
                        self._use_wifi(ip)
                        # 让控制通道重连到新地址
                        with self.ctrl_lock:
                            if self.ctrl_sock is not None:
                                try:
                                    self.ctrl_sock.close()
                                except OSError:
                                    pass
                        continue
            if self.mode != "usb" or self.args.skip_adb:
                continue
            try:
                listing = self.adb_run("forward", "--list", check=False) or ""
                missing = [p for p in (AUDIO_PORT, CTRL_PORT)
                           if ("tcp:%d" % p) not in listing]
                rev = self.adb_run("reverse", "--list", check=False) or ""
                if "tcp:%d" % icons.PORT not in rev and self.device_online():
                    missing = missing or ["reverse:%d" % icons.PORT]
                if missing and self.device_online():
                    log("检测到转发丢失（%s），重建" % missing)
                    self.setup_forward()
            except Exception as e:
                log("转发看护异常: %s" % e)

    def device_online(self) -> bool:
        if self.args.skip_adb:
            return True
        try:
            out = self.adb_run("get-state", check=False)
            return out == "device"
        except Exception:
            return False

    # ---------- 发送 ----------

    def send(self, obj: dict) -> bool:
        data = (json.dumps(obj, ensure_ascii=False) + "\n").encode("utf-8")
        with self.ctrl_lock:
            if self.ctrl_sock is None:
                return False
            try:
                self.ctrl_sock.sendall(data)
                return True
            except OSError as e:
                log("发送失败: %s" % e)
                try:
                    self.ctrl_sock.close()
                except OSError:
                    pass
                self.ctrl_sock = None
                return False

    def push_apps(self) -> None:
        try:
            items = apps.list_apps_detailed(self.args.extra_apps)
        except Exception as e:
            log("枚举应用失败: %s" % e)
            items = []
        base = "http://%s:%d/icon?p=" % (
            self.lan_ip() if self.mode == "wifi" else "127.0.0.1", icons.PORT)
        self.send({"type": "apps", "list": items, "icon_base": base})
        log("已推送 %d 个应用" % len(items))

    def usage_cached(self) -> dict:
        """本月用量，缓存 5 分钟。

        用量接口是平台内部接口（用网页 userToken），比官方余额接口脆，
        没必要每轮都问；失败了也只返回空数据，不影响余额显示。
        """
        now = time.time()
        if getattr(self, "_usage", None) and now - self._usage_at < 300:
            return self._usage
        try:
            r = ds_usage.fetch_month()
            t = ds_usage.today_of(r)
            payload = {
                "ok": bool(r.get("ok")),
                "note": r.get("note", ""),
                "today_cost": round(t.get("amount", 0.0), 4),
                "today_tokens": int(t.get("tokens", 0)),
                "today_tokens_eff": int(t.get("tokens_eff", 0)),
                "month_cost": round(r.get("cost", 0.0), 4),
                "month_tokens": int(r.get("tokens", 0)),
                "month_tokens_eff": int(r.get("tokens_eff", 0)),
                "month": r.get("month", ""),
                # 图表用：按天压缩成 d/c/t/e，31 条也就几 KB
                "days": [{"d": row["date"][5:], "c": round(row["amount"], 4),
                          "t": int(row["tokens"]),
                          "e": int(row.get("tokens_eff", 0))} for row in r.get("days", [])],
            }
        except Exception as e:
            payload = {"ok": False, "note": str(e), "today_cost": 0, "today_tokens": 0,
                       "today_tokens_eff": 0, "month_cost": 0, "month_tokens": 0,
                       "month_tokens_eff": 0, "month": "", "days": []}
        self._usage = payload
        self._usage_at = now
        return payload

    def push_quota(self) -> bool:
        """查询并推送额度。返回 True 表示查询成功（用于决定下次轮询间隔）。"""
        try:
            info = quota.fetch_balance()
        except Exception as e:
            log("额度查询失败: %s" % e)
            # 区分「没配 key」和「查询出错」：前者不是故障，别在面板上标红
            reason = "no_key" if "未设置" in str(e) else "error"
            self.send({"type": "quota", "balance": "", "available": False,
                       "reason": reason, "updated": time.strftime("%H:%M")})
            return False
        usage = self.usage_cached()
        self.send({
            "type": "quota",
            "balance": info["balance"],
            "available": info["available"],
            "reason": "ok",
            "usage": usage,
            "updated": time.strftime("%H:%M"),
        })
        log("额度: %s %s (available=%s)" % (info["balance"], info["currency"], info["available"]))
        return True

    # ---------- 动作 ----------

    def launch(self, name: str) -> None:
        if not name:
            return
        if self.dry_run:
            log("[dry-run] open -a %r" % name)
            return
        r = subprocess.run(["open", "-a", name], capture_output=True, text=True)
        if r.returncode != 0:
            log("启动 %r 失败: %s" % (name, r.stderr.strip()))
        else:
            log("已启动 %r" % name)

    # ---------- 线程 ----------

    def ctrl_loop(self) -> None:
        """控制通道：连上后推应用列表和额度，然后读音箱发来的事件。"""
        while not self.stop_event.is_set():
            try:
                s = socket.create_connection((self.connect_host, CTRL_PORT), timeout=5)
                self._fail_streak = 0
            except OSError as e:
                log("控制通道连接失败 (%s)，2s 后重试" % e)
                self._fail_streak = getattr(self, "_fail_streak", 0) + 1
                # 连续 5 次（约 10 秒）连不上就重新探测：
                # WiFi 掉了 → 退回 USB；USB 拔了但 WiFi 在 → 自动升到 WiFi。
                # 15 秒内不重复探测，避免网络抖动时来回切换。
                if self._fail_streak >= 5 and time.time() - self._last_probe > 15:
                    self._last_probe = time.time()
                    self._fail_streak = 0
                    log("连续连接失败，重新选择传输方式…")
                    try:
                        self.resolve_transport()
                    except Exception as e2:
                        log("切换传输失败: %s" % e2)
                self.stop_event.wait(2)
                continue

            s.settimeout(15)
            with self.ctrl_lock:
                if self.ctrl_sock is not None:
                    try:
                        self.ctrl_sock.close()
                    except OSError:
                        pass
                self.ctrl_sock = s
            log("控制通道已连接")

            self.push_apps()
            self.push_quota()

            buf = b""
            try:
                while not self.stop_event.is_set():
                    try:
                        chunk = s.recv(4096)
                    except socket.timeout:
                        # 空闲 15 秒发个 ping：WiFi 断了的话，socket 不会自己报错，
                        # 只会一直卡在 recv 里 —— 没有探活就永远发现不了掉线。
                        if not self.send({"type": "ping"}):
                            log("控制通道探活失败，重连")
                            break
                        try:
                            s.settimeout(5)
                            chunk = s.recv(4096)
                        except socket.timeout:
                            log("控制通道无响应（WiFi 可能已断），重连")
                            break
                        finally:
                            s.settimeout(15)
                    if not chunk:
                        break
                    buf += chunk
                    while b"\n" in buf:
                        line, buf = buf.split(b"\n", 1)
                        if not line.strip():
                            continue
                        self.on_message(line)
            except OSError as e:
                log("控制通道断开: %s" % e)
            finally:
                try:
                    s.close()
                except OSError:
                    pass
                with self.ctrl_lock:
                    self.ctrl_sock = None
                log("控制通道已断开，2s 后重连")
                self.stop_event.wait(2)

    def on_message(self, raw: bytes) -> None:
        try:
            msg = json.loads(raw.decode("utf-8"))
        except Exception as e:
            log("收到非法 JSON: %r (%s)" % (raw[:120], e))
            return

        if self.level == "debug":
            log("← " + json.dumps(msg, ensure_ascii=False))

        t = msg.get("type", "")
        if t == "launch":
            self.launch(msg.get("app", ""))
        elif t == "pong":
            pass
        else:
            log("未知消息: %s" % t)

    def audio_loop(self) -> None:
        """音频通道：48k 立体声 PCM → DSP（去轰鸣 + AGC）→ 单声道输出。"""
        spk = Speaker(self.args.audio_device, use_stdout=self.args.audio_stdout)
        dsp = MicDSP(enabled=not getattr(self.args, "no_dsp", False))
        while not self.stop_event.is_set():
            try:
                s = socket.create_connection((self.connect_host, AUDIO_PORT), timeout=5)
            except OSError:
                self.stop_event.wait(2)
                continue

            s.settimeout(10)
            log("音频通道已连接（48k stereo → 单声道人声）")
            self.audio_ok = True
            total = 0
            try:
                while not self.stop_event.is_set():
                    pcm = s.recv(4096)
                    if not pcm:
                        break
                    out = dsp.process(pcm)
                    if out:
                        spk.write(out)
                    total += len(pcm)
            except socket.timeout:
                log("音频通道 10s 没数据（音箱端可能没在推流）")
            except OSError as e:
                log("音频通道断开: %s" % e)
            finally:
                self.audio_ok = False
                try:
                    s.close()
                except OSError:
                    pass
                log("音频通道断开，累计 %.1f KB" % (total / 1024.0))
                self.stop_event.wait(2)

    def apps_loop(self) -> None:
        """监视 /Applications 等目录，装了新 App 自动重推，不用重启 host。

        用轮询而不是 FSEvents：只有 3 个目录、一次 listdir 而已，
        引 watchdog 依赖不值得。8 秒的延迟对"装完 App 去面板点一下"完全够。
        """
        last = None
        while not self.stop_event.is_set():
            try:
                items = apps.list_apps_detailed(self.args.extra_apps)
                # v = .app 的 mtime：应用升级换了图标，name/label 不变也要重推
                sig = tuple((it["name"], it["label"], it.get("v")) for it in items)
                if last is not None and sig != last and self.ctrl_sock is not None:
                    self.push_apps()
                    log("检测到应用变化（%d 个），已重新推送" % len(items))
                last = sig
            except Exception as e:
                log("应用监视异常: %s" % e)
            if self.stop_event.wait(8):
                break

    def write_status(self) -> None:
        """把运行状态写给 Mac 端设置面板，避免它用 TCP 探测（会踢掉我们的连接）。"""
        try:
            d = {
                "ts": int(time.time()),
                "ctrl": self.ctrl_sock is not None,
                "audio": self.audio_ok,
                "mode": self.mode,
                "host": self.connect_host,
            }
            tmp = STATUS_PATH + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(d, f)
            os.replace(tmp, STATUS_PATH)
        except OSError:
            pass

    def status_loop(self) -> None:
        while not self.stop_event.is_set():
            self.write_status()
            if self.stop_event.wait(5):
                break

    def quota_loop(self) -> None:
        wait = self.args.interval
        while not self.stop_event.is_set():
            if self.stop_event.wait(wait):
                break
            if self.ctrl_sock is not None:
                ok = self.push_quota()
                # 查询失败时缩短重试间隔（DNS/网络抖动恢复后尽快推给面板）
                wait = self.args.interval if ok else self.args.retry

    # ---------- 入口 ----------

    def run(self) -> int:
        if not self.device_online():
            log("警告：adb 未检测到设备。确认已开 USB 调试并授权。")
            log("仍会继续尝试（可能设备稍后接入）。转发看护每 5 秒会自动补 adb forward。")

        try:
            self.resolve_transport()
        except Exception as e:
            # 开机自启时设备/网线可能都还没就绪，探测失败不能让进程直接退出
            log("首次选择传输方式失败（稍后自动重试）: %s" % e)
            self.mode = "usb"
            self.connect_host = "127.0.0.1"
        # WiFi 模式下设备要能反过来取图标，服务监听所有网卡
        # 永远绑 0.0.0.0：USB 模式设备走 adb reverse 访问 127.0.0.1，
        # WiFi 模式走局域网 IP。绑死一边的话，传输方式中途切换就会全部拿不到图标。
        icons.start_server({}, bind="0.0.0.0")
        log("图标服务已启动 http://127.0.0.1:%d/icon" % icons.PORT)

        threads = [
            threading.Thread(target=self.ctrl_loop, name="ctrl", daemon=True),
            threading.Thread(target=self.apps_loop, name="apps", daemon=True),
            threading.Thread(target=self.quota_loop, name="quota", daemon=True),
            threading.Thread(target=self.forward_loop, name="forward", daemon=True),
            threading.Thread(target=self.status_loop, name="status", daemon=True),
        ]
        if not self.args.no_audio:
            threads.append(threading.Thread(target=self.audio_loop, name="audio", daemon=True))

        for t in threads:
            t.start()

        if self.args.once:
            time.sleep(6)
            self.stop_event.set()
            return 0

        try:
            while True:
                time.sleep(0.5)
        except KeyboardInterrupt:
            log("Ctrl-C，退出")
            self.stop_event.set()
            return 0


LOCK_PATH = "/tmp/lx04_panel_host.lock"


def acquire_single_instance():
    """同一时间只允许一个 host。

    踩过：两个 host 同时跑，后起的那个连上控制通道却没拿到设备回执，
    表现为面板应用列表不更新、日志里也没有"已推送 N 个应用"。
    """
    import fcntl
    f = open(LOCK_PATH, "w")
    try:
        fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        print("[host] 已有另一个 panel_host 在运行（%s 被锁）。" % LOCK_PATH,
              file=sys.stderr)
        raise SystemExit(1)
    return f


def main() -> int:
    p = argparse.ArgumentParser(description="LX04 Desk Panel Mac 上位机")
    p.add_argument("--adb", default="adb", help="adb 路径")
    p.add_argument("--serial", default="", help="设备序列号（多设备时用）")
    p.add_argument("--interval", type=int, default=300, help="额度轮询秒数，默认 300")
    p.add_argument("--retry", type=int, default=30, help="额度查询失败后的重试秒数，默认 30")
    p.add_argument("--audio-device", default="BlackHole", help="输出设备名关键字")
    p.add_argument("--no-audio", action="store_true", help="只跑控制通道")
    p.add_argument("--audio-stdout", action="store_true", help="PCM 写 stdout 而不是声卡")
    p.add_argument("--no-dsp", action="store_true",
                   help="关闭高通/低通/AGC（只做左右平均），用于对比排查")
    p.add_argument("--extra-apps", default="", help="额外追加的应用名，逗号分隔")
    p.add_argument("--dry-run", action="store_true", help="只打印 open 命令，不真启动")
    p.add_argument("--once", action="store_true", help="跑 6 秒就退出，用于验证链路")
    p.add_argument("--log-level", default="info", choices=["info", "debug"])
    p.add_argument("--direct", nargs="?", const="auto", default="",
                   help="强制 WiFi 直连（不走 adb）。不带值则从 adb 或缓存读设备 IP")
    p.add_argument("--usb", action="store_true",
                   help="强制 USB + adb 转发（默认是自动：先试 WiFi，失败退回 USB）")
    p.add_argument("--skip-adb", action="store_true",
                   help="跳过 adb（桌面自测：用假设备模拟音箱端）")
    args = p.parse_args()
    _lock = acquire_single_instance()  # noqa: F841  保持引用，进程退出才释放
    args.extra_apps = [x.strip() for x in args.extra_apps.split(",") if x.strip()]

    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    return Host(args).run()


if __name__ == "__main__":
    sys.exit(main())
