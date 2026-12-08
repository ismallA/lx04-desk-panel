# AGENTS.md

给 AI agent 的项目说明。**先读这一份，再动代码。**

## 这个项目是什么

把小米小爱触屏音箱 **LX04**（MT8167 / Android 8.1 / armeabi-v7a / 1GB RAM / 800×480 触屏）变成 Mac 的桌面小面板：

1. **麦克风** — 音箱采集 → TCP → `adb forward` → Mac 的 BlackHole 虚拟声卡
2. **应用快捷启动** — 音箱上点一下 → Mac 执行 `open -a <name>`
3. **额度显示** — 定时拉 DeepSeek 余额推给音箱

两块代码：
- `app/` — Android 端，纯 framework API，**零依赖、无 AndroidX**
- `host/` — Mac 端，Python 3，只依赖标准库 + 可选的 `sounddevice`

## 当前状态（重要）

| 模块 | 代码 | 实机验证 |
|---|---|---|
| 控制通道 / JSON 协议 | 完成 | ✅ 假音箱验证通过（apps/quota/launch 双向） |
| 麦克风采集 → PCM | 完成 | ❌ 未验证（APK 未编译） |
| 应用网格 + 点按启动 | 完成 | ❌ 未验证 |
| 额度卡片 | 完成 | ❌ 未验证 |
| Mac host | 完成 | ✅ 假音箱验证通过；音频链路实测 96000 B/s |
| Gradle 工程 | 完成 | ✅ **已构建**：`:app:assembleDebug` 通过，APK 20,757 B，SHA256 `99b94a00…a72a10f`，targetSdk 28、零依赖、无 AndroidX |

**这意味着**：两侧都能跑起来了。Mac 侧假音箱验证过；Android 侧已首次编译通过（2026-12-05），下一步是装到真机上验证麦克风、应用网格、额度三块。

## 已知的设计取舍，别改回去

- **`targetSdk = 28`**：刻意压低，避开新版权限模型。别改成 34。
- **无 AndroidX / 无第三方依赖**：4GB eMMC + 1GB RAM，每多一个库都是负担。
- **音频用裸 PCM 不带帧头**：单向点对点，排错时能直接 `nc` / `ffplay`。要改双向再上帧头。
- **音箱端当 ServerSocket**：因为 `adb forward` 是 Mac→音箱方向，只能 Mac 主动连。
- **额度显示「余额」不是「百分比」**：DeepSeek 是预充值制，做进度条是错的。

## 构建

```bash
# 需要 JDK 17 + Android SDK (compileSdk 34)
scripts/dev.sh --build-only
# 产物: app/build/outputs/apk/debug/app-debug.apk
```

**2026-12-05 实测可用的构建环境（Apple Silicon Mac）**

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
export PATH="$JAVA_HOME/bin:$PATH"                    # gradle 8.7 可放任意目录
export PATH="$HOME/lx04-backup/tools/gradle-8.7/bin:$PATH"
# SDK: /opt/homebrew/share/android-commandlinetools
#      需要 platforms;android-34 + build-tools;34.0.0 + platform-tools
printf 'sdk.dir=/opt/homebrew/share/android-commandlinetools\n' > local.properties
gradle :app:assembleDebug --console=plain
```

国内网络下列表/依赖下载都要走代理，给 gradle 加
`-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7890 -Dhttps.proxyHost=... -Dhttps.proxyPort=...`；
`sdkmanager` 用 `JAVA_TOOL_OPTIONS` 传同样的参数。

首次编译的坑：`LaunchPage` 用了 `ViewGroup.OnHierarchyChangeListener`
但没 import `android.view.ViewGroup`，报 `cannot find symbol: class ViewGroup`，
补 import 即过（commit `fc4b3f5`）。

没有 `gradlew` 时：`gradle wrapper --gradle-version 8.7`，或用 Android Studio 打开一次。

## 安装与运行

```bash
ADB=adb scripts/dev.sh          # 编译 + 安装 + 授权 + 启动 + 起 host
python3 host/panel_host.py --no-audio --once   # 只验证控制通道，6 秒退出
python3 host/panel_host.py --dry-run            # 只打印 open 命令
python3 host/panel_host.py --audio-stdout | ffplay -f s16le -ar 48000 -ch_layout mono -i -
```

权限用 adb 授，绕开弹窗：
```bash
adb shell pm grant com.lx04.panel android.permission.RECORD_AUDIO
```

## 调试要点

**音箱端**
```bash
adb logcat -s lx04.ctrl:* lx04.audio:* lx04.mic:*
```
三个 tag 分别对应控制通道、音频通道、麦克风。

**Mac 端**
```bash
python3 host/panel_host.py --log-level debug   # 打印每条收到的 JSON
adb forward --list                             # 确认两个端口都映射了
```

**没有音箱时**（桌面自测，强烈建议先跑这个）
```bash
python3 scripts/fake_device.py &                                  # 假音箱
python3 host/panel_host.py --skip-adb --no-audio --dry-run --log-level debug
```
假音箱会回放 `apps` / `quota` 并定时发 `launch`，用来验证 host 侧逻辑。
音频链路也能验：
```bash
python3 host/panel_host.py --skip-adb --audio-stdout --interval 999 > /tmp/x.raw
ls -l /tmp/x.raw    # 每秒应增长 96000 字节
```

**分层验证顺序**（不要跳步）：
1. `adb devices` 有 `device`
2. `adb install` 成功 ← **原厂固件在这里会失败，必须先刷官改**
3. App 能起来，`logcat` 看到 `listening on 17890` / `listening on 17891`
4. Mac 连上控制通道，音箱显示 `● Mac 已连接`
5. 点音箱上的应用 → Mac 真的开了
6. 点「开始推流」→ Mac 端音频通道有数据
7. BlackHole 里能选到，Zoom 能用

## 麦克风独占（最终结论）

LX04 的麦克风同一时刻只服务一路采集，而真正持麦的不是小爱桌面，是 **init 服务 `mivpm`**
（`/system/bin/MiVpmService`，定义在 `/vendor/etc/init/hw/init.project.rc`，`class late_start`）。
它是常驻唤醒引擎，一直占着 16 kHz 采集，我们 48 kHz 那条只能拿到静音。

要拿到麦克风，三处都要处理（都已在本机执行）：

| 目标 | 做法 |
|---|---|
| 小爱桌面 | `mv /system/app/MicoLauncher/MicoLauncher.apk{,.disabled}` |
| 小爱语音 | `mv /system/app/MicoVoip/MicoVoip.apk{,.disabled}` |
| **唤醒引擎 mivpm** | 在 `/vendor/etc/init/hw/init.project.rc` 的 `service mivpm` 下加一行 `    disabled`，然后 `adb remount && adb push` + `restorecon` |

实测效果（19.5 秒连续采集）：重复率 **8%**（此前 92–100%），逐秒峰值 60–437，不再中断。

**回滚**：三处的 `.disabled` 改回原名，`init.project.rc` 用同目录的 `.bak` 覆盖，重启即可。

> 代价：小爱唤醒词、语音交互、小爱桌面全部不可用。这是硬件限制 ——
> 麦克风只有一路，给了面板就没法给唤醒引擎。

## 开机自启与桌面顺序

官改 ROM 的开机行为（2026-12-05 实测）：

- HOME 是 **更多桌面** `com.gkid.gkidshow/l.l`，设置命令：
  `cmd package set-home-activity com.gkid.gkidshow/l.l`
- 我们靠 `BootReceiver` + `AlarmManager` 在 BOOT_COMPLETED 后 30 秒拉起面板，
  实测顺序 **40s 更多桌面 → 75s LX04 Panel**，之后保持前台。
- **不要在 `onReceive` 里 `Thread.sleep`**：receiver 返回后进程没有组件会被当空进程回收
  （`Killing ... empty #1`），sleep 线程随进程一起死，面板永远起不来。必须用 AlarmManager。
- 装完 APK 要先手动启动一次，否则应用处于 stopped 状态收不到 BOOT_COMPLETED。
- 更多桌面会在开机约 22 秒时自己再弹回前台，把当时在前台的活动挤掉 —— 所以延迟必须排在它之后。

### 关掉米家自启

米家 `com.xiaomi.smarthome` 是 `/system/app/MiSmartHome` 系统应用，它由
`com.xiaomi.smarthome/.service.MiuiService` 在开机时被拉起，而且**会自我恢复**：

| 手段 | 结果 |
|---|---|
| `pm revoke ... RECEIVE_BOOT_COMPLETED` | 失败（不可撤销权限）|
| `pm disable <组件>` | 重启后被清掉 |
| `pm disable-user <包>` | 重启后被系统重新启用 |
| `pm uninstall --user 0 <包>` | 重启后从 /system/app 自动重装 |
| **`mv /system/app/MiSmartHome/MiSmartHome.apk{,.disabled}`** | ✅ 彻底不再启动 |

恢复：把文件名改回去 + 重启。

## 麦克风通路的最终解法（2026-12-05 定案）

折腾了一整轮，最终可用的组合只有这一套，原因都写在下面：

| 环节 | 正确做法 | 为什么 |
|---|---|---|
| 采集通道 | **立体声** `CHANNEL_IN_STEREO` | 设备是 AEC 双麦 + 参考共 3 通道；单声道下混会把语音**抵消成静音**，只剩触摸音效 |
| 采样率 | **48000**（立体声，3840 字节/20ms） | 16k/48k 都能采到正确数据，但 48k 是设备原生，少一层重采样 |
| 左右声道 | 平均 `(L+R)/2` | 两路相关度 0.95，平均后信噪比最好 |
| 高通 | **300Hz 四阶**（两级 biquad） | 原始信号里 62/70Hz 轰鸣比语音高约 5 个数量级，不滤掉听着"又慢又低" |
| 低通 | **4000Hz 四阶** | 去掉 5.3kHz 附近的杂散尖峰 |
| 增益 | **AGC**（目标 RMS 3500，上限 300x） | 原始语音峰值仅 300–800/32767，固定增益会忽大忽小 |
| 输出 | 48k 单声道 s16le | 直接喂 BlackHole |

实现：`host/mic_dsp.py`（`MicDSP`），`panel_host.py` 默认启用，`--no-dsp` 可关闭对比。
性能：23 倍实时（纯 Python，M6）。

### 走过的弯路（别再重复）

- **不是采样率问题**：16k 与 48k 配置下 500Hz 测试音的周期分别是 32 / 96 样本，设备会正确重采样。
- **不是位宽问题**：字节统计显示 16bit 布局正常，静音时就是 0/±1 LSB 的数字静音。
- **不是"选错麦克风"**：只有一个输入设备（Built-In Mic, id 4），但它是 **3 通道 AEC 布局**，单声道下混会抵消。
- **ALSA 直采走不通**：`d=3` 是下行回环（放什么录什么），`d=1/d=6` 打不开，`d=8` 全零。
- **`tinyplay` 会变速**：拿它做频率标定会得出错误结论，用自相关测周期才可靠。

## 常见坑

- **原厂固件装不了 APK**。这是所有 LX04 玩法的共同前提，不是本项目的 bug。
- **麦克风被小爱独占（2026-12-05 真机实测）**：LX04 的 MTK audio HAL **不支持并发采集**，
  `com.xiaomi.micolauncher`（小爱桌面/唤醒引擎）常驻持有麦克风，第三方 App 再申请只能拿到
  静音零帧（读得飞快、速率虚高、内容全零）。推流前必须让小爱释放：
  ```bash
  scripts/mic_takeover.sh on     # 停用小爱桌面
  scripts/mic_takeover.sh off    # 用完恢复
  ```
  让麦期间小爱唤醒词与桌面不可用 —— 硬件限制，同一时刻只有一路采集。
- **UI 线程写 socket 会崩**：`NetworkOnMainThreadException` 直接杀掉进程（点应用时必现）。
  所有 socket 写入必须走后台线程，`ControlChannel.send()` 已改为单线程队列。
- **采集不节流会虚高 5 倍**：MTK HAL 在缓冲未更新时立刻返回旧数据，必须按
  `SAMPLE_RATE*2 字节/秒` 节流，并按 HAL 周期（48k 下 1920 字节）读，否则大量重复帧。
- **只能充电的数据线**：`adb devices` 空的，先换线。
- **`AudioRecord` 拿不到数据**：Android 8.1 并发采集比 10 宽松，通常能拿到；拿不到就查小爱是否占用，或降级成「按住说话」。
- **拔线后 `adb forward` 失效**：host 的重连循环只重连 socket，不重建 forward。需要时重跑 `dev.sh` 或在 host 里补一个 `adb forward` 守护（见 ROADMAP）。
- **GridView 高度不重测**：Android 8.1 的老问题，`LaunchPage` 里已经用 `setOnHierarchyChangeListener` 兜过一次，改布局时注意。

## 优先级路线

1. **先让它编译过**（当前最高优先级）
2. 跑通控制通道，验证点按启动
3. 验证麦克风链路（这一步最可能出问题，取决于固件）
4. 额度卡片（最简单，放最后）
5. 之后才考虑：图标传输、后台 Service、断线重建 forward、局域网直连

## 不要做的事

- 不要为了"修好编译错误"引入 AndroidX 或任何第三方库
- 不要伪造额度数据（拿不到就显示「查询失败」，不要显示 0.00）
- 不要把 `targetSdk` 提到 29+
- 不要在没备份的情况下建议用户刷机（见 `docs/FLASH-BACKUP.md`）
## 手动写 SharedPreferences 的坑（2026-12-08）

用 root 直接 `echo > /data/data/<pkg>/shared_prefs/x.xml` 恢复配置时，
文件会带 root 的 SELinux 标签，**App 自己读不到**（`run-as` 也会 Permission denied），
表现为：开关显示未勾选、开机自启不生效，但文件内容看着是对的。

写完必须补两步：

```bash
adb shell "chown <uid>:<uid> /data/data/<pkg>/shared_prefs/x.xml"
adb shell "restorecon -v /data/data/<pkg>/shared_prefs/x.xml"
adb shell "ls -Z /data/data/<pkg>/shared_prefs/x.xml"   # 应带 :cNNN,cNNN 分类
```

判断标准：`adb shell run-as <pkg> cat shared_prefs/x.xml` 能读出来才算对。
