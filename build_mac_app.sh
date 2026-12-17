#!/usr/bin/env bash
# Build standalone ZenithOriginal.app & ZenithOriginal-1.0.0.dmg on macOS (Apple Silicon & Intel)
set -euo pipefail
cd "$(dirname "$0")"

# 1. Generate macOS .icns icon from zenith-icon.png using built-in sips + iconutil
ICON_PNG="desktopOriginal/src/main/resources/zenith-icon.png"
ICON_ICNS="desktopOriginal/src/main/resources/zenith-icon.icns"
if [ -f "$ICON_PNG" ] && command -v sips >/dev/null 2>&1 && command -v iconutil >/dev/null 2>&1; then
  ICONSET="/tmp/ZenithMacIcon.iconset"
  rm -rf "$ICONSET"
  mkdir -p "$ICONSET"
  sips -z 16 16     "$ICON_PNG" --out "$ICONSET/icon_16x16.png" >/dev/null
  sips -z 32 32     "$ICON_PNG" --out "$ICONSET/icon_16x16@2x.png" >/dev/null
  sips -z 32 32     "$ICON_PNG" --out "$ICONSET/icon_32x32.png" >/dev/null
  sips -z 64 64     "$ICON_PNG" --out "$ICONSET/icon_32x32@2x.png" >/dev/null
  sips -z 128 128   "$ICON_PNG" --out "$ICONSET/icon_128x128.png" >/dev/null
  sips -z 256 256   "$ICON_PNG" --out "$ICONSET/icon_128x128@2x.png" >/dev/null
  sips -z 256 256   "$ICON_PNG" --out "$ICONSET/icon_256x256.png" >/dev/null
  sips -z 512 512   "$ICON_PNG" --out "$ICONSET/icon_256x256@2x.png" >/dev/null
  iconutil -c icns "$ICONSET" -o "$ICON_ICNS"
  rm -rf "$ICONSET"
  echo "Generated $ICON_ICNS"
fi

# 2. Build .dmg and .app
chmod +x ./gradlew ./pc-audio-engine/run_mac.sh
./gradlew :desktopOriginal:packageDmg :desktopOriginal:createDistributable --no-daemon -Dorg.gradle.jvmargs="-Xmx3072m -Dfile.encoding=UTF-8"

echo ""
echo "✅ Build Complete!"
echo "   .dmg installer : desktopOriginal/build/compose/binaries/main/dmg/"
echo "   .app bundle    : desktopOriginal/build/compose/binaries/main/app/ZenithOriginal.app"
