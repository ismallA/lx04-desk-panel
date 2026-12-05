# 刷机与备份（LX04 / x04g）

**这份文档只讲"动手前必须做什么"。刷机方案本身会变，以你参考的教程为准。**

## 为什么备份不可跳过

LX04 是 2019 年的机器，eMMC 有明确的通病（用几年后掉盘、卡死）。刷机一旦中断：

- 没有全盘备份 → 设备可能彻底无法恢复，只能买扩容改机
- 丢了 `proinfo.bin` → SN 丢失，救回系统也可能串号
- 丢了 `nvram.bin` → WiFi / 蓝牙校准数据丢失，无线异常

## 备份清单

| 备份项 | 用途 | 是否必须 |
|---|---|---|
| 全分区镜像 | 救砖的唯一后路 | ✅ 必须 |
| `proinfo.bin` | 存 SN、IMEI 等 | ✅ 必须 |
| `nvram.bin` | WiFi/BT 校准 | ✅ 必须 |
| `boot` / `system` | 单独回退用 | 建议 |
| 当前固件版本号 | 回退基准 | 建议 |

## 用 MTK_Client 备份

LX04 是 MediaTek MT8167，走 MTK_Client（不是高通的 9008）。

```bash
pip install -r requirements.txt   # MTK_Client 的依赖
python mtk rl backup/             # 全量读出所有分区
python mtk r proinfo proinfo.bin
python mtk r nvram   nvram.bin
```

> 子命令以你装的 MTK_Client 版本 README 为准，不同版本略有差异。
> 读出来的文件立刻复制到另一块硬盘，并算个 SHA256 记下来。

进 LOADER 模式的方法：关机 → 按住音量上/下（不同批次不一样）→ 插 USB。
能进 LOADER 就还有救；进不去就只能靠之前备份。

## 记录当前状态

```bash
adb shell getprop ro.build.display.id     # 固件版本
adb shell getprop ro.product.cpu.abi      # 期望 armeabi-v7a
adb shell getprop ro.build.version.sdk    # 期望 27
```

## 刷机路线怎么选

| 路线 | 保留小爱/米家 | 能装 APK | 适合谁 |
|---|---|---|---|
| 官改固件（社区版） | ✅ | ✅ | **本项目推荐**。麦克风链路依赖小爱让麦 |
| 国际版 / X04G | ❌ | ✅ | 只想当安卓平板用 |
| LineageOS 类 | ❌ | ✅ | 想要新系统，代价是丢米家 |

**本项目依赖「保留小爱」**：麦克风模块的「小爱让麦」只有在官改固件上才可能成立。
刷了国际版，`AudioRecord` 能不能抢到麦克风要重新试，架构可能得改成「按住说话」。

## 刷完后 30 分钟验证

按顺序，任何一步不过就先解决它再继续：

```bash
# 1. 能装 APK 吗 —— 决定一切
adb install scripts/hello.apk      # 或者任意一个 hello world

# 2. 确认架构
adb shell getprop ro.product.cpu.abi    # armeabi-v7a

# 3. 录音权限能授予吗
adb shell pm grant com.lx04.panel android.permission.RECORD_AUDIO

# 4. AudioRecord 真能拿到数据吗
#    装 App 后点「开始推流」，Mac 端看有没有数据：
python3 host/panel_host.py --no-audio --once
```

第 4 步没数据 → 先确认小爱是否占着麦克风，试试 `adb shell dumpsys media.audio_flinger`。
