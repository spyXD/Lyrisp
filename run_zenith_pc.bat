@echo off
setlocal
cd /d "%~dp0"
start "Zenith AI Audio Engine" /min cmd /c "pc-audio-engine\run_windows.bat"
timeout /t 2 /nobreak >nul
if exist "desktopOriginal\build\compose\binaries\main\app\ZenithOriginal\ZenithOriginal.exe" (
    start "" "desktopOriginal\build\compose\binaries\main\app\ZenithOriginal\ZenithOriginal.exe"
) else (
    call gradlew.bat :desktopOriginal:run --no-daemon
)
