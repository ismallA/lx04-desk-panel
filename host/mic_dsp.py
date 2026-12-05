"""LX04 麦克风的实时后处理。

为什么需要这一层（2026-12-05 真机实测）：

- 音箱送上来的是 **48kHz 立体声**，左右两路是 AEC 双麦，相位接近但不相同；
  单声道下混会把语音抵消掉，表现为"全是静音、只有触摸音效"。
- 原始信号里 62/70Hz 的轰鸣比语音频段高约 5 个数量级，不滤掉听起来又闷又慢。
- 麦克风电平很低（语音峰值约 300–800，满量程 32767），必须做 AGC。

处理顺序：左右平均 → 300Hz 四阶高通 → 4kHz 四阶低通 → AGC → 单声道 s16le。
"""

import math
import struct
from typing import List


class _Biquad:
    """二阶 IIR（RBJ cookbook），状态在实例里，可流式处理。"""

    __slots__ = ("b0", "b1", "b2", "a1", "a2", "x1", "x2", "y1", "y2")

    def __init__(self, kind: str, fc: float, fs: int, q: float = 0.5412):
        w = 2 * math.pi * fc / fs
        alpha = math.sin(w) / (2 * q)
        cosw = math.cos(w)
        if kind == "hp":
            b0 = (1 + cosw) / 2
            b1 = -(1 + cosw)
        else:
            b0 = (1 - cosw) / 2
            b1 = 1 - cosw
        b2 = b0
        a0 = 1 + alpha
        self.b0 = b0 / a0
        self.b1 = b1 / a0
        self.b2 = b2 / a0
        self.a1 = -2 * cosw / a0
        self.a2 = (1 - alpha) / a0
        self.x1 = self.x2 = self.y1 = self.y2 = 0.0

    def run(self, x: List[float]) -> List[float]:
        b0, b1, b2, a1, a2 = self.b0, self.b1, self.b2, self.a1, self.a2
        x1, x2, y1, y2 = self.x1, self.x2, self.y1, self.y2
        out = [0.0] * len(x)
        for i, v in enumerate(x):
            y = b0 * v + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2, x1 = x1, v
            y2, y1 = y1, y
            out[i] = y
        self.x1, self.x2, self.y1, self.y2 = x1, x2, y1, y2
        return out


class MicDSP:
    """把 LX04 的 48k 立体声流处理成可用的单声道人声。"""

    RATE = 48000
    TARGET_RMS = 3500.0    # AGC 目标
    MAX_GAIN = 300.0
    ATTACK = 0.35          # 变大快（不削波）
    RELEASE = 0.02         # 变小慢（避免呼吸感）

    def __init__(self, rate: int = RATE, enabled: bool = True):
        self.enabled = enabled
        self.rate = rate
        self._hp1 = _Biquad("hp", 300.0, rate)
        self._hp2 = _Biquad("hp", 300.0, rate)
        self._lp1 = _Biquad("lp", 4000.0, rate)
        self._lp2 = _Biquad("lp", 4000.0, rate)
        self._gain = 1.0
        self._carry = b""

    def process(self, pcm: bytes) -> bytes:
        """输入 48k 立体声 s16le，输出 48k 单声道 s16le。"""
        if not self.enabled:
            # 关闭处理时只做左右平均，保证输出仍是单声道
            return self._downmix_only(pcm)

        buf = self._carry + pcm
        usable = len(buf) - (len(buf) % 4)   # 立体声帧 4 字节
        self._carry = buf[usable:]
        if usable == 0:
            return b""
        buf = buf[:usable]

        n = usable // 4
        mono = [0.0] * n
        for i in range(n):
            l, r = struct.unpack_from("<hh", buf, i * 4)
            mono[i] = (l + r) * 0.5

        x = self._lp2.run(self._lp1.run(self._hp2.run(self._hp1.run(mono))))

        # 块级 AGC：按块的 RMS 调整增益，块内线性应用
        rms = math.sqrt(sum(v * v for v in x) / n) if n else 0.0
        target = self.TARGET_RMS
        if rms > 1e-6:
            want = min(self.MAX_GAIN, target / rms)
        else:
            want = self.MAX_GAIN
        # 增益上升快、下降慢
        if want < self._gain:
            self._gain += (want - self._gain) * self.ATTACK
        else:
            self._gain += (want - self._gain) * self.RELEASE

        g = self._gain
        out = bytearray(n * 2)
        for i, v in enumerate(x):
            s = int(v * g)
            if s > 32767:
                s = 32767
            elif s < -32768:
                s = -32768
            struct.pack_into("<h", out, i * 2, s)
        return bytes(out)

    def _downmix_only(self, pcm: bytes) -> bytes:
        buf = self._carry + pcm
        usable = len(buf) - (len(buf) % 4)
        self._carry = buf[usable:]
        n = usable // 4
        out = bytearray(n * 2)
        for i in range(n):
            l, r = struct.unpack_from("<hh", buf, i * 4)
            struct.pack_into("<h", out, i * 2, (l + r) // 2)
        return bytes(out)
