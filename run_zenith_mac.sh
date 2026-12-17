#!/usr/bin/env bash
# Quick run Zenith + Audio Engine directly from source on macOS
set -euo pipefail
cd "$(dirname "$0")"
chmod +x ./gradlew ./pc-audio-engine/run_mac.sh
./pc-audio-engine/run_mac.sh &
ENGINE_PID=$!
trap 'kill "$ENGINE_PID" 2>/dev/null || true' EXIT
sleep 2
./gradlew :desktopOriginal:run --no-daemon -Dorg.gradle.jvmargs="-Xmx2048m -Dfile.encoding=UTF-8"
