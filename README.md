# lx04-desk-panel

把小米小爱触屏音箱 **LX04**（2018 年的 Android 8.1 设备）改造成 Mac 的桌面小面板：
**当麦克风用、一眼看 DeepSeek 余额和用量、一键启动 Mac 上的应用**。

> 不是模拟器项目 —— 下面每个功能都在真机上跑通并验证过，包括踩过的那些坑。

## 直接下载（不用编译）

去 [Releases](https://github.com/ismallA/lx04-desk-panel/releases) 下 `lx04-panel-vX.Y.Z.apk`，
然后：

```bash
adb install -r lx04-panel-v0.1.0.apk
adb shell am start -n com.lx04.panel/.MainActivity
```

Mac 那一半是 Python，不需要编译，见下面「快速开始」。

> APK 用 CI 生成的 debug 签名，仅供侧载；前提是音箱已刷入支持 root / adb 的固件。
>
> ⚠️ **每个 release 的签名可能不同**（GitHub runner 每次生成新的 debug keystore），
> 所以从旧版本升级时如果报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，先 `adb uninstall com.lx04.panel` 再装。
> 自己本地编译的版本同理。需要「可无缝升级」的正式签名见下方「签名」一节。

## 功能

| 功能 | 说明 |
|---|---|
| **DeepSeek 余额 + 用量** | 余额走官方 API；用量走控制台内部接口（本月/今日、总 token 与有效 token），点「图表」看 30 天柱状图 |
| **Mac 应用启动器** | 自动枚举 Mac 应用（含系统应用，中文名 + 真实图标），点一下 `open -a`；右侧拼音首字母索引快速定位 |
| **麦克风推流** | 音箱麦克风 → Mac 的 BlackHole，Zoom / 腾讯会议可直接选它 |
| **开机自启 + 前台守护** | 更多桌面先起、面板 6 秒后接管；被桌面挤掉会自动回前台 |

![应用网格](docs/images/apps.png)

> 截图里只有应用网格：余额/用量页含真实金额，公开仓库不放。

## 架构

```
┌──────────────────────────┐        USB (adb forward / reverse)        ┌──────────────────────────┐
│  LX04 (Android 8.1, root)│                                           │  Mac                     │
│                          │  17890  PCM 48k 立体声 s16le  ──────────► │  host/panel_host.py      │
│  ┌────────────────────┐  │                                           │   ├─ mic_dsp.py 滤波+AGC  │
│  │ 额度（余额/用量/图表）│  │  17891  JSON 行协议          ◄──────────► │   ├─ audio_out → BlackHole│
│  │ 启动（网格+索引+图标）│  │              apps / quota / launch        │   ├─ apps.py    枚举应用  │
│  └────────────────────┘  │                                           │   ├─ quota.py   余额      │
│                          │  17892  应用图标 PNG（HTTP，按需） ◄────── │   ├─ ds_usage.py 用量     │
│  PanelService(:guard)    │                                           │   └─ icons.py   图标服务  │
└──────────────────────────┘                                           └──────────────────────────┘
```

## 前置条件

**音箱**

- 小米 LX04 触屏音箱，刷入支持 root / adb 的固件（本项目在 **SP6 官改** `mi_lx04-userdebug 8.1.0` 上验证）
- 能传数据的 Micro USB 线（有些线只能充电）
- **动手前必须先全盘备份**，流程见 [docs/FLASH-BACKUP.md](docs/FLASH-BACKUP.md)

**Mac**

- macOS 13+，`brew install android-platform-tools`
- 虚拟声卡：`brew install --cask blackhole-2ch`
- Python 依赖：`python3 -m pip install --user sounddevice`（**不需要 numpy**）

## 快速开始

```bash
git clone https://github.com/ismallA/lx04-desk-panel.git
cd lx04-desk-panel

# 1. 编译并安装 App
export JAVA_HOME=$(brew --prefix openjdk@17)
printf 'sdk.dir=%s\n' "$(brew --prefix)/share/android-commandlinetools" > local.properties
./gradlew :app:assembleDebug      # 自带 wrapper，不需要预装 gradle
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.lx04.panel/.MainActivity   # 先手动跑一次，否则收不到开机广播

# 2. 起 Mac 端
python3 host/panel_host.py
```

音箱上：

1. 点「推流」把麦克风送到 Mac（或勾「开机自启」让它自己开）
2. Zoom / 会议软件里把麦克风选成 **BlackHole 2ch**

## 亮度调节

常驻前台时系统状态栏下拉拉不出来，所以面板右上角有 **☀**：点开是亮度面板，
滑条直接改设备背光，另有「跟随系统」。设置存在 `panel_brightness`，重启后沿用。

用的是 `Settings.System.SCREEN_BRIGHTNESS`，需要 `WRITE_SETTINGS`。安装后授权一次：

```bash
adb shell appops set com.lx04.panel WRITE_SETTINGS allow
```

没授权时会退回窗口亮度（只影响本应用，效果不明显）。

## Mac 端：装 App（推荐）

去 [Releases](https://github.com/ismallA/lx04-desk-panel/releases) 下 `LX04Panel-x.y.z.dmg`，
拖进「应用程序」，打开即可。界面里能配置：

- **连接方式**：自动（优先 WiFi）/ 固定 WiFi IP / USB adb；「通过 adb 检测」会自动读音箱 IP
- **DeepSeek 余额 Key**（`sk-` 开头）和 **用量令牌**（网页 userToken，可选）
- **开机自启动**：勾上就注册成 launchd 服务，登录后自动跑、崩了自动拉起
- 底部实时显示服务状态、音箱是否可达，以及最近日志

> App 是 ad-hoc 签名、未做公证。首次打开如果被拦，右键 → 打开，或
> `xattr -dr com.apple.quarantine "/Applications/LX04 Panel.app"`。

自己从源码构建：

```bash
./scripts/build_macos_app.sh --dmg     # → dist/LX04Panel-x.y.z.dmg
```

## Mac 端：脚本安装（命令行）

不想装 App 的话，脚本方式等价：


音箱那一半是 APK，Mac 这一半是个 Python 进程。装成系统服务，**开机自动起、崩了自动拉起**：

```bash
./scripts/install_mac.sh              # 自动探测音箱 IP（先不加 --ip）
./scripts/install_mac.sh --ip 192.168.8.56   # 路由器已做静态租约时固定 IP
./scripts/install_mac.sh --uninstall  # 卸载
```

安装脚本会检查 python3 / sounddevice / BlackHole / 密钥文件，然后把
`host/panel_host.py` 注册成 LaunchAgent（`com.ismall.lx04-host`）：

| 项 | 值 |
|---|---|
| plist | `~/Library/LaunchAgents/com.ismall.lx04-host.plist` |
| 日志 | `~/Library/Logs/lx04-host.log` |
| 立即重启 | `launchctl kickstart -k gui/$(id -u)/com.ismall.lx04-host` |
| 停止 | `./scripts/install_mac.sh --uninstall` |

装好以后不用再管：Mac 登录就跑，音箱重启也会自动重连（控制通道每 2 秒重试，
连续失败会自动重新选 USB / WiFi）。

## 传输方式（USB / WiFi 自动切换）

```bash
python3 host/panel_host.py           # 默认：先试 WiFi，不通自动退回 USB
python3 host/panel_host.py --usb     # 强制 USB + adb 转发
python3 host/panel_host.py --direct 192.168.8.56   # 强制 WiFi
```

- **WiFi 直连**：设备是 ServerSocket，本来就监听所有网卡，Mac 直接连它局域网 IP 即可，
  App 端零改动。实测 48k 立体声 171 KB/s（理论 192）。
- **自动降级**：探测不到 WiFi（或连了 5 次失败）就退回 adb 转发；USB 模式下每 60 秒
  试一次 WiFi，通了自动升回无线。控制通道带 ping 探活，否则 WiFi 断了 socket 会一直卡在 `recv` 里。
- 设备 IP 会变，建议在路由器给它做静态租约；最近一次成功连上的 IP 缓存在
  `~/.lx04_device_ip`，纯无线启动时先用它。

## 配置（都可选）

| 项 | 作用 | 不配会怎样 |
|---|---|---|
| `~/.lx04_deepseek_key` | 余额查询用的 API Key（`sk-…`） | 自动回退去读 `~/.hermes/.env`；都没有则显示「Mac 端未配置 API Key」 |
| `~/.lx04_ds_user_token` | 用量查询用的网页令牌 | 显示「用量：未配置网页令牌（可选）」，余额不受影响 |

```bash
bash scripts/set_key.sh        # 交互式写入 API Key（不回显，写完自动验证）
bash scripts/set_key.sh --check
bash scripts/ds_token.sh       # 从已登录的 Chrome 里自动取网页令牌
```

> 网页令牌会过期（几十天），过期后重跑 `ds_token.sh` 即可。

## 真机上的硬骨头（详见 [AGENTS.md](AGENTS.md)）

这台 2018 年的设备有几个反直觉的坑，不写出来会浪费别人几天：

1. **麦克风必须用立体声采集**：设备是 3 通道 AEC 布局（2 麦 + 1 参考），单声道下混会把语音**抵消成静音**，看起来像"麦克风坏了"。
2. **采到的声音必须滤波**：原始信号里 62/70Hz 轰鸣比语音高约 5 个数量级，不滤掉听感"又慢又低"。当前链路：左右平均 → 300Hz 四阶高通 → 4kHz 四阶低通 → AGC。
3. **要抢 `LOCKED_BOOT_COMPLETED`**：`BOOT_COMPLETED` 比 HOME 晚十几秒，用它界面会晚 24 秒才出来；另外 `onReceive` 里不能 `sleep`（进程会被当空进程回收），必须用 `AlarmManager`。
4. **系统应用的中文名只能靠 `mdls`**：macOS 13+ 的 `zh_CN.lproj` 常常是空目录。
5. **`adb forward` 会在设备重启后失效**：规则挂在 adbd 上，host 必须常驻看护、每 5 秒自检重建。

## 目录结构

```
app/                     Android 端（零依赖，无 AndroidX，targetSdk 28）
  MainActivity.java      两个 tab、singleTask、开机撤闹钟
  QuotaPage.java         主页：余额 + 用量 + 麦克风行
  UsageChartPage.java    Canvas 自绘的用量柱状图
  LaunchPage.java        应用网格 + 拼音索引条
  IconLoader.java        图标下载与缓存
  PanelService.java      独立进程的前台守护
  MicStreamer.java       48k 立体声采集 + 实时节流

host/                    Mac 端（纯标准库）
  panel_host.py          主控：转发看护、控制通道、额度轮询、音频链路
  mic_dsp.py             高通/低通/AGC
  apps.py                应用枚举 + 中文名 + 厂商前缀合并 + 拼音首字母
  quota.py               余额（三级凭据回退）
  ds_usage.py            用量（控制台内部接口）
  icons.py               图标抽取（sips）+ 本地 HTTP 服务

scripts/                 运维小工具（取令牌、配 key、自检、刷机辅助）
docs/                    协议、刷机备份、配置总览、路线图
```

## 技术约束（为什么这么写）

- **零依赖、无 AndroidX**：LX04 只有 1GB RAM / 4GB eMMC，APK 51KB
- **`targetSdk = 28`**：刻意压低，避开新版权限模型
- **音箱端当 ServerSocket**：`adb forward` 是 Mac → 音箱方向，只能 Mac 主动连
- **音频裸 PCM 无帧头**：单向点对点，排错时可以直接 `nc` / `ffplay`
- **图标走 HTTP 按需拉**：98 个图标塞进控制通道会让弱设备解析卡顿

## 协议

见 [docs/PROTOCOL.md](docs/PROTOCOL.md)：控制通道一行一个 JSON，音频通道裸 PCM。

## 签名

CI 用固定密钥签名，**不同版本可以直接覆盖安装**。

- 密钥库在仓库外的 `~/.lx04-signing/lx04.jks`，base64 存进仓库 Secret `SIGNING_KEY`
- 证书指纹（SHA-256）：`AE:4E:A5:C1:FA:96:A1:A0:BB:72:DE:8C:02:B1:D2:8D:D1:3C:86:01:F5:75:07:B9:12:40:4A:29:AE:BE:82:87`
- 没有配 Secret 时自动回退到普通 debug 签名，不影响本地编译

```bash
# 想自己重新签名的话
keytool -genkey -v -keystore lx04.jks -alias lx04 -keyalg RSA -validity 10000
base64 -i lx04.jks | pbcopy     # → Settings → Secrets → SIGNING_KEY
```

> 密钥库丢了就再也无法覆盖升级（用户只能卸载重装），务必单独备份。

## 已知限制

- 小爱桌面 / 语音包在本项目里被改名停用（`.apk.disabled`）—— 麦克风同一时刻只能被一个客户端占用；想恢复小爱，把文件名改回去重启即可（见 `docs/CONFIG-MAP.md`）
- Mac mini 没有内置麦克风，系统里唯一的输入设备就是 BlackHole，所以「不推流时 Siri 听不到声音」属正常
- 用量接口是平台内部接口，随时可能改版；失败时面板只降级成灰字，不影响余额

## 相关项目

- [ndpyzwy-0w0/LX04-BRIDGE](https://github.com/ndpyzwy-0w0/LX04-BRIDGE) — Windows 版同类方案，本项目参考了它的通道设计
- [Goldloli/xiaoai-deepseek-lx04](https://github.com/Goldloli/xiaoai-deepseek-lx04) — LX04 接 DeepSeek 问答
- [MaxCaiLC/twrp_xiaomi_lx04_device_tree](https://github.com/MaxCaiLC/twrp_xiaomi_lx04_device_tree) — TWRP 设备树，救砖用

## License

MIT，见 [LICENSE](LICENSE)。
