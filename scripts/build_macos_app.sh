#!/usr/bin/env bash
# 把 Mac 端打包成 .app 和 .dmg
#
#   ./scripts/build_macos_app.sh            # 只生成 dist/LX04 Panel.app
#   ./scripts/build_macos_app.sh --dmg      # 顺带生成 dist/LX04Panel-x.y.z.dmg
#
# 不需要 Xcode，命令行工具里的 swiftc 就够。
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${REPO}/dist"
APP="${OUT}/LX04 Panel.app"
VERSION="$(grep -m1 'versionName' "${REPO}/app/build.gradle.kts" | sed 's/.*"\(.*\)".*/\1/')"

MAKE_DMG=0
[ "${1:-}" = "--dmg" ] && MAKE_DMG=1

command -v swiftc >/dev/null || { echo "✗ 没有 swiftc：xcode-select --install"; exit 1; }

echo "▸ 清理"
rm -rf "${APP}"
mkdir -p "${APP}/Contents/MacOS" "${APP}/Contents/Resources/host"

echo "▸ 编译 Swift（AppKit）"
swiftc -O -swift-version 5 \
    -target arm64-apple-macos11 \
    "${REPO}/macapp/main.swift" \
    -o "${APP}/Contents/MacOS/LX04Panel" \
    -framework Cocoa

echo "▸ 打包 Python host"
cp "${REPO}"/host/*.py "${APP}/Contents/Resources/host/"
cp "${REPO}/LICENSE" "${APP}/Contents/Resources/" 2>/dev/null || true

echo "▸ 写 Info.plist"
cat > "${APP}/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleName</key>              <string>LX04 Panel</string>
    <key>CFBundleDisplayName</key>       <string>LX04 Panel</string>
    <key>CFBundleIdentifier</key>        <string>com.ismall.lx04panel</string>
    <key>CFBundleExecutable</key>        <string>LX04Panel</string>
    <key>CFBundlePackageType</key>       <string>APPL</string>
    <key>CFBundleShortVersionString</key><string>${VERSION}</string>
    <key>CFBundleVersion</key>           <string>${VERSION}</string>
    <key>LSMinimumSystemVersion</key>    <string>11.0</string>
    <key>NSHighResolutionCapable</key>   <true/>
    <key>NSPrincipalClass</key>          <string>NSApplication</string>
    <key>CFBundleIconFile</key>          <string>AppIcon</string>
</dict>
</plist>
PLIST

# 图标（有就用，没有不致命）
if [ -f "${REPO}/macapp/AppIcon.icns" ]; then
    cp "${REPO}/macapp/AppIcon.icns" "${APP}/Contents/Resources/"
fi

echo "▸ 签名（ad-hoc）"
codesign --force --deep --sign - "${APP}" 2>&1 | sed 's/^/  /' || true

echo "✓ ${APP}"

if [ "${MAKE_DMG}" = "1" ]; then
    echo "▸ 生成 DMG"
    STAGE="${OUT}/dmg-stage"
    rm -rf "${STAGE}"; mkdir -p "${STAGE}"
    cp -R "${APP}" "${STAGE}/"
    ln -s /Applications "${STAGE}/Applications"
    DMG="${OUT}/LX04Panel-${VERSION}.dmg"
    rm -f "${DMG}"
    hdiutil create -volname "LX04 Panel" -srcfolder "${STAGE}" -ov -format UDZO "${DMG}" >/dev/null
    rm -rf "${STAGE}"
    echo "✓ ${DMG}  ($(du -h "${DMG}" | cut -f1))"
fi
