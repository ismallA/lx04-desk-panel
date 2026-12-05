"""从 BlackHole 2ch 录 10 秒，验证「音箱麦克风 → BlackHole」整条链路。"""

import sys
import wave

import sounddevice as sd

RATE = 48000
DUR = 10


def find_blackhole_input() -> int:
    for i, d in enumerate(sd.query_devices()):
        if "BlackHole" in d["name"] and d["max_input_channels"] > 0:
            return i
    raise SystemExit("找不到 BlackHole 输入设备")


def main() -> int:
    idx = find_blackhole_input()
    print(f"[test] 从 {sd.query_devices(idx)['name']} 录音 {DUR} 秒")
    chunks = []
    # 用 RawInputStream：不依赖 numpy
    with sd.RawInputStream(samplerate=RATE, channels=1, dtype="int16",
                           device=idx, blocksize=4096) as stream:
        need = DUR * RATE * 2
        got = 0
        while got < need:
            data, overflowed = stream.read(4096)
            chunks.append(bytes(data))
            got += len(data)
    pcm = b"".join(chunks)[:need]
    with wave.open("/tmp/blackhole_test.wav", "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(pcm)

    import struct

    s = struct.unpack("<%dh" % (len(pcm) // 2), pcm)
    peak = max(abs(v) for v in s) if s else 0
    rms = (sum(v * v for v in s) / len(s)) ** 0.5 if s else 0.0
    print(f"[test] 峰值 {peak}  RMS {rms:.1f}")
    print("[test] 已写 /tmp/blackhole_test.wav")
    return 0 if peak > 100 else 1


if __name__ == "__main__":
    sys.exit(main())
