#!/usr/bin/env bash
# Setup & run Zenith Audio Engine on macOS (Standard Lite or Pro AI Mix)
set -euo pipefail
cd "$(dirname "$0")"
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

if [ -x "python/bin/python3" ]; then
  exec "python/bin/python3" engine.py
fi

if ! command -v ffmpeg >/dev/null 2>&1; then
  if command -v brew >/dev/null 2>&1; then
    echo "Installing ffmpeg & portaudio via Homebrew..."
    brew install ffmpeg portaudio
  else
    echo "WARNING: Homebrew/ffmpeg not found; imageio-ffmpeg fallback will be used if installed."
  fi
fi

if [ ! -d ".venv" ]; then
  python3 -m venv .venv
  .venv/bin/pip install --upgrade pip
  if grep -qi '"standard"' edition.json 2>/dev/null && [ -f "requirements-lite.txt" ]; then
    .venv/bin/pip install -r requirements-lite.txt
  else
    ARCH="$(uname -m)"
    if [ "$ARCH" = "x86_64" ]; then
      .venv/bin/pip install "numpy<2" torch==2.2.2 torchaudio==2.2.2 torchvision==0.17.2
    else
      .venv/bin/pip install torch torchaudio torchvision
    fi
    .venv/bin/pip install -r requirements.txt
  fi
fi

exec .venv/bin/python engine.py
