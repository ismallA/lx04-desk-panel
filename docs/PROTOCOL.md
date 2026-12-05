# 通信协议

两条独立 TCP 通道，**音箱端是 ServerSocket，Mac 主动连**（`adb forward` 把 Mac 的 localhost 端口映射到音箱）。

```
Mac (Python)                          LX04 (Android 8.1)
  127.0.0.1:17890  ── adb forward ──►  ServerSocket(17890)   音频：PCM 裸流
  127.0.0.1:17891  ── adb forward ──►  ServerSocket(17891)   控制：JSON 行
```

回环地址天然可信，所以**不做鉴权**。如果将来改成局域网直连，必须补鉴权 —— 参考 LX04-BRIDGE 的 6 位配对码方案，不要裸奔。

---

## 音频通道 17890

音箱 → Mac，**无帧头、无长度前缀**的裸 PCM：

| 项 | 值 |
|---|---|
| 采样率 | 48000 Hz |
| 声道 | 1（单声道） |
| 位深 | 16 bit 有符号 |
| 字节序 | 小端（`s16le`） |
| 码率 | 96 KB/s |

Mac 端读到的每一个字节都是采样数据，直接丢给 `RawOutputStream` 或 `ffplay`。

**为什么不做帧头**：单向、点对点、用途唯一。加了帧头只会让 `nc` / `ffplay` 排错时多一层解析。如果将来要双向或复用，再改成 `LX04-BRIDGE` 那种 16 字节头。

**何时有数据**：只有用户在音箱上点了「开始推流」才有。没点的时候 socket 是通的但没流量，Mac 端会打一条 `10s 没数据` 的日志，这是正常的。

---

## 控制通道 17891

一行一个 JSON 对象，UTF-8，`\n` 结尾。两边都是这个格式。

### Mac → 音箱

**推送应用列表**（连接建立后立刻发一次）
```json
{"type": "apps", "list": ["Cursor", "Safari", "WeChat"]}
```

**推送额度**（连接建立后立刻发一次，之后每 `--interval` 秒一次）
```json
{"type": "quota", "balance": "92.50", "available": true, "updated": "14:30"}
```

**心跳**（可选）
```json
{"type": "ping"}
```

### 音箱 → Mac

**点按了某个应用**
```json
{"type": "launch", "app": "Cursor"}
```
`app` 的值就是 Mac 上的应用名，host 执行 `open -a <app>`。

**心跳响应**
```json
{"type": "pong"}
```

---

## 排错速查

| 现象 | 先查什么 |
|---|---|
| `adb forward` 报错 | `adb devices` 是否 `device`；数据线是否只能充电 |
| 控制通道连不上 | 音箱上 App 是否在前台；`adb shell netstat -tlnp \| grep 17891` |
| 音频通道连上但没声 | 音箱上是否点了「开始推流」；Mac 端 BlackHole 是否选中 |
| 有杂音/断续 | `adb forward` 带宽被占满；把 AudioRecord 缓冲从 200ms 加到 400ms 试试 |
| 点应用没反应 | host 是否在跑；`--log-level debug` 看有没有收到 `launch` |
