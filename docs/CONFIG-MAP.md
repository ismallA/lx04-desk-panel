# 配置总览：所有设置写在哪

把 LX04 面板这套东西改过的地方全部列出来，方便回溯和回滚。
分三块：**音箱系统** / **Mac** / **仓库代码**。

---

## 一、音箱（LX04）系统层

这些是改 `/system` 和 `/vendor` 的，**重启不会丢**，但要恢复必须手动改回去。

| 改了什么 | 位置 | 怎么改的 | 怎么回滚 |
|---|---|---|---|
| 关掉小爱桌面 | `/system/app/MicoLauncher/MicoLauncher.apk.disabled` | `mv ...apk ...apk.disabled` | 改回 `.apk` + 重启 |
| 关掉小爱语音 | `/system/app/MicoVoip/MicoVoip.apk.disabled` | 同上 | 同上 |
| 关掉米家 | `/system/app/MiSmartHome/MiSmartHome.apk.disabled` | 同上 | 同上 |
| 保持唤醒引擎供电 | `/vendor/etc/init/hw/init.project.rc`（`service mivpm` 段未加 disabled） | 曾经加过又还原 | 原始版本在 `init.project.rc.bak`（同目录）|

> 注意：`/system` 和 `/vendor` 改之前要 `adb remount`，重启后恢复只读，**每次改都要重新 remount**。

## 二、音箱（LX04）运行层

| 配置 | 位置 | 说明 |
|---|---|---|
| 默认桌面 = 更多桌面 | `/data/system/users/0/package-restrictions.xml` | 用 `cmd package set-home-activity com.gkid.gkidshow/l.l` 设置 |
| 开机自启推流 | `/data/data/com.lx04.panel/shared_prefs/lx04.xml` → `auto_stream_on_boot=true` | App 内勾选，或 `adb shell` 直接改这个 xml |
| 面板 App | `/data/app/com.lx04.panel-*/base.apk` | `adb install -r app-debug.apk` |

## 三、Mac 端

| 配置 | 位置 | 说明 |
|---|---|---|
| DeepSeek API Key | ① 环境变量 `DEEPSEEK_API_KEY` → ② `~/.lx04_deepseek_key`（600） → ③ `~/.hermes/.env` | 三级回退，**通常无需配置**（直接复用 Hermes 的 key）。换账号用 `scripts/set_key.sh`，检查用 `--check`，去掉用 `--remove` |
| 虚拟声卡 | `/Library/Audio/Plug-Ins/HAL/BlackHole2ch.driver` | `brew install --cask blackhole-2ch` |
| sounddevice | `~/Library/Python/3.9/lib/python/site-packages/sounddevice.py` | `pip install --user sounddevice` |
| 系统默认输入 | macOS 声音设置（当前 = BlackHole 2ch） | Mac mini 无内置麦克风，见下 |
| adb 转发 | **不持久**，运行时才有 | `adb forward tcp:17890/17891` + `adb reverse tcp:17892`（图标），host 每 5 秒自检重建 |
| 应用图标 | `~/.cache/lx04_icons/*.png`（Mac）；设备 `cacheDir/icons/` | host 用 `sips` 把 icns 转 PNG，经 17892 端口按需下发 |

> **Mac mini 没有内置麦克风**，系统里唯一的输入设备就是 BlackHole。
> 所以默认输入一旦切成 BlackHole：不推流时全静音，"嘿 Siri" 也无法唤醒（需要真实麦克风）。

## 四、仓库里的代码（`~/Projects/lx04-desk-panel`）

| 文件 | 作用 |
|---|---|
| `host/panel_host.py` | 主控：adb forward 看护、控制通道、额度轮询、音频接 DSP |
| `host/mic_dsp.py` | 实时后处理：左右平均 → 300Hz 四阶高通 → 4kHz 低通 → AGC |
| `host/quota.py` | DeepSeek 余额（key 从环境变量或 `~/.lx04_deepseek_key`） |
| `host/icons.py` | 应用图标抽取（sips）+ 本地 HTTP 服务（127.0.0.1:17892）|
| `host/audio_out.py` | 写 BlackHole（无 sounddevice 时退化到 stdout） |
| `app/.../MicStreamer.java` | 48k 立体声采集，3840 字节/20ms，按实时速率节流 |
| `app/.../QuotaPage.java` | 主页：余额 + 底部麦克风行（推流按钮 / 开机自启） |
| `app/.../BootReceiver.java` | `LOCKED_BOOT_COMPLETED` + 5/12/22/34 秒四连闹钟 |
| `app/.../MainActivity.java` | 双 tab、singleTask、到前台撤闹钟、按需自动推流 |
| `scripts/mic_takeover.sh` | 让麦/还麦（现在小爱已摘，基本不用了） |
| `scripts/bh_test.py` | 从 BlackHole 录 10 秒自检 |
| `scripts/set_key.sh` | 配置/检查/删除 DeepSeek key（交互式、不回显、自动验证）|
| `AGENTS.md` | 踩坑总账（最容易忘的那些）|

## 五、启动顺序（当前行为）

```
上电 → 更多桌面 0s → 面板 +5~6s（LOCKED_BOOT 闹钟）→ 自动推流 +2s
```

## 六、一次性恢复原厂状态

```bash
adb root && adb remount
adb shell "mv /system/app/MicoLauncher/MicoLauncher.apk.disabled /system/app/MicoLauncher/MicoLauncher.apk"
adb shell "mv /system/app/MicoVoip/MicoVoip.apk.disabled     /system/app/MicoVoip/MicoVoip.apk"
adb shell "mv /system/app/MiSmartHome/MiSmartHome.apk.disabled /system/app/MiSmartHome/MiSmartHome.apk"
adb shell "cp /vendor/etc/init/hw/init.project.rc.bak /vendor/etc/init/hw/init.project.rc"
adb reboot
```

需要连系统一起回原厂：用 `~/lx04-backup/20261205/` 的整盘镜像重新刷（`mediatek-device-ops` 技能里有流程）。
