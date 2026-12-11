// LX04 Panel —— Mac 端设置面板
//
// 做三件事：
//   1. 配置连接方式（自动 / 固定 WiFi IP / USB adb）和两个 DeepSeek 令牌
//   2. 把 host/panel_host.py 注册成 launchd 服务（可选开机自启）
//   3. 显示服务状态、打开日志
//
// 纯 AppKit、程序化 UI，无第三方依赖，用 swiftc 直接编译成 .app。

import Cocoa
import Carbon
import CoreAudio

let kLabel = "com.ismall.lx04-host"
let kAppDir = FileManager.default.homeDirectoryForCurrentUser
    .appendingPathComponent("Library/Application Support/LX04Panel")
let kConfig = kAppDir.appendingPathComponent("config.json")
let kPlist = FileManager.default.homeDirectoryForCurrentUser
    .appendingPathComponent("Library/LaunchAgents/\(kLabel).plist")
let kLog = FileManager.default.homeDirectoryForCurrentUser
    .appendingPathComponent("Library/Logs/lx04-host.log")
let kKeyFile = FileManager.default.homeDirectoryForCurrentUser
    .appendingPathComponent(".lx04_deepseek_key")
let kTokenFile = FileManager.default.homeDirectoryForCurrentUser
    .appendingPathComponent(".lx04_ds_user_token")

// MARK: - 小工具

func run(_ launchPath: String, _ args: [String]) -> (Int32, String) {
    let p = Process()
    p.executableURL = URL(fileURLWithPath: launchPath)
    p.arguments = args
    let out = Pipe()
    p.standardOutput = out
    p.standardError = out
    do { try p.run() } catch { return (-1, "\(error)") }
    let data = out.fileHandleForReading.readDataToEndOfFile()
    p.waitUntilExit()
    return (p.terminationStatus, String(data: data, encoding: .utf8) ?? "")
}

func which(_ name: String) -> String? {
    for dir in ["/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/bin"] {
        let p = "\(dir)/\(name)"
        if FileManager.default.isExecutableFile(atPath: p) { return p }
    }
    return nil
}

func pythonPath() -> String {
    for p in ["/opt/homebrew/bin/python3", "/usr/local/bin/python3", "/usr/bin/python3"] {
        if FileManager.default.isExecutableFile(atPath: p) { return p }
    }
    return "/usr/bin/python3"
}

/// 服务是否在跑
func serviceRunning() -> Bool {
    let (code, out) = run("/bin/launchctl", ["print", "gui/\(getuid())/\(kLabel)"])
    return code == 0 && out.contains("state = running")
}

func serviceLoaded() -> Bool {
    let (code, _) = run("/bin/launchctl", ["print", "gui/\(getuid())/\(kLabel)"])
    return code == 0
}

/// 端口能不能连上（判断音箱是否可达）
func portOpen(_ host: String, _ port: UInt16, timeout: Double = 1.2) -> Bool {
    let fd = socket(AF_INET, SOCK_STREAM, 0)
    if fd < 0 { return false }
    defer { close(fd) }

    // macOS 的 connect() 不认 SO_SNDTIMEO，阻塞模式下不可达会卡 ~75 秒。
    // 必须用非阻塞 connect + poll 自己控制超时。
    let flags = fcntl(fd, F_GETFL, 0)
    _ = fcntl(fd, F_SETFL, flags | O_NONBLOCK)

    var addr = sockaddr_in()
    addr.sin_family = sa_family_t(AF_INET)
    addr.sin_port = port.bigEndian
    addr.sin_addr.s_addr = inet_addr(host)

    let r = withUnsafePointer(to: &addr) {
        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
            connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
        }
    }
    if r == 0 { return true }
    if errno != EINPROGRESS { return false }

    var pfd = pollfd(fd: fd, events: Int16(POLLOUT), revents: 0)
    let ready = poll(&pfd, 1, Int32(timeout * 1000))
    if ready <= 0 { return false }

    var err: Int32 = 0
    var len = socklen_t(MemoryLayout<Int32>.size)
    getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len)
    return err == 0
}

func setSecret(_ url: URL, _ value: String) throws {
    let dir = url.deletingLastPathComponent()
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    try value.write(to: url, atomically: true, encoding: .utf8)
    try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: url.path)
}

func secretStatus(_ url: URL) -> String {
    guard let v = try? String(contentsOf: url, encoding: .utf8) else { return "未配置" }
    let t = v.trimmingCharacters(in: .whitespacesAndNewlines)
    if t.isEmpty { return "未配置" }
    return "已配置（\(t.count) 字符）"
}


// MARK: - 虚拟麦克风

/// Siri 不接受 transport=Virtual 的设备（日志里是 SiriUIDismissalReasonNoValidMicrophone）。
/// 把 BlackHole 包一层「聚合设备」，transport 变成 Aggregate，Siri 就认了。
let kVoiceMicName = "LX04 Mic"
let kVoiceMicUID = "com.ismall.lx04.mic.aggregate"

func caDevice(named target: String) -> AudioDeviceID? {
    var addr = AudioObjectPropertyAddress(
        mSelector: kAudioHardwarePropertyDevices,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain)
    var size: UInt32 = 0
    guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject),
                                         &addr, 0, nil, &size) == noErr else { return nil }
    var ids = [AudioDeviceID](repeating: 0, count: Int(size) / MemoryLayout<AudioDeviceID>.size)
    guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject),
                                     &addr, 0, nil, &size, &ids) == noErr else { return nil }
    for id in ids where caName(of: id) == target { return id }
    return nil
}

func caName(of id: AudioDeviceID) -> String? {
    var addr = AudioObjectPropertyAddress(
        mSelector: kAudioObjectPropertyName,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain)
    var name: CFString = "" as CFString
    var size = UInt32(MemoryLayout<CFString>.size)
    guard AudioObjectGetPropertyData(id, &addr, 0, nil, &size, &name) == noErr else { return nil }
    return name as String
}

func caUID(of id: AudioDeviceID) -> String? {
    var addr = AudioObjectPropertyAddress(
        mSelector: kAudioDevicePropertyDeviceUID,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain)
    var s: CFString = "" as CFString
    var size = UInt32(MemoryLayout<CFString>.size)
    guard AudioObjectGetPropertyData(id, &addr, 0, nil, &size, &s) == noErr else { return nil }
    return s as String
}

func setDefaultInput(_ id: AudioDeviceID) {
    var addr = AudioObjectPropertyAddress(
        mSelector: kAudioHardwarePropertyDefaultInputDevice,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain)
    var dev = id
    _ = AudioObjectSetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil,
                                   UInt32(MemoryLayout<AudioDeviceID>.size), &dev)
}

/// 返回 nil 表示成功，否则返回错误描述
func ensureVoiceMic() -> String? {
    if let existing = caDevice(named: kVoiceMicName) {
        setDefaultInput(existing)
        return nil
    }
    guard let bh = caDevice(named: "BlackHole 2ch"), let bhUID = caUID(of: bh) else {
        return "没找到 BlackHole 2ch，先装一下虚拟声卡"
    }
    let desc: [String: Any] = [
        kAudioAggregateDeviceNameKey as String: kVoiceMicName,
        kAudioAggregateDeviceUIDKey as String: kVoiceMicUID,
        kAudioAggregateDeviceIsPrivateKey as String: 0,
        kAudioAggregateDeviceIsStackedKey as String: 0,
        kAudioAggregateDeviceSubDeviceListKey as String: [
            [kAudioSubDeviceUIDKey as String: bhUID]
        ],
    ]
    var agg = AudioDeviceID(0)
    let st = AudioHardwareCreateAggregateDevice(desc as CFDictionary, &agg)
    if st != noErr { return "创建聚合麦克风失败（\(st)）" }
    setDefaultInput(agg)
    return nil
}

// MARK: - 配置

struct Config {
    var mode = "auto"       // auto | wifi | usb
    var ip = ""
    var autoStart = true

    static func load() -> Config {
        var c = Config()
        if let d = try? Data(contentsOf: kConfig),
           let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
            c.mode = o["mode"] as? String ?? "auto"
            c.ip = o["ip"] as? String ?? ""
            c.autoStart = o["autoStart"] as? Bool ?? true
        } else {
            // 第一次打开：用 host 上次记住的设备 IP 播种，省得手填
            let cached = URL(fileURLWithPath: NSHomeDirectory() + "/.lx04_device_ip")
            if let ip = try? String(contentsOf: cached, encoding: .utf8) {
                c.ip = ip.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        return c
    }

    func save() {
        try? FileManager.default.createDirectory(at: kAppDir, withIntermediateDirectories: true)
        let o: [String: Any] = ["mode": mode, "ip": ip, "autoStart": autoStart]
        if let d = try? JSONSerialization.data(withJSONObject: o, options: [.prettyPrinted]) {
            try? d.write(to: kConfig)
        }
    }
}

// MARK: - 主窗口

final class AppDelegate: NSObject, NSApplicationDelegate {
    var window: NSWindow!
    var config = Config.load()

    // 连接方式
    var modePop: NSPopUpButton!
    var ipField: NSTextField!
    var detectBtn: NSButton!
    var connHint: NSTextField!

    // 令牌
    var keyField: NSSecureTextField!
    var keyStatus: NSTextField!
    var tokenField: NSSecureTextField!
    var tokenStatus: NSTextField!

    // 启动
    var autoStartBox: NSButton!

    // 状态
    var statusLabel: NSTextField!
    var statusDot: NSTextField!
    var logView: NSTextView!
    var timer: Timer?
    /// 所有 launchctl / socket / 文件 IO 都放这里，主线程只负责画界面
    let workQueue = DispatchQueue(label: "com.ismall.lx04panel.work", qos: .userInitiated)
    var refreshing = false

    var statusItem: NSStatusItem!
    var voiceMicError: String?


    /// 右上角菜单栏常驻图标：点一下能回到设置窗口，也能直接重启/停止服务
    func setupStatusItem() {
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        statusItem.button?.title = "◧"
        statusItem.button?.toolTip = "LX04 Panel"

        let menu = NSMenu()
        let ptt = NSMenuItem(title: "唤起 Siri", action: #selector(talkToSiri), keyEquivalent: "")
        ptt.target = self
        menu.addItem(ptt)
        menu.addItem(NSMenuItem.separator())

        let open = NSMenuItem(title: "打开设置…", action: #selector(showWindow), keyEquivalent: "")
        open.target = self
        menu.addItem(open)
        menu.addItem(NSMenuItem.separator())

        let restart = NSMenuItem(title: "重启服务", action: #selector(startService), keyEquivalent: "")
        restart.target = self
        menu.addItem(restart)

        let stop = NSMenuItem(title: "停止服务", action: #selector(stopService), keyEquivalent: "")
        stop.target = self
        menu.addItem(stop)
        menu.addItem(NSMenuItem.separator())

        let quit = NSMenuItem(title: "退出 LX04 Panel", action: #selector(quitApp), keyEquivalent: "q")
        quit.target = self
        menu.addItem(quit)

        statusItem.menu = menu
    }

    /// 唤起 Siri。Siri 用的是系统默认输入（BlackHole），也就是 LX04 的麦克风。
    @objc func talkToSiri() {
        let audio = (readStatusFile()?["audio"] as? Bool) ?? false
        if !audio {
            // 没在推流 Siri 会听到静音，先提示一句
            let a = NSAlert()
            a.messageText = "面板没有在推流"
            a.informativeText = "音箱上点「推流」，或勾选「开机自启」，Siri 才能听到声音。"
            a.addButton(withTitle: "知道了")
            a.runModal()
        }
        NSWorkspace.shared.open(URL(fileURLWithPath: "/System/Applications/Siri.app"))
    }

    @objc func showWindow() {
        if window == nil { buildUI() }
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
        refreshStatus()
    }

    @objc func quitApp() {
        NSApp.terminate(nil)
    }

    func applicationDidFinishLaunching(_ n: Notification) {
        voiceMicError = ensureVoiceMic()
        setupStatusItem()
        buildUI()
        loadConfigIntoUI()
        refreshStatus()
        timer = Timer.scheduledTimer(withTimeInterval: 3.0, repeats: true) { _ in
            self.refreshStatus()
        }
        NSApp.activate(ignoringOtherApps: true)
    }

    // 点红叉只收进菜单栏，真正退出走菜单（应用菜单 / 状态栏菜单）
    func applicationShouldTerminateAfterLastWindowClosed(_ s: NSApplication) -> Bool { false }

    // 点 Dock 图标时把窗口找回来
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if !flag { showWindow() }
        return true
    }

    func windowShouldClose(_ sender: NSWindow) -> Bool {
        sender.orderOut(nil)
        return false
    }

    // MARK: UI

    func label(_ s: String, size: CGFloat = 12, bold: Bool = false, color: NSColor = .labelColor) -> NSTextField {
        let l = NSTextField(labelWithString: s)
        l.font = bold ? .boldSystemFont(ofSize: size) : .systemFont(ofSize: size)
        l.textColor = color
        return l
    }

    func buildUI() {
        window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 580, height: 700),
                          styleMask: [.titled, .closable, .miniaturizable],
                          backing: .buffered, defer: false)
        let ver = (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "?"
        window.title = "LX04 Panel 设置 · v\(ver)"
        // 关键：默认 isReleasedWhenClosed = true，窗口一关就被释放，
        // 但我们的 window 引用还在 → 再次 makeKeyAndOrderFront 直接 SIGSEGV。
        window.isReleasedWhenClosed = false
        window.center()

        let root = NSStackView()
        root.orientation = .vertical
        root.alignment = .leading
        root.spacing = 10
        root.edgeInsets = NSEdgeInsets(top: 20, left: 24, bottom: 20, right: 24)

        // ---- 标题 ----
        root.addArrangedSubview(label("LX04 桌面面板 · Mac 端", size: 18, bold: true))
        let appVer = (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "?"
        root.addArrangedSubview(label("音箱是 APK，Mac 这边负责推应用列表、图标、余额和麦克风。（v\(appVer)）",
                                      size: 11, color: .secondaryLabelColor))

        root.addArrangedSubview(NSBox.separator())

        // ---- 连接方式 ----
        root.addArrangedSubview(label("连接方式", size: 13, bold: true))
        modePop = NSPopUpButton()
        modePop.addItems(withTitles: ["自动（优先 WiFi，失败退回 USB）", "固定 WiFi IP", "USB / adb"])
        modePop.target = self
        modePop.action = #selector(modeChanged)
        root.addArrangedSubview(modePop)

        let ipRow = NSStackView()
        ipRow.orientation = .horizontal
        ipRow.spacing = 8
        ipRow.addArrangedSubview(label("音箱 IP", size: 12))
        ipField = NSTextField(string: "")
        ipField.placeholderString = "192.168.8.56"
        ipField.widthAnchor.constraint(equalToConstant: 180).isActive = true
        ipRow.addArrangedSubview(ipField)
        detectBtn = NSButton(title: "通过 adb 检测", target: self, action: #selector(detectViaAdb))
        ipRow.addArrangedSubview(detectBtn)
        root.addArrangedSubview(ipRow)

        connHint = label("", size: 11, color: .secondaryLabelColor)
        root.addArrangedSubview(connHint)

        root.addArrangedSubview(NSBox.separator())

        // ---- DeepSeek ----
        root.addArrangedSubview(label("DeepSeek", size: 13, bold: true))

        let keyRow = NSStackView()
        keyRow.orientation = .horizontal
        keyRow.spacing = 8
        let keyLbl = label("余额 Key", size: 12)
        keyLbl.widthAnchor.constraint(equalToConstant: 82).isActive = true
        keyRow.addArrangedSubview(keyLbl)
        keyField = NSSecureTextField()
        keyField.placeholderString = "sk-…（官方 API Key，用于查余额）"
        keyField.widthAnchor.constraint(equalToConstant: 300).isActive = true
        keyRow.addArrangedSubview(keyField)
        let keySave = NSButton(title: "保存", target: self, action: #selector(saveKey))
        keyRow.addArrangedSubview(keySave)
        root.addArrangedSubview(keyRow)
        keyStatus = label("", size: 11, color: .secondaryLabelColor)
        root.addArrangedSubview(keyStatus)

        let tokenRow = NSStackView()
        tokenRow.orientation = .horizontal
        tokenRow.spacing = 8
        let tokLbl = label("用量令牌", size: 12)
        tokLbl.widthAnchor.constraint(equalToConstant: 82).isActive = true
        tokenRow.addArrangedSubview(tokLbl)
        tokenField = NSSecureTextField()
        tokenField.placeholderString = "网页 userToken（可选，用于查用量）"
        tokenField.widthAnchor.constraint(equalToConstant: 300).isActive = true
        tokenRow.addArrangedSubview(tokenField)
        let tokSave = NSButton(title: "保存", target: self, action: #selector(saveToken))
        tokenRow.addArrangedSubview(tokSave)
        root.addArrangedSubview(tokenRow)
        tokenStatus = label("", size: 11, color: .secondaryLabelColor)
        root.addArrangedSubview(tokenStatus)

        let helpBtn = NSButton(title: "用量令牌怎么取？", target: self, action: #selector(showTokenHelp))
        helpBtn.isBordered = false
        helpBtn.contentTintColor = .linkColor
        root.addArrangedSubview(helpBtn)

        root.addArrangedSubview(NSBox.separator())

        // ---- 启动 ----
        autoStartBox = NSButton(checkboxWithTitle: "开机自启动（登录后自动运行，崩溃自动拉起）",
                                target: self, action: #selector(toggleAutoStart))
        root.addArrangedSubview(autoStartBox)

        let btnRow = NSStackView()
        btnRow.orientation = .horizontal
        btnRow.spacing = 8
        btnRow.addArrangedSubview(NSButton(title: "保存并应用", target: self, action: #selector(applyAll)))
        btnRow.addArrangedSubview(NSButton(title: "启动服务", target: self, action: #selector(startService)))
        btnRow.addArrangedSubview(NSButton(title: "停止服务", target: self, action: #selector(stopService)))
        btnRow.addArrangedSubview(NSButton(title: "打开日志", target: self, action: #selector(openLog)))
        root.addArrangedSubview(btnRow)

        root.addArrangedSubview(NSBox.separator())

        // ---- 状态 ----
        let statusRow = NSStackView()
        statusRow.orientation = .horizontal
        statusRow.spacing = 6
        statusDot = label("●", size: 14, color: .systemGray)
        statusRow.addArrangedSubview(statusDot)
        statusLabel = label("检查中…", size: 12)
        statusRow.addArrangedSubview(statusLabel)
        root.addArrangedSubview(statusRow)

        let scroll = NSScrollView()
        scroll.hasVerticalScroller = true
        scroll.borderType = .bezelBorder
        scroll.heightAnchor.constraint(equalToConstant: 150).isActive = true
        scroll.widthAnchor.constraint(equalToConstant: 532).isActive = true
        logView = NSTextView()
        logView.isEditable = false
        logView.font = .monospacedSystemFont(ofSize: 10, weight: .regular)
        scroll.documentView = logView
        root.addArrangedSubview(scroll)

        window.contentView = root
        window.makeKeyAndOrderFront(nil)
    }

    // MARK: 读写

    func loadConfigIntoUI() {
        modePop.selectItem(at: config.mode == "wifi" ? 1 : (config.mode == "usb" ? 2 : 0))
        ipField.stringValue = config.ip
        autoStartBox.state = config.autoStart ? .on : .off
        keyStatus.stringValue = "余额 Key：" + secretStatus(kKeyFile)
        tokenStatus.stringValue = "用量令牌：" + secretStatus(kTokenFile)
        keyField.stringValue = ""
        tokenField.stringValue = ""
        updateModeUI()
    }

    func updateModeUI() {
        let isWifi = modePop.indexOfSelectedItem == 1
        ipField.isEnabled = isWifi
        detectBtn.isEnabled = modePop.indexOfSelectedItem != 2
        switch modePop.indexOfSelectedItem {
        case 0: connHint.stringValue = "开机时先试 WiFi，连不上自动退回 USB（需要插线 + adb）"
        case 1: connHint.stringValue = "固定连这个 IP；建议在路由器给音箱做静态租约"
        default: connHint.stringValue = "只走 USB，需要数据线 + 已开 USB 调试"
        }
    }

    @objc func modeChanged() { updateModeUI() }

    @objc func showTokenHelp() {
        let a = NSAlert()
        a.messageText = "怎么拿用量令牌"
        a.informativeText = """
        1. Chrome 登录 platform.deepseek.com
        2. 打开开发者工具 → Console，执行：
           localStorage.getItem('userToken')
        3. 复制返回的那串（约 64 字符）粘到上面

        这是网页内部令牌，约 30 天过期，过期后重取即可。
        余额用的是官方 API Key，不受影响。
        """
        a.addButton(withTitle: "好")
        a.runModal()
    }

    @objc func saveKey() {
        let v = keyField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !v.isEmpty else { NSSound.beep(); return }
        if !v.hasPrefix("sk-") {
            let a = NSAlert()
            a.messageText = "余额 Key 应该以 sk- 开头"
            a.informativeText = "官方 API Key 形如 sk-xxxxxxxx。你填的看起来不像，确定要保存吗？"
            a.addButton(withTitle: "仍然保存")
            a.addButton(withTitle: "取消")
            if a.runModal() != .alertFirstButtonReturn { return }
        }
        do {
            try setSecret(kKeyFile, v)
            keyField.stringValue = ""
            keyStatus.stringValue = "余额 Key：" + secretStatus(kKeyFile)
            restartService()
        } catch {
            alert("保存失败", "\(error.localizedDescription)")
        }
    }

    @objc func saveToken() {
        let v = tokenField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !v.isEmpty else { NSSound.beep(); return }
        do {
            try setSecret(kTokenFile, v)
            tokenField.stringValue = ""
            tokenStatus.stringValue = "用量令牌：" + secretStatus(kTokenFile)
            restartService()
        } catch {
            alert("保存失败", "\(error.localizedDescription)")
        }
    }

    @objc func toggleAutoStart() {
        config.autoStart = autoStartBox.state == .on
    }

    @objc func detectViaAdb() {
        guard let adb = which("adb") else {
            alert("找不到 adb", "装了 Android Platform Tools 才能用这个功能。\n也可以直接手填音箱 IP。")
            return
        }
        let (code, out) = run(adb, ["devices"])
        let devices = out.split(separator: "\n")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { $0.hasSuffix("device") && !$0.contains("List of devices") }
        guard code == 0, !devices.isEmpty else {
            alert("没检测到设备", "用数据线连上音箱、打开 USB 调试后重试。\n（纯 WiFi 场景直接手填 IP 就行）")
            return
        }
        let (c2, o2) = run(adb, ["shell", "ip", "-4", "addr", "show", "wlan0"])
        if c2 == 0, let ip = firstIP(o2) {
            ipField.stringValue = ip
            config.ip = ip
            connHint.stringValue = "检测到设备：\(ip)"
            NSSound(named: "Glass")?.play()
        } else {
            alert("读不到 WiFi 地址", "设备连上了但读不到 wlan0 的 IP。\n输出：\n\(o2.prefix(300))")
        }
    }

    func firstIP(_ s: String) -> String? {
        guard let r = s.range(of: "inet ") else { return nil }
        let rest = s[r.upperBound...]
        return String(rest.prefix(while: { $0 != "/" && !$0.isWhitespace }))
    }

    @objc func applyAll() {
        config.mode = modePop.indexOfSelectedItem == 1 ? "wifi" : (modePop.indexOfSelectedItem == 2 ? "usb" : "auto")
        config.ip = ipField.stringValue.trimmingCharacters(in: .whitespaces)
        config.autoStart = autoStartBox.state == .on
        config.save()

        let auto = config.autoStart
        workQueue.async {
            if auto {
                self.installAgent()
            } else {
                self.uninstallAgent()
            }
            if auto { self.doRestartService() }
            DispatchQueue.main.async {
                self.refreshStatus()
                NSSound(named: "Glass")?.play()
            }
        }
    }

    // MARK: 服务

    func hostScriptPath() -> String {
        // 优先用 app 内置的一份，保证自包含
        if let res = Bundle.main.resourcePath {
            let p = res + "/host/panel_host.py"
            if FileManager.default.fileExists(atPath: p) { return p }
        }
        return NSHomeDirectory() + "/Projects/lx04-desk-panel/host/panel_host.py"
    }

    func installAgent() {
        let args: [String] = [pythonPath(), hostScriptPath()] + serviceArgs()
        let plist: [String: Any] = [
            "Label": kLabel,
            "ProgramArguments": args,
            "WorkingDirectory": (hostScriptPath() as NSString).deletingLastPathComponent,
            "RunAtLoad": true,
            "KeepAlive": true,
            "ThrottleInterval": 5,
            "StandardOutPath": kLog.path,
            "StandardErrorPath": kLog.path,
            // launchd 的环境变量很干净，没有 PATH 就找不到 adb（USB 回退会失败）
            "EnvironmentVariables": ["PATH": "/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin"],
        ]
        try? FileManager.default.createDirectory(
            at: kPlist.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(
            at: kLog.deletingLastPathComponent(), withIntermediateDirectories: true)
        if let d = try? PropertyListSerialization.data(fromPropertyList: plist, format: .xml, options: 0) {
            try? d.write(to: kPlist)
        }
    }

    /// 按配置决定给 host 传什么参数
    func serviceArgs() -> [String] {
        switch config.mode {
        case "wifi":
            return config.ip.isEmpty ? ["--direct"] : ["--direct", config.ip]
        case "usb":
            return ["--usb"]
        default:
            return []
        }
    }

    func uninstallAgent() {
        _ = run("/bin/launchctl", ["bootout", "gui/\(getuid())/\(kLabel)"])
        try? FileManager.default.removeItem(at: kPlist)
    }

    func restartService() {
        workQueue.async { self.doRestartService() }
    }

    func doRestartService() {
        guard config.autoStart else { return }
        installAgent()
        _ = run("/bin/launchctl", ["bootout", "gui/\(getuid())/\(kLabel)"])
        Thread.sleep(forTimeInterval: 1.5)
        for _ in 0..<3 {
            let (code, _) = run("/bin/launchctl", ["bootstrap", "gui/\(getuid())", kPlist.path])
            if code == 0 { break }
            Thread.sleep(forTimeInterval: 2)
        }
    }

    @objc func startService() {
        config.autoStart = true
        autoStartBox.state = .on
        config.save()
        workQueue.async { self.doStartService() }
    }

    func doStartService() {
        installAgent()
        // 停止服务走的是 bootout（把 service 整个卸载了），
        // 这种情况下 kickstart 无效，必须先 bootstrap 再 kickstart。
        if !serviceLoaded() {
            _ = run("/bin/launchctl", ["bootstrap", "gui/\(getuid())", kPlist.path])
            Thread.sleep(forTimeInterval: 1.5)
        }
        _ = run("/bin/launchctl", ["kickstart", "-k", "gui/\(getuid())/\(kLabel)"])
        DispatchQueue.main.async { self.refreshStatus() }
    }

    @objc func stopService() {
        workQueue.async {
            _ = run("/bin/launchctl", ["bootout", "gui/\(getuid())/\(kLabel)"])
            DispatchQueue.main.async { self.refreshStatus() }
        }
    }

    @objc func openLog() {
        if !FileManager.default.fileExists(atPath: kLog.path) {
            FileManager.default.createFile(atPath: kLog.path, contents: nil)
        }
        NSWorkspace.shared.open(kLog)
    }

    // MARK: 状态刷新

    func refreshStatus() {
        if refreshing { return }
        refreshing = true
        workQueue.async {
            let running = serviceRunning()
            let loaded = serviceLoaded()
            let st = self.readStatusFile()
            let logText = self.readLogTail()
            DispatchQueue.main.async {
                self.refreshing = false
                var parts: [String] = [running ? "服务运行中" : (loaded ? "服务已停止" : "未安装服务")]

                // 状态来自 host 自己写的 ~/.lx04_status.json。
                // 不能自己开 TCP 去探端口：音箱的通道是单客户端，
                // 探测连接会把 host 正连着的通道踢掉，导致面板状态一直跳。
                if let st = st, let ts = st["ts"] as? Int,
                   Int(Date().timeIntervalSince1970) - ts < 30 {
                    let ctrl = (st["ctrl"] as? Bool) ?? false
                    let audio = (st["audio"] as? Bool) ?? false
                    let mode = (st["mode"] as? String) ?? ""
                    let host = (st["host"] as? String) ?? ""
                    var bits: [String] = [ctrl ? "控制通道已连接" : "控制通道未连接"]
                    if audio { bits.append("音频推流中") }
                    if !mode.isEmpty {
                        bits.append(mode == "wifi" ? "WiFi \(host)" : "USB")
                    }
                    parts.append(bits.joined(separator: " · "))
                } else if running {
                    parts.append("host 还没上报状态")
                }

                if let err = self.voiceMicError {
                    parts.append(err)
                } else {
                    parts.append("麦克风 \(kVoiceMicName)")
                }
                self.statusLabel.stringValue = parts.joined(separator: " · ")
                self.statusDot.textColor = running ? .systemGreen : .systemGray
                if self.logView.string != logText {
                    self.logView.string = logText
                    self.logView.scrollToEndOfDocument(nil)
                }
            }
        }
    }

    /// host 每 5 秒写一次：{ts, ctrl, audio, mode, host}
    func readStatusFile() -> [String: Any]? {
        let u = URL(fileURLWithPath: NSHomeDirectory() + "/.lx04_status.json")
        guard let d = try? Data(contentsOf: u),
              let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else {
            return nil
        }
        return o
    }

    /// host 上次记住的设备 IP
    func cachedDeviceIP() -> String {
        let u = URL(fileURLWithPath: NSHomeDirectory() + "/.lx04_device_ip")
        return ((try? String(contentsOf: u, encoding: .utf8)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 只读文件末尾，别整个读进来（日志会越滚越大）
    func readLogTail() -> String {
        guard let fh = try? FileHandle(forReadingFrom: kLog) else { return "" }
        defer { try? fh.close() }
        let size = (try? fh.seekToEnd()) ?? 0
        let tailSize: UInt64 = 4096
        let start = size > tailSize ? size - tailSize : 0
        try? fh.seek(toOffset: start)
        let data = fh.readDataToEndOfFile()
        let text = String(data: data, encoding: .utf8) ?? ""
        return text.split(separator: "\n", omittingEmptySubsequences: false)
            .suffix(12).joined(separator: "\n")
    }

    func alert(_ title: String, _ body: String) {
        let a = NSAlert()
        a.messageText = title
        a.informativeText = body
        a.addButton(withTitle: "好")
        a.runModal()
    }
}

extension NSBox {
    static func separator() -> NSBox {
        let b = NSBox()
        b.boxType = .separator
        b.widthAnchor.constraint(equalToConstant: 532).isActive = true
        return b
    }
}

// MARK: - 启动

let app = NSApplication.shared
let delegate = AppDelegate()
app.delegate = delegate
app.setActivationPolicy(.regular)
app.run()
