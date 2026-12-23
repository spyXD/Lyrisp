@echo off
setlocal
cd /d "%~dp0"
if exist "desktopOriginal\build\compose\binaries\main\app\Lyrisp\Lyrisp.exe" (
    start "" "desktopOriginal\build\compose\binaries\main\app\Lyrisp\Lyrisp.exe"
) else (
    if exist "pc-audio-engine\python\pythonw.exe" (
        start "" "pc-audio-engine\python\pythonw.exe" "pc-audio-engine\engine.py"
    ) else if exist "pc-audio-engine\.venv\Scripts\pythonw.exe" (
        start "" "pc-audio-engine\.venv\Scripts\pythonw.exe" "pc-audio-engine\engine.py"
    )
    call gradlew.bat :desktopOriginal:run --no-daemon
)
