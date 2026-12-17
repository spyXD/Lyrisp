#!/usr/bin/env bash
# Setup & run Zenith Audio Engine on macOS (supports Apple Silicon MPS & Intel Mac)
set -euo pipefail
cd "$(dirname "$0")"
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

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
  ARCH="$(uname -m)"
  if [ "$ARCH" = "x86_64" ]; then
    .venv/bin/pip install "numpy<2" torch==2.2.2 torchaudio==2.2.2 torchvision==0.17.2
  else
    .venv/bin/pip install torch torchaudio torchvision
  fi
  .venv/bin/pip install -r requirements.txt
fi

exec .venv/bin/python engine.py
