"""把 LX04 传来的 PCM 写进 Mac 的虚拟声卡。

优先用 sounddevice + BlackHole（免费开源的回环驱动）：
    音箱 PCM → BlackHole 输出端 → 任意 App 把 "BlackHole 2ch" 当麦克风选

没装 sounddevice 时退化为把裸 PCM 写到 stdout，方便排错：
    python3 audio_out.py --stdout | ffplay -f s16le -ar 48000 -ch_layout mono -i -
"""

import sys
import time
from typing import Optional

RATE = 48000
CHANNELS = 1
BLOCK = 1024


class Speaker:
    """统一接口，屏蔽 sounddevice 是否可用。"""

    def __init__(self, device_hint: str = "BlackHole", use_stdout: bool = False):
        self.use_stdout = use_stdout
        self.stream = None
        self.device_index = None

        if use_stdout:
            return

        try:
            import sounddevice as sd  # 延迟导入，缺失时不影响其他功能
        except ImportError:
            print("[audio] sounddevice 未安装，退化为 stdout 裸流", file=sys.stderr)
            self.use_stdout = True
            return

        try:
            devices = sd.query_devices()
        except Exception as e:
            print("[audio] 枚举音频设备失败: %s，退化为 stdout" % e, file=sys.stderr)
            self.use_stdout = True
            return

        for i, d in enumerate(devices):
            name = d.get("name", "")
            if device_hint.lower() in name.lower() and d.get("max_output_channels", 0) > 0:
                self.device_index = i
                break

        if self.device_index is None:
            print("[audio] 没找到含 '%s' 的输出设备，退化为 stdout" % device_hint, file=sys.stderr)
            self.use_stdout = True
            return

        try:
            self.stream = sd.RawOutputStream(
                samplerate=RATE,
                channels=CHANNELS,
                dtype="int16",
                blocksize=BLOCK,
                device=self.device_index,
            )
            self.stream.start()
            print("[audio] 已打开设备 %s (%s)" % (self.device_index, devices[self.device_index]["name"]))
        except Exception as e:
            print("[audio] 打开设备失败: %s，退化为 stdout" % e, file=sys.stderr)
            self.stream = None
            self.use_stdout = True

    def write(self, pcm: bytes) -> None:
        if self.use_stdout or self.stream is None:
            sys.stdout.buffer.write(pcm)
            sys.stdout.buffer.flush()
            return
        try:
            self.stream.write(pcm)
        except Exception as e:
            print("[audio] 写入失败: %s" % e, file=sys.stderr)
            self.stream = None
            self.use_stdout = True

    def close(self) -> None:
        if self.stream is not None:
            try:
                self.stream.stop()
                self.stream.close()
            except Exception:
                pass
            self.stream = None


def _selftest() -> int:
    """生成 1 秒 440Hz 正弦波写进去，用来确认虚拟声卡通路是通的。"""
    import math
    import struct

    spk = Speaker()
    frames = []
    for n in range(RATE):
        v = int(8000 * math.sin(2 * math.pi * 440 * n / RATE))
        frames.append(struct.pack("<h", v))
    spk.write(b"".join(frames))
    time.sleep(0.3)
    spk.close()
    print("[audio] 自检完成")
    return 0


if __name__ == "__main__":
    sys.exit(_selftest())
