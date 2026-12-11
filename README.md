# LX04 Desk Panel

[![Release](https://img.shields.io/github/v/release/ismallA/lx04-desk-panel?color=3DDC97)](https://github.com/ismallA/lx04-desk-panel/releases)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-8.1%20%C2%B7%20macOS%2011%2B-lightgrey)]()

把吃灰的**小米小爱触屏音箱 LX04**（2018 年，Android 8.1）变成 Mac 的桌面副屏：

- 🎙 **当麦克风** —— 音箱阵列麦 → Mac 的 BlackHole，Zoom / 飞书 / 腾讯会议直接选它，Siri 也能用
- 💰 **DeepSeek 余额与用量** —— 余额为主视觉，本月/今日 token 与花费，点开是 30 天柱状图
- 🚀 **Mac 应用启动器** —— 自动枚举应用（中文名 + 真实图标 + 拼音索引），点一下就在 Mac 上打开
- ☀ **亮度调节** —— 常驻前台时系统下拉拉不出来，面板内自己解决
- 🔁 **开机自启 + 前台守护** —— 通电即用，被桌面挤掉会自动回前台

> 不是画饼项目：下面每个功能都在真机上跑通，连踩过的坑一起写进仓库。

![应用网格](docs/images/apps.png)

---

## 三步跑起来

```bash
# 1) 音箱：装 APK（Release 里下，不用编译）
adb install -r lx04-panel-v0.1.8.apk
adb shell appops set com.lx04.panel WRITE_SETTINGS allow   # 亮度需要
adb shell am start -n com.lx04.panel/.MainActivity          # 先手动跑一次，否则收不到开机广播

# 2) Mac：装设置面板（DMG 拖进「应用程序」即可），或命令行
./scripts/install_mac.sh

# 3) 音箱上点「推流」，会议软件里把麦克风选成 BlackHole 2ch
```

详细步骤见下面的「安装」和「Mac 端」两节。

---

## 安装

### 音箱端（APK）

从 [Releases](https://github.com/ismallA/lx04-desk-panel/releases) 下载 `lx04-panel-vX.Y.Z.apk`：

```bash
adb install -r lx04-panel-v0.1.8.apk
adb shell appops set com.lx04.panel WRITE_SETTINGS allow
adb shell am start -n com.lx04.panel/.MainActivity
```

- CI 用**固定密钥**签名，**不同版本可以直接覆盖安装**（不用担心签名冲突）
- 前提：音箱已刷入支持 root / adb 的固件（在 **SP6 官改** `mi_lx04-userdebug 8.1.0` 上验证）
- 从源码编译：

  ```bash
  export JAVA_HOME=$(brew --prefix openjdk@17)
  printf 'sdk.dir=%s\n' "$(brew --prefix)/share/android-commandlinetools" > local.properties
  ./gradlew :app:assembleDebug        # 自带 wrapper，不用预装 gradle
  adb install -r app/build/outputs/apk/debug/app-debug.apk
  ```

### WiFi ADB（不插数据线也能装 APK）

这台设备的官改固件在 `/vendor/build.prop` 里写死了 `service.adb.tcp.port=5555`，
**开机 adbd 就监听 TCP，重启也不会丢**，所以装包、跑命令都不需要数据线：

```bash
adb connect 192.168.8.56:5555
adb -s 192.168.8.56:5555 install -r lx04-panel-v0.1.8.apk
```

仓库里有个小工具封装了常用操作（IP 自动取 `~/.lx04_device_ip`）：

```bash
./scripts/adb_wifi.sh                    # 连接
./scripts/adb_wifi.sh install x.apk      # 装 APK
./scripts/adb_wifi.sh shell "pm list packages | grep lx04"
./scripts/adb_wifi.sh reboot
```

> ⚠️ 5555 对整个局域网开放，且该固件没有开 adb 授权校验 —— 同一网段的人都能拿到
> root shell。只在可信网络里用；换到公共网络记得 `adb disconnect` 或关掉 WiFi。

注意这跟面板自己的 **WiFi 直连**（17890/17891）是两回事：面板不走 adb，
adb-over-WiFi 只用来装包和调试。

### Mac 端（DMG / 脚本二选一）

**A. App（推荐）** —— Release 里下 `LX04Panel-x.y.z.dmg`，拖进「应用程序」打开：

| 界面里能配 | 说明 |
|---|---|
| 连接方式 | 自动（优先 WiFi）/ 固定 WiFi IP / 只走 USB；「通过 adb 检测」自动读音箱 IP |
| DeepSeek 余额 Key | `sk-` 开头的官方 API Key |
| 用量令牌 | 网页 `userToken`，可选，用于查用量 |
| 开机自启动 | 勾上即注册 launchd 服务，登录就跑、崩了自动拉起 |
| 服务状态 / 日志 | 底部实时显示「服务运行中 · 音箱可达」和最近日志 |

点红叉只是收进菜单栏（右上角 **◧**），要退出走菜单里的「退出 LX04 Panel」。

> App 是 ad-hoc 签名、未公证。首次打开被拦时：右键 → 打开，或
> `xattr -dr com.apple.quarantine "/Applications/LX04 Panel.app"`

自己构建：`./scripts/build_macos_app.sh --dmg` → `dist/LX04Panel-x.y.z.dmg`

**B. 命令行** —— 效果等价，把 host 注册成 LaunchAgent：

```bash
./scripts/install_mac.sh                     # 自动探测音箱
./scripts/install_mac.sh --ip 192.168.8.56   # 路由器做了静态租约时固定 IP
./scripts/install_mac.sh --uninstall         # 卸载
```

| 项 | 值 |
|---|---|
| plist | `~/Library/LaunchAgents/com.ismall.lx04-host.plist` |
| 日志 | `~/Library/Logs/lx04-host.log` |
| 立即重启 | `launchctl kickstart -k gui/$(id -u)/com.ismall.lx04-host` |

### 前置条件

**音箱**：LX04 + 支持 root/adb 的固件；能传数据的 Micro USB 线（有些线只能充电）；**必须接原装 12V 电源适配器**（原因见 FAQ）。动手前先全盘备份：[docs/FLASH-BACKUP.md](docs/FLASH-BACKUP.md)。

**Mac**：macOS 11+；`brew install android-platform-tools`；`brew install --cask blackhole-2ch`；`python3 -m pip install --user sounddevice`（**不需要 numpy**）。

---

## 音箱端系统改动（必做）

面板想在 LX04 上正常工作，有四处系统改动。**全部可逆**，但刷机 / 恢复出厂会还原。

先挂成可写：

```bash
adb shell "mount -o rw,remount /"
adb shell "mount -o rw,remount /vendor"
```

| 目标 | 命令 | 为什么要动它 |
|---|---|---|
| 小爱桌面 | `mv /system/app/MicoLauncher/MicoLauncher.apk{,.disabled}` | 会和面板抢 HOME，开机时来回顶 |
| 小爱语音 | `mv /system/app/MicoVoip/MicoVoip.apk{,.disabled}` | 语音/通话链路会抢麦克风 |
| 米家 | `mv /system/app/MiSmartHome/MiSmartHome.apk{,.disabled}` | 开机自启一堆后台服务，1GB RAM 的设备扛不住 |
| **唤醒引擎** | `mv /system/bin/MiVpmService{,.disabled}`，并在 `/vendor/etc/init/hw/init.project.rc` 的 `service mivpm` 下面加一行 `    disabled` | **最关键**：它常驻占着 16 kHz 采集，别处申请 48 kHz 拿到的全是静音 |

改完重启生效：

```bash
adb reboot
```

> **为什么改名而不是 `pm disable`**：官改 ROM 会在开机时把被禁用的系统应用恢复回来（`pm disable`、`pm disable-user`、`pm uninstall --user 0` 实测都会被还原），只有改文件名是彻底的。

**验证是否生效**：

```bash
# 四处改动都在
adb shell "ls /system/app/*/*.apk.disabled /system/bin/*.disabled"

# 唤醒引擎没在跑（应该没有输出）
adb shell "ps -A | grep MiVpm"

# 麦克风路由正确：期望 48000 Hz + source 1 (mic)
adb shell "dumpsys media.audio_flinger | grep -A4 'Input thread' | grep -E 'Sample rate|Audio source'"
```

### 回滚

```bash
adb shell "mount -o rw,remount /"; adb shell "mount -o rw,remount /vendor"
adb shell "mv /system/app/MicoLauncher/MicoLauncher.apk.disabled /system/app/MicoLauncher/MicoLauncher.apk"
adb shell "mv /system/app/MicoVoip/MicoVoip.apk.disabled /system/app/MicoVoip/MicoVoip.apk"
adb shell "mv /system/app/MiSmartHome/MiSmartHome.apk.disabled /system/app/MiSmartHome/MiSmartHome.apk"
adb shell "mv /system/bin/MiVpmService.disabled /system/bin/MiVpmService"
# rc 文件去掉那行 disabled（或恢复备份 /vendor/etc/init/hw/init.project.rc.bak-vpm）
adb reboot
```

> 顺带说明：开机后 HOME 仍是系统自带的 **更多桌面**（`com.gkid.gkidshow/l.l`），
> 面板在它起来之后再抢前台 —— 这个不需要改，是靠 `LOCKED_BOOT_COMPLETED` + `AlarmManager` 实现的。

### 调试用：音源覆盖

如果排查音频问题时在 `/data/local/tmp/lx04.src` 里写过音源编号，**记得删掉**，
否则面板会一直用那个音源（写 `6` = VOICE_RECOGNITION 会得到全零）：

```bash
adb shell "cat /data/local/tmp/lx04.src"     # 有内容就删
adb shell "rm -f /data/local/tmp/lx04.src"
```

## 功能

| 功能 | 说明 |
|---|---|
| **DeepSeek 余额** | 官方 `/user/balance` 接口，面板显示可用金额与是否可用 |
| **DeepSeek 用量** | 控制台内部接口：本月 / 今日 token 与花费、有效 token，点「图表」看 30 天柱状图 |
| **应用启动器** | 枚举 `/Applications`、`/System/Applications` 等，中文名 + 真实图标 + 拼音首字母索引 |
| **麦克风推流** | 48k 立体声采集 → Mac 端滤波 + AGC → BlackHole 2ch |
| **亮度调节** | 顶部 ☀ 打开面板，滑条直接改设备背光，可「跟随系统」，设置持久化 |
| **开机自启 + 守护** | `LOCKED_BOOT_COMPLETED` + `AlarmManager` 延迟拉起；`PanelService` 独立进程守前台 |
| **传输自适应** | WiFi 直连优先，失败退回 USB adb 转发；恢复后自动升回无线 |

---

## 架构

```
┌───────────────────────────┐                                    ┌────────────────────────────┐
│ LX04 (Android 8.1, root)  │   17891  控制通道 JSON 行协议       │ Mac                        │
│                           │ ◄────────────────────────────────► │  host/panel_host.py        │
│  额度页 / 启动页 / 图表页  │   17890  音频裸流 48k stereo s16le  │   ├─ mic_dsp.py  滤波+AGC  │
│  PanelService (:guard)    │ ─────────────────────────────────► │   ├─ audio_out → BlackHole │
│                           │   17892  图标 PNG（HTTP 按需）      │   ├─ apps.py     枚举应用  │
│                           │ ◄───────────────────────────────── │   ├─ quota.py    余额      │
└───────────────────────────┘                                    │   ├─ ds_usage.py 用量      │
         ▲                                                       │   └─ icons.py    图标服务  │
         └──── USB（adb forward/reverse）或 WiFi（局域网 TCP）────┘
```

音箱端是 **ServerSocket**（因为 `adb forward` 只能 Mac 主动连），Mac 端主动连它。

---

## 传输方式：USB / WiFi 自动切换

```bash
python3 host/panel_host.py                          # 默认：先试 WiFi，不通自动退回 USB
python3 host/panel_host.py --usb                    # 强制 USB + adb 转发
python3 host/panel_host.py --direct 192.168.8.56    # 强制 WiFi
```

- **WiFi 直连**：设备本来就监听所有网卡，Mac 直接连局域网 IP 即可，App 端零改动。实测 48k 立体声 **171 KB/s**（理论上限 192）
- **自动降级**：连不上（或连续失败 5 次）就退回 adb 转发；USB 模式下每 60 秒试一次 WiFi，通了自动升回
- **探活**：控制通道 15 秒无数据就发 ping —— WiFi 断了 TCP 不会自己报错，只能一直卡在 `recv` 里
- 设备 IP 会变，建议路由器做**静态租约**；最近成功的 IP 缓存在 `~/.lx04_device_ip`

---

## 配置（都可选）

| 项 | 作用 | 不配会怎样 |
|---|---|---|
| `~/.lx04_deepseek_key` | 余额查询用的 `sk-` Key | 回退读 `~/.hermes/.env`；都没有则灰字「Mac 端未配置 API Key」 |
| `~/.lx04_ds_user_token` | 用量查询用的网页令牌 | 灰字「用量：未配置网页令牌（可选）」，余额不受影响 |

```bash
bash scripts/set_key.sh        # 交互式写 Key（不回显，写完自动验证）
bash scripts/ds_token.sh       # 从已登录的 Chrome 自动读网页令牌
```

> 网页令牌会过期（几十天），过期后重跑 `ds_token.sh`。用量接口是平台内部接口，改版会让用量变成灰字，不影响余额。

## 亮度

顶部 ☀ → 滑条调系统背光（`Settings.System.SCREEN_BRIGHTNESS`）+「跟随系统」，值存在 `panel_brightness`，重启沿用。

需要 `WRITE_SETTINGS`，安装后授权一次：

```bash
adb shell appops set com.lx04.panel WRITE_SETTINGS allow
```

没授权时会退回窗口亮度（只影响本应用，效果不明显）。

---

## 常见问题

**怎么让 Siri 用上音箱的麦克风**

Mac mini 没有内置麦克风，系统里唯一的输入设备是 BlackHole —— 而 **Siri 不接受
`transport = Virtual` 的设备**，会直接报「无法使用 Siri，请使用麦克风」
（日志里是 `SiriUIDismissalReasonNoValidMicrophone`）。

Mac 设置面板启动时会自动把 BlackHole 包一层**聚合设备**（名字 `LX04 Mic`），
transport 变成 `Aggregate`，Siri 就认了，并自动把它设为默认输入：

```
BlackHole 2ch   transport = Virtual     → Siri 拒绝
LX04 Mic        transport = Aggregate   → Siri 正常录音
```

这个聚合设备由 App 自动创建（删掉也会重建），不需要手动操作。之后正常唤起 Siri
（菜单栏 Siri 图标 / 系统快捷键）即可，Siri 听到的就是 LX04 的麦克风。

> 前提是音箱「推流」开着；没推流时 Siri 听到的是静音。
> 不建议开「嘿 Siri」：BlackHole 是全局默认输入，会一直听音箱所在房间的声音。

**Siri / 会议软件听不到声音，但面板显示「推流中」**

按顺序查三件事：

```bash
# ① 有没有别的进程抢麦（小爱语音引擎 MiVpmService 会常驻占 16kHz 采集）
adb shell "dumpsys media.audio_flinger | grep -A6 'Input thread' | grep -E 'Sample rate|Audio source'"
#   正常：48000 Hz + source 1 (mic)
#   被抢：16000 Hz + source 6 (voice recognition)

# ② 系统默认输入是不是 BlackHole
system_profiler SPAudioDataType | grep -A2 "Default Input"

# ③ 数据到底有没有进 BlackHole（峰值应远大于 0）
python3 scripts/bh_test.py
```

Mac mini 没有内置麦克风，系统里唯一的输入设备就是 BlackHole —— 不推流时 Siri 报「未连接麦克风」是正常现象。

**音箱无限重启（20~30 秒一次）**

先看供电，不要先怀疑代码：

```bash
adb shell dumpsys battery | grep -E "AC powered|USB powered"
```

`AC powered: false` 说明**没接原装 12V 适配器**，只靠 Mac 的 USB 口 500mA 供电。LX04 跑 WiFi + 屏幕 + 音频时电流不够，电压塌陷会让 SoC 直接复位（MTK 记录 `Last boot reason: usb`，内核日志里没有任何 panic）。插上电源适配器即可。

**装新版本报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`**

正常情况不会 —— CI 用固定密钥签名。只有你自己本地编译过（用另一把 debug key）才会冲突，`adb uninstall com.lx04.panel` 后重装。

**面板状态在「推流中 / 未连接」之间来回跳**

先看 host 日志里音频连接是不是每秒重连一次：

```bash
tail -f ~/Library/Logs/lx04-host.log | grep 音频通道
```

如果反复出现「已连接（累计 ~165 KB）→ 断开」，说明有**第三方在探测端口**。

音箱的控制/音频通道是**单客户端**设计：新连接进来会把旧客户端踢掉。所以任何外部
`nc -z` / 端口扫描 / 监控探活都会把 host 正在用的连接打断。Mac 设置面板早期就是
每 3 秒探一次端口，导致状态一直跳 —— 现在改成读 host 写的 `~/.lx04_status.json`，
不再自己连端口。

**应用图标不更新 / 新装的 App 不出现**

- 新装/卸载：host 每 8 秒轮询目录，自动重推
- 应用升级换了图标：host 用 `.app` 的 mtime 当版本号，自动失效重下（≤8 秒）
- 想立刻刷新：重启 host，或 `touch -m /Applications/X.app` 只刷一个
- 图标只在「启动」页加载，停在额度页不会去取

---

## 真机上的硬骨头（详见 [AGENTS.md](AGENTS.md)）

这台 2018 年的设备有几个反直觉的坑，不写出来会浪费别人几天：

1. **麦克风必须立体声采集**：设备是 3 通道 AEC 布局（2 麦 + 1 参考），单声道下混会把语音**抵消成静音**，看起来像"麦克风坏了"
2. **采到的声音必须滤波**：原始信号里 62/70Hz 轰鸣比语音高约 5 个数量级，不滤掉听感"又慢又低"。链路：左右平均 → 300Hz 四阶高通 → 4kHz 四阶低通 → AGC
3. **要抢 `LOCKED_BOOT_COMPLETED`**：`BOOT_COMPLETED` 比 HOME 晚十几秒；`onReceive` 里不能 `sleep`（进程会被当空进程回收），必须用 `AlarmManager`
4. **小爱的语音引擎会常驻抢麦**：`/system/bin/MiVpmService` 一直占着 16kHz 采集，必须停用（见 AGENTS.md 的回滚命令）
5. **系统应用的中文名只能靠 `mdls`**：macOS 13+ 的 `zh_CN.lproj` 常常是空目录
6. **`adb forward` 设备重启就失效**：规则挂在 adbd 上，host 必须常驻看护、每 5 秒自检重建

---

## 目录结构

```
app/                     Android 端（零依赖，无 AndroidX，targetSdk 28）
  MainActivity.java      两个 tab、singleTask、亮度面板、开机撤闹钟
  QuotaPage.java         主页：余额 + 用量 + 麦克风行
  UsageChartPage.java    Canvas 自绘的用量柱状图
  LaunchPage.java        应用网格 + 拼音索引条
  IconLoader.java        图标下载与版本化缓存
  PanelService.java      独立进程的前台守护
  MicStreamer.java       48k 立体声采集 + 实时节流

host/                    Mac 端（纯标准库）
  panel_host.py          主控：传输选择、控制通道、额度轮询、音频链路
  mic_dsp.py             高通 / 低通 / AGC
  apps.py                应用枚举 + 中文名 + 厂商前缀合并 + 拼音首字母
  quota.py               余额（三级凭据回退）
  ds_usage.py            用量（控制台内部接口）
  icons.py               图标抽取（sips）+ 本地 HTTP 服务

macapp/                  Mac 设置面板（Swift + AppKit，swiftc 直接编译）
scripts/                 运维小工具（取令牌、配 key、自检、打包 DMG）
docs/                    协议、刷机备份、配置总览
```

## 技术约束（为什么这么写）

- **零依赖、无 AndroidX**：LX04 只有 1GB RAM / 4GB eMMC，APK 约 39KB
- **`targetSdk = 28`**：刻意压低，避开新版权限模型
- **音频裸 PCM 无帧头**：单向点对点，排错时可以直接 `nc` / `ffplay`
- **图标走 HTTP 按需拉**：近百个图标塞进控制通道会让弱设备解析卡顿
- **DSP 放 Mac 端**：Android 只负责采集，滤波和 AGC 在 Mac 上迭代更快

## 协议

见 [docs/PROTOCOL.md](docs/PROTOCOL.md)：控制通道一行一个 JSON，音频通道裸 PCM。

## 签名

CI 用固定密钥签名，不同版本可直接覆盖安装。

- 密钥库在仓库外的 `~/.lx04-signing/lx04.jks`，base64 存进仓库 Secret `SIGNING_KEY`
- 证书指纹（SHA-256）：`AE:4E:A5:C1:FA:96:A1:A0:BB:72:DE:8C:02:B1:D2:8D:D1:3C:86:01:F5:75:07:B9:12:40:4A:29:AE:BE:82:87`
- 没配 Secret 时自动回退普通 debug 签名，不影响本地编译

```bash
keytool -genkey -v -keystore lx04.jks -alias lx04 -keyalg RSA -validity 10000
base64 -i lx04.jks | pbcopy     # → Settings → Secrets → SIGNING_KEY
```

> 密钥库丢了就再也无法覆盖升级，务必单独备份。

## 已知限制

- 小爱桌面 / 语音包被改名停用（`.apk.disabled`）—— 麦克风同一时刻只能一个客户端占用；想恢复小爱，改回文件名重启即可（见 `docs/CONFIG-MAP.md`）
- 用量接口是平台内部接口，随时可能改版；失败时面板只降级成灰字
- WiFi 模式下设备 IP 靠 DHCP，建议在路由器做静态租约

## 相关项目

- [ndpyzwy-0w0/LX04-BRIDGE](https://github.com/ndpyzwy-0w0/LX04-BRIDGE) — Windows 版同类方案，本项目参考了它的通道设计
- [Goldloli/xiaoai-deepseek-lx04](https://github.com/Goldloli/xiaoai-deepseek-lx04) — LX04 接 DeepSeek 问答
- [MaxCaiLC/twrp_xiaomi_lx04_device_tree](https://github.com/MaxCaiLC/twrp_xiaomi_lx04_device_tree) — TWRP 设备树，救砖用

## License

MIT，见 [LICENSE](LICENSE)。
