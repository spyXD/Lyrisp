@echo off
setlocal
cd /d "%~dp0"
if exist "python\python.exe" (
    "python\python.exe" engine.py
    exit /b %errorlevel%
)
if not exist ".venv\Scripts\python.exe" (
    python -m venv .venv
    .venv\Scripts\python.exe -m pip install --upgrade pip
    findstr /i "\"standard\"" edition.json >nul 2>&1
    if not errorlevel 1 (
        if exist requirements-lite.txt (
            .venv\Scripts\pip.exe install -r requirements-lite.txt
        ) else (
            .venv\Scripts\pip.exe install -r requirements.txt
        )
    ) else (
        .venv\Scripts\pip.exe install torch torchaudio --index-url https://download.pytorch.org/whl/cu124
        .venv\Scripts\pip.exe install -r requirements.txt
    )
)
.venv\Scripts\python.exe engine.py
