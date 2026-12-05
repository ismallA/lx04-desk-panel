# lx04-desk-panel

把小米小爱触屏音箱 **LX04** 变成 Mac 的桌面小面板：麦克风、应用快捷启动、额度显示。

> 状态：**Mac 侧已用假音箱验证通过；Android 侧代码完成但从未编译**（编写环境没有 Android SDK）。
> 第一件事是让它编译过 —— 见 [AGENTS.md](AGENTS.md)。

## 它做什么

```
┌──────────────────────┐          USB (adb forward)         ┌──────────────────────┐
│  LX04 (Android 8.1)  │  17890  PCM 48k mono s16le  ─────► │  Mac                 │
│                      │                                    │                      │
│  ┌────────────────┐  │  17891  JSON 行协议        ─────► │  panel_host.py       │
│  │ 麦克风          │  │                                    │   ├─ BlackHole       │
│  │ 启动  5×3 网格  │  │  ◄───── apps / quota               │   ├─ open -a        │
│  │ 额度  ¥92.50   │  │                                    │   └─ DeepSeek API    │
│  └────────────────┘  │                                    │                      │
└──────────────────────┘                                    └──────────────────────┘
```

三个页面，顶部 tab 切换：

| 页面 | 作用 | 数据流 |
|---|---|---|
| **麦克风** | 点「开始推流」，音箱麦克风 → Mac | 音箱 → Mac，裸 PCM |
| **启动** | 5×3 应用网格，点一下在 Mac 上打开 | 音箱 → Mac，`{"type":"launch"}` |
| **额度** | 显示 DeepSeek 余额与可用状态 | Mac → 音箱，`{"type":"quota"}` |

## 前置条件

**音箱侧**
- LX04，**必须已经刷了能装第三方 APK 的固件**（官改 / X04G / Lineage）。原厂固件装不了，这是所有 LX04 玩法的共同前提。
- 已开 USB 调试，用能传数据的 Micro USB 线

**Mac 侧**
- `adb`（`brew install android-platform-tools`）
- **BlackHole**（`brew install blackhole-2ch`）—— 让 Zoom / FaceTime 能选到这个麦克风
- JDK 17 + Android SDK 34（只在编译时需要）

**环境变量**
```bash
export DEEPSEEK_API_KEY=sk-xxxx        # 额度卡片用，不设也能跑其他功能
```

## 快速开始

```bash
# 0. 没有音箱时先自测（30 秒，验证 Mac 侧逻辑）
python3 scripts/fake_device.py &
python3 host/panel_host.py --skip-adb --no-audio --dry-run --log-level debug

# 1. 有音箱后：编译 + 安装 + 授权 + 启动 + 起 host
scripts/dev.sh

# 2. 或者手动
python3 host/panel_host.py --no-audio --once   # 先只验证控制通道
python3 host/panel_host.py                      # 全功能
```

## 目录

```
app/src/main/java/com/lx04/panel/
  MainActivity.java     主界面、三个 tab、权限
  MicPage.java          麦克风页
  LaunchPage.java       应用网格页
  QuotaPage.java        额度页
  MicStreamer.java      AudioRecord → PCM
  AudioChannel.java     TCP 17890 服务端
  ControlChannel.java   TCP 17891 服务端（JSON 行）
  AppAdapter.java       网格适配器
  AppItem.java          应用条目
  Theme.java            配色

host/
  panel_host.py         主入口
  audio_out.py          PCM → BlackHole
  apps.py               枚举 /Applications
  quota.py              DeepSeek 余额接口

docs/
  PROTOCOL.md           两条通道的完整协议 + 排错表
  FLASH-BACKUP.md       刷机前必须做的备份
  ROADMAP.md            优先级路线

scripts/
  dev.sh                编译 + 安装 + 授权 + 起 host
  bootstrap-repo.sh     创建 GitHub 仓库并推送
  fake_device.py        假音箱，没有硬件时自测
```

## 技术约束（为什么这么写）

- **零依赖、无 AndroidX**：LX04 只有 1GB RAM / 4GB eMMC
- **`targetSdk = 28`**：刻意压低，避开新版权限模型
- **音箱端当 ServerSocket**：`adb forward` 是 Mac → 音箱方向，只能 Mac 主动连
- **音频裸 PCM 无帧头**：单向点对点，排错时可以直接 `nc` / `ffplay`
- **额度显示余额而非百分比**：DeepSeek 是预充值制，没有窗口配额

## 已知限制

- 只在 Android 8.1 / armeabi-v7a 上设计，其他型号未适配
- 音箱端 Activity 在前台才能推流，息屏会断（未做前台 Service）
- `adb forward` 拔线后失效，host 不会自动重建
- 应用图标是首字母色块，不是真图标

## 相关项目

- [ndpyzwy-0w0/LX04-BRIDGE](https://github.com/ndpyzwy-0w0/LX04-BRIDGE) — Windows 版的同类方案，本项目参考了它的通道设计
- [Goldloli/xiaoai-deepseek-lx04](https://github.com/Goldloli/xiaoai-deepseek-lx04) — LX04 接 DeepSeek 问答
- [MaxCaiLC/twrp_xiaomi_lx04_device_tree](https://github.com/MaxCaiLC/twrp_xiaomi_lx04_device_tree) — TWRP 设备树，救砖用

## License

MIT
