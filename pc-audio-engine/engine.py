"""
Zenith PC Audio Engine — Instant Play + background AI stem separation.

Flow (same idea as the phone: play first, analyse behind it):
  1. Download audio fast (parallel ranged requests; yt-dlp fallback with 10M chunks).
  2. Decode with ffmpeg -> PLAYABLE immediately (full mix).
  3. GPU (CUDA) / CPU separates 4 stems in the background; when done the
     player switches mix -> stems seamlessly (stems sum back to the mix),
     which unlocks Sing Mode (vocal volume) and stem-aware AutoMix.
  4. Beat/BPM analysis runs on the CPU in parallel to pick beat-aligned cues.

Only the current + next track live in RAM; finished tracks are freed (8 GB Macs).
"""

from __future__ import annotations

import gc
import glob
import hashlib
import hmac
import os
import re
import secrets
import shutil
import sqlite3
import subprocess
import sys
import threading
import time
import warnings
from pathlib import Path

_ENGINE_ROOT = Path(__file__).resolve().parent
_MODELS_DIR = Path(os.environ["ZENITH_MODELS_DIR"]) if os.environ.get("ZENITH_MODELS_DIR") else (_ENGINE_ROOT / "models")
if (_MODELS_DIR / "torch").exists():
    os.environ.setdefault("TORCH_HOME", str(_MODELS_DIR / "torch"))
if (_MODELS_DIR / "huggingface").exists():
    os.environ.setdefault("HF_HOME", str(_MODELS_DIR / "huggingface"))
    os.environ.setdefault("HF_HUB_OFFLINE", "1")

os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")
if sys.platform == "darwin":
    os.environ.setdefault("PYTORCH_ENABLE_MPS_FALLBACK", "1")
# Cap CPU math-library threads so AI/DSP work cannot starve the real-time audio callback thread
_CPU_THREAD_CAP = str(max(2, min(4, (os.cpu_count() or 4) // 3)))
for _thr_var in ("OMP_NUM_THREADS", "MKL_NUM_THREADS", "OPENBLAS_NUM_THREADS", "NUMEXPR_NUM_THREADS", "VECLIB_MAXIMUM_THREADS"):
    os.environ.setdefault(_thr_var, _CPU_THREAD_CAP)
_deno_bin = str(Path.home() / ".deno" / "bin")
if _deno_bin not in os.environ.get("PATH", ""):
    os.environ["PATH"] = f"{_deno_bin}:{os.environ.get('PATH', '')}"
warnings.filterwarnings("ignore", category=UserWarning)
from concurrent.futures import ThreadPoolExecutor
from contextlib import nullcontext
from dataclasses import dataclass, field
from typing import Dict, Optional
from urllib.parse import parse_qs, urljoin, urlparse

import httpx
import numpy as np
import sounddevice as sd
try:
    import torch  # type: ignore
    try:
        torch.set_num_threads(int(_CPU_THREAD_CAP))
        torch.set_num_interop_threads(1)
    except Exception:
        pass
except ImportError:
    torch = None  # Standard (Lite) edition without PyTorch
import uvicorn
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel
from scipy.signal import lfilter, sosfilt, sosfilt_zi

SAMPLE_RATE = 44100
BLOCK_SIZE = 2048
try:
    # Yield GIL every 2ms (instead of 5ms) so background work cannot starve the real-time audio callback
    sys.setswitchinterval(0.002)
except Exception:
    pass
ENGINE_SCRIPT_VERSION = "0.1-patch1"
GEMINI_FLASH_LITE_MODELS = (
    "gemini-3.5-flash-lite",
    "gemini-3.1-flash-lite-preview",
    "gemini-2.5-flash-lite",
    "gemini-flash-lite-latest",
)
DEFAULT_TELEMETRY_API_BASE = "https://lyrisp.vercel.app/api"
SPATIAL_LAYOUT_PROFILES: dict[str, tuple[float, float]] = {
    "auto": (1.55, 0.90),
    "headphones": (1.55, 0.90),
    "laptop": (1.72, 0.92),
    "5.1": (2.15, 0.84),
    "7.1": (2.55, 0.80),
}
_LEGACY_SPATIAL_LAYOUT_MAP: dict[str, str] = {
    "auto": "auto",
    "headphones": "headphones",
    "laptop": "laptop",
    "speakers": "laptop",
    "5.1": "5.1",
    "7.1": "7.1",
    "2.1": "laptop",
    "3.1": "auto",
    "4.1": "auto",
}
_HEADPHONE_KEYWORDS = (
    "headphone",
    "headset",
    "earphone",
    "earbud",
    "airpod",
    "buds",
    "iem",
    "wh-1000",
    "wf-1000",
    "hyperx",
    "arctis",
    "cloud",
    "ath-",
    "dt 770",
    "dt 990",
    "hd 6",
    "beats",
)
AUDIO_QUALITY_FORMATS: dict[str, str] = {
    "low": "bestaudio[abr<=96]/bestaudio",
    "medium": "bestaudio[abr<=160]/bestaudio",
    "high": "bestaudio/best",
}
if os.environ.get("ZENITH_CACHE_DIR"):
    CACHE_DIR = Path(os.environ["ZENITH_CACHE_DIR"])
elif sys.platform == "darwin" and ".app/Contents/" in str(Path(__file__).resolve()):
    CACHE_DIR = Path.home() / "Library" / "Application Support" / "Zenith" / "cache"
else:
    CACHE_DIR = Path(__file__).parent / "cache"
CACHE_DIR.mkdir(parents=True, exist_ok=True)
LYRICS_DB_PATH = CACHE_DIR / "zenith_lyrics.db"
SLANG_DICT_PATH = Path(__file__).resolve().parent / "slang_dict.json"
AUTOMIX_MODEL_CACHE_PATH = CACHE_DIR / "automix_model.json"
AUTOMIX_MODEL_HOME_PATH = Path.home() / ".zenith_automix_model.json"
APPLIED_PATCH_PATH = Path.home() / ".zenith_applied_patch.json"
_automix_model_cache: Optional[dict] = None
_slang_dict_cache: Optional[dict] = None


def _read_applied_patch() -> Optional[dict]:
    import json as pyjson
    try:
        if APPLIED_PATCH_PATH.exists():
            data = pyjson.loads(APPLIED_PATCH_PATH.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
    except Exception:
        pass
    return None
UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
NO_WINDOW = 0x08000000 if os.name == "nt" else 0
EMPTY = np.zeros((0, 2), dtype=np.float32)


def log(msg: str) -> None:
    try:
        print(f"[Engine {time.strftime('%H:%M:%S')}] {msg}", flush=True)
    except Exception:
        try:
            safe = f"[Engine {time.strftime('%H:%M:%S')}] {msg}".encode("utf-8", "replace").decode("ascii", "replace")
            print(safe, flush=True)
        except Exception:
            pass


def _trim_process_memory() -> None:
    # Free unused Python stem cycles and CUDA allocator blocks without forcing
    # Windows SetProcessWorkingSetSize(-1, -1), which pages out live WASAPI buffers.
    try:
        import gc
        gc.collect()
    except Exception:
        pass
    if torch is not None:
        try:
            if torch.cuda.is_available():
                torch.cuda.empty_cache()
        except Exception:
            pass


try:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass


def ffmpeg_exe() -> str:
    exe = shutil.which("ffmpeg")
    if exe:
        return exe
    for cand in ("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/local/bin/ffmpeg"):
        if os.path.isfile(cand) and os.access(cand, os.X_OK):
            return cand
    import imageio_ffmpeg

    return imageio_ffmpeg.get_ffmpeg_exe()


# --------------------------------------------------------------------------- #
# Download + decode
# --------------------------------------------------------------------------- #
_CACHE_MAX_BYTES = 512 * 1024 * 1024  # 512 MB cap on audio + canvas disk cache
_CANVAS_MAX_DIRS = 8
_cache_prune_lock = threading.Lock()


def _prune_cache_dir(max_bytes: int = _CACHE_MAX_BYTES, max_canvas_dirs: int = _CANVAS_MAX_DIRS) -> None:
    """Keep CACHE_DIR bounded so canvas/audio caches never exhaust disk space."""
    if not _cache_prune_lock.acquire(blocking=False):
        return
    try:
        now = time.time()
        # 1. Remove legacy bloated 4K canvas_v3/v2/v1 dirs and stale temp dirs
        for entry in list(CACHE_DIR.iterdir()):
            name = entry.name
            try:
                if entry.is_dir():
                    if name.startswith(("canvas_v3_", "canvas_v2_", "canvas_")) and not name.startswith("canvas_v4_"):
                        shutil.rmtree(entry, ignore_errors=True)
                    elif name.startswith(".tmp_canvas_") and (now - entry.stat().st_mtime) > 120.0:
                        shutil.rmtree(entry, ignore_errors=True)
            except Exception:
                pass

        # 2. Keep only the newest max_canvas_dirs canvas_v4_* directories
        v4_dirs = []
        for entry in list(CACHE_DIR.iterdir()):
            if entry.is_dir() and entry.name.startswith("canvas_v4_"):
                try:
                    v4_dirs.append((entry.stat().st_mtime, entry))
                except Exception:
                    pass
        v4_dirs.sort(key=lambda x: x[0], reverse=True)
        for _, old_dir in v4_dirs[max_canvas_dirs:]:
            shutil.rmtree(old_dir, ignore_errors=True)

        # 3. Enforce total byte budget across disposable audio + canvas_v4 cache entries
        protected = {"zenith_lyrics.db", "automix_model.json", "cookies.txt", ".yt_app_cookies.txt"}
        items: list[tuple[float, int, Path]] = []
        total_bytes = 0
        for entry in list(CACHE_DIR.iterdir()):
            if entry.name in protected:
                continue
            try:
                st = entry.stat()
                if entry.is_file():
                    if entry.suffix in (".tmp", ".part", ".ytdl") and (now - st.st_mtime) < 120.0:
                        continue
                    sz = st.st_size
                    total_bytes += sz
                    items.append((st.st_mtime, sz, entry))
                elif entry.is_dir() and entry.name.startswith("canvas_v4_"):
                    sz = sum(f.stat().st_size for f in entry.rglob("*") if f.is_file())
                    total_bytes += sz
                    items.append((st.st_mtime, sz, entry))
            except Exception:
                pass
        if total_bytes > max_bytes:
            items.sort(key=lambda x: x[0])
            for _, sz, target in items:
                if total_bytes <= int(max_bytes * 0.8):
                    break
                try:
                    if target.is_dir():
                        shutil.rmtree(target, ignore_errors=True)
                    else:
                        target.unlink(missing_ok=True)
                    total_bytes -= sz
                except Exception:
                    pass
    except Exception:
        pass
    finally:
        _cache_prune_lock.release()


def _cached_file(key: str) -> Optional[Path]:
    for p in glob.glob(str(CACHE_DIR / f"{key}.*")):
        if not p.endswith((".part", ".ytdl", ".tmp")) and os.path.getsize(p) > 8192:
            return Path(p)
    return None


_MAX_DIRECT_AUDIO_BYTES = 150 * 1024 * 1024  # 150 MB cap against forged ?clen= OOM bombs


def _is_trusted_googlevideo_url(raw: str) -> bool:
    parsed = urlparse((raw or "").strip())
    host = (parsed.hostname or "").lower()
    return parsed.scheme == "https" and (host == "googlevideo.com" or host.endswith(".googlevideo.com"))


def _is_trusted_youtube_url(raw: str) -> bool:
    parsed = urlparse((raw or "").strip())
    host = (parsed.hostname or "").lower()
    return parsed.scheme in ("http", "https") and (
        host == "youtube.com" or host.endswith(".youtube.com") or host == "youtu.be"
    )


def _download_direct(url: str, dest: Path) -> None:
    """Parallel 2 MB ranged requests (with single-GET 200 fallback) — avoids YouTube's per-connection throttle."""
    if not _is_trusted_googlevideo_url(url):
        raise RuntimeError("Refused untrusted direct audio URL")
    q = parse_qs(urlparse(url).query)
    total = None
    if "clen" in q:
        try:
            cand = int(q["clen"][0])
            if 0 < cand <= _MAX_DIRECT_AUDIO_BYTES:
                total = cand
        except ValueError:
            total = None
    with httpx.Client(timeout=25, follow_redirects=True, headers={"User-Agent": UA}) as c:
        if total is None:
            r = c.get(url, headers={"Range": "bytes=0-0"})
            if not _is_trusted_googlevideo_url(str(r.url)):
                raise RuntimeError("Direct audio redirected to untrusted host")
            if r.status_code == 200 and len(r.content) > 8192:
                if len(r.content) > _MAX_DIRECT_AUDIO_BYTES:
                    raise RuntimeError("Direct audio response too large")
                tmp = dest.with_suffix(".tmp")
                tmp.write_bytes(r.content)
                tmp.replace(dest)
                return
            r.raise_for_status()
            cr = r.headers.get("content-range", "")
            total = int(cr.split("/")[-1]) if "/" in cr else 0
        if total <= 0:
            # Final attempt: plain GET without Range header
            r_full = c.get(url)
            r_full.raise_for_status()
            if not _is_trusted_googlevideo_url(str(r_full.url)):
                raise RuntimeError("Direct audio redirected to untrusted host")
            if len(r_full.content) <= 8192 or len(r_full.content) > _MAX_DIRECT_AUDIO_BYTES:
                raise RuntimeError("invalid content length")
            tmp = dest.with_suffix(".tmp")
            tmp.write_bytes(r_full.content)
            tmp.replace(dest)
            return
        if total > _MAX_DIRECT_AUDIO_BYTES:
            raise RuntimeError(f"Direct audio exceeds size cap ({total} bytes)")
        chunk = 2 * 1024 * 1024
        buf = bytearray(total)

        def fetch(start: int) -> None:
            end = min(start + chunk, total) - 1
            for _ in range(3):
                r = c.get(url, headers={"Range": f"bytes={start}-{end}"})
                if r.status_code in (200, 206) and len(r.content) == end - start + 1:
                    buf[start:end + 1] = r.content
                    return
            raise RuntimeError(f"range {start}-{end} failed (HTTP {r.status_code})")

        with ThreadPoolExecutor(max_workers=6) as ex:
            list(ex.map(fetch, range(0, total, chunk)))
    tmp = dest.with_suffix(".tmp")
    tmp.write_bytes(buf)
    tmp.replace(dest)


_yt_cookie_cache_mtime: float = -1.0


def _resolve_ytdlp_cookie_file() -> Optional[Path]:
    """Find Netscape cookies.txt or convert ~/.zenith_pc_cookie.txt into a Netscape jar for yt-dlp."""
    global _yt_cookie_cache_mtime
    for cand in (CACHE_DIR / "cookies.txt", _ENGINE_ROOT / "cookies.txt", Path.home() / ".zenith_yt_cookies.txt"):
        try:
            if cand.is_file() and cand.stat().st_size > 16:
                return cand
        except Exception:
            pass
    raw_file = Path.home() / ".zenith_pc_cookie.txt"
    try:
        if not raw_file.is_file() or raw_file.stat().st_size <= 8:
            return None
        mtime = raw_file.stat().st_mtime
        jar_path = CACHE_DIR / ".yt_app_cookies.txt"
        if jar_path.is_file() and _yt_cookie_cache_mtime == mtime and jar_path.stat().st_size > 32:
            return jar_path
        raw_text = raw_file.read_text(encoding="utf-8", errors="ignore").strip()
        if not raw_text:
            return None
        if raw_text.startswith("# Netscape HTTP Cookie File"):
            jar_path.write_text(raw_text, encoding="utf-8")
            _yt_cookie_cache_mtime = mtime
            return jar_path
        lines = ["# Netscape HTTP Cookie File"]
        exp = str(int(time.time()) + 86400 * 365)
        for part in raw_text.split(";"):
            kv = part.strip()
            if "=" not in kv:
                continue
            k, v = kv.split("=", 1)
            k = k.strip()
            v = v.strip()
            if not k or any(ch in k for ch in ("\t", "\r", "\n")) or any(ch in v for ch in ("\t", "\r", "\n")):
                continue
            lines.append(f".youtube.com\tTRUE\t/\tTRUE\t{exp}\t{k}\t{v}")
        if len(lines) <= 1:
            return None
        tmp_jar = jar_path.with_suffix(".tmp")
        tmp_jar.write_text("\n".join(lines) + "\n", encoding="utf-8")
        tmp_jar.replace(jar_path)
        _yt_cookie_cache_mtime = mtime
        return jar_path
    except Exception:
        return None


def _format_ytdlp_user_error(raw_err: str) -> str:
    low = (raw_err or "").lower()
    if any(k in low for k in ("no space left", "errno 28", "disk full")):
        return "พื้นที่ดิสก์ไม่พอสำหรับโหลดเพลง (กรุณาเคลียร์พื้นที่ไดรฟ์ C:) · Disk full"
    if any(k in low for k in ("sign in", "cookies", "from-browser", "not a bot", "confirm your age", "authentication")):
        return "YouTube ต้องการยืนยันตัวตน/Cookies สำหรับเพลงนี้ (ลองล็อกอินหรือเลือกเวอร์ชันอื่น) · YouTube requires sign-in/cookies"
    if any(k in low for k in ("private video", "video unavailable", "not available in your country", "removed", "copyright")):
        return "เพลงนี้ไม่พร้อมเล่นหรือถูกจำกัดสิทธิ์บน YouTube · Track unavailable or restricted"
    if any(k in low for k in ("timed out", "timeout", "getaddrinfo", "connection reset", "failed to resolve")):
        return "เชื่อมต่อ YouTube ไม่สำเร็จ (เครือข่ายช้าหรือหลุด) · Network timeout"
    cleaned = re.sub(r"https?://\S+", "", raw_err or "").strip()
    cleaned = re.sub(r"\s+", " ", cleaned)
    if len(cleaned) > 130:
        cleaned = cleaned[-130:]
    return cleaned or "โหลดเสียงจาก YouTube ไม่สำเร็จ · Audio download failed"


def _download_ytdlp(video_id: str, source: str, key: str, audio_quality: str = "high") -> Path:
    clean_vid = (video_id or "").strip()
    if clean_vid and not re.fullmatch(r"[A-Za-z0-9_-]{4,32}", clean_vid):
        raise RuntimeError("Invalid video_id")
    clean_src = (source or "").strip()
    if _is_trusted_youtube_url(clean_src):
        target = clean_src
    elif clean_vid:
        target = f"https://www.youtube.com/watch?v={clean_vid}"
    else:
        if not clean_src or clean_src.startswith("-"):
            raise RuntimeError("Invalid yt-dlp search target")
        target = f"ytsearch1:{clean_src[:200]}"
    target = target.replace("music.youtube.com", "www.youtube.com").strip()
    if not target or target.startswith("-"):
        raise RuntimeError("Invalid yt-dlp target")
    out_tmpl = str(CACHE_DIR / f"{key}.%(ext)s")
    quality_key = (audio_quality or "high").strip().lower()
    fmt = AUDIO_QUALITY_FORMATS.get(quality_key, AUDIO_QUALITY_FORMATS["high"])
    cookie_file = _resolve_ytdlp_cookie_file()
    cookie_args = ["--cookies", str(cookie_file)] if cookie_file is not None else []
    attempts: list[tuple[list[str], int]] = [
        (["--extractor-args", "youtube:player_client=android_vr,ios,tv_embedded,web", "--force-ipv4", *cookie_args], 38),
        (["--extractor-args", "youtube:player_client=ios,mweb,android_music,web_creator", *cookie_args], 38),
    ]
    last_err = ""
    auth_error_seen = False

    def _run_attempt(extra: list[str], timeout_sec: int) -> tuple[Optional[Path], str]:
        cmd = [
            sys.executable, "-m", "yt_dlp",
            "-f", fmt,
            "--no-playlist", "--quiet", "--no-warnings",
            "--retries", "2",
            "--socket-timeout", "15",
            *extra,
            "--ffmpeg-location", ffmpeg_exe(),
            "-o", out_tmpl,
            "--",
            target,
        ]
        try:
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_sec, creationflags=NO_WINDOW)
            path = _cached_file(key)
            if res.returncode == 0 and path is not None:
                return path, ""
            return None, (res.stderr or res.stdout or "unknown error")[-400:]
        except subprocess.TimeoutExpired:
            return None, "yt-dlp timed out"
        except Exception as exc:
            return None, str(exc)[-300:]

    for extra, t_out in attempts:
        path, err = _run_attempt(extra, t_out)
        if path is not None:
            threading.Thread(target=_prune_cache_dir, daemon=True).start()
            return path
        if err:
            last_err = err
            low_e = err.lower()
            if any(k in low_e for k in ("sign in", "cookies", "from-browser", "not a bot", "confirm", "authentication")):
                auth_error_seen = True

    # Final safe fallback: try browser cookies ONLY when YouTube demanded auth/cookies (never crash if DB locked)
    if auth_error_seen and cookie_file is None:
        browsers = ("edge", "chrome") if os.name == "nt" else ("chrome", "safari")
        for browser in browsers:
            path, err = _run_attempt(
                ["--cookies-from-browser", browser, "--extractor-args", "youtube:player_client=web,mweb"],
                25,
            )
            if path is not None:
                log(f"yt-dlp recovered auth via browser cookies ({browser})")
                threading.Thread(target=_prune_cache_dir, daemon=True).start()
                return path
            if err and "could not copy" not in err.lower() and "database is locked" not in err.lower():
                last_err = err

    raise RuntimeError(_format_ytdlp_user_error(last_err))


def fetch_audio(
    video_id: str,
    source: str,
    force_refresh: bool = False,
    audio_quality: str = "high",
) -> Path:
    quality_key = (audio_quality or "high").strip().lower()
    if quality_key not in AUDIO_QUALITY_FORMATS:
        quality_key = "high"
    base_id = video_id or source
    # Separate cache key for low/medium tiers so switching quality never clashes with high cache.
    cache_id = f"{base_id}:{quality_key}" if quality_key in ("low", "medium") else base_id
    key = hashlib.sha256(cache_id.encode()).hexdigest()[:16]
    if force_refresh:
        for p in glob.glob(str(CACHE_DIR / f"{key}.*")):
            try:
                os.remove(p)
            except Exception:
                pass
    else:
        cached = _cached_file(key)
        if cached:
            return cached

    has_direct_url = _is_trusted_googlevideo_url(source)
    has_yt_target = bool(video_id) or _is_trusted_youtube_url(source)
    if has_direct_url and (quality_key == "high" or not has_yt_target):
        dest = CACHE_DIR / f"{key}.audio"
        try:
            t0 = time.time()
            _download_direct(source, dest)
            log(f"direct download {dest.stat().st_size / 1e6:.1f} MB in {time.time() - t0:.1f}s")
            threading.Thread(target=_prune_cache_dir, daemon=True).start()
            return dest
        except Exception as exc:
            log(f"direct download failed ({exc}); falling back to yt-dlp")
            try:
                if dest.exists():
                    dest.unlink()
            except Exception:
                pass

    try:
        t0 = time.time()
        path = _download_ytdlp(video_id, source, key, audio_quality=quality_key)
        log(f"yt-dlp download ({quality_key}) in {time.time() - t0:.1f}s")
        return path
    except Exception as ytdlp_exc:
        if has_direct_url and quality_key in ("low", "medium"):
            dest = CACHE_DIR / f"{key}.audio"
            try:
                t0 = time.time()
                _download_direct(source, dest)
                log(f"direct fallback ({quality_key}) {dest.stat().st_size / 1e6:.1f} MB in {time.time() - t0:.1f}s")
                return dest
            except Exception:
                try:
                    if dest.exists():
                        dest.unlink()
                except Exception:
                    pass
        raise ytdlp_exc


def decode(path: Path) -> np.ndarray:
    cmd = [ffmpeg_exe(), "-v", "error", "-i", str(path),
           "-f", "f32le", "-ac", "2", "-ar", str(SAMPLE_RATE), "pipe:1"]
    res = subprocess.run(cmd, capture_output=True, creationflags=NO_WINDOW)
    if res.returncode != 0 or not res.stdout:
        raise RuntimeError(f"ffmpeg decode failed: {res.stderr[-300:]!r}")
    return np.frombuffer(res.stdout, dtype=np.float32).reshape(-1, 2).copy()


# --------------------------------------------------------------------------- #
# AI: stems + beats
# --------------------------------------------------------------------------- #
def _estimate_npu_tops(name: str = "") -> float:
    """Estimates NPU INT8 TOPS from device/CPU name for >= 40 TOPS gating."""
    low = (name or "").lower()
    if any(k in low for k in ("ai boost", "lunar lake", "arrow lake", "core ultra 2")):
        return 48.0
    if any(k in low for k in ("xdna2", "ryzen ai 3", "strix")):
        return 50.0
    if any(k in low for k in ("hexagon", "snapdragon x")):
        return 45.0
    if any(k in low for k in ("xdna", "ryzen 7", "ryzen 8", "meteor lake", "core ultra 1")):
        return 11.0
    return 0.0


_gpu_ai_lock = threading.Lock()
DIAG_LOG_PATH = Path.home() / ".lyrisp" / "lyrisp_diagnostics.jsonl"
_diag_lock = threading.Lock()


def _diag_record(kind: str, **fields) -> None:
    """Append a structured diagnostic event (CPU spike, audio glitch, LLM/mix timing) to ~/.lyrisp/lyrisp_diagnostics.jsonl."""
    import json as pyjson
    try:
        DIAG_LOG_PATH.parent.mkdir(parents=True, exist_ok=True)
        if DIAG_LOG_PATH.exists() and DIAG_LOG_PATH.stat().st_size > 2 * 1024 * 1024:
            bak = DIAG_LOG_PATH.with_suffix(".jsonl.old")
            try:
                DIAG_LOG_PATH.replace(bak)
            except Exception:
                pass
        rec = {"ts": time.strftime("%Y-%m-%dT%H:%M:%S"), "kind": kind}
        rec.update(fields)
        line = pyjson.dumps(rec, ensure_ascii=False) + "\n"
        with _diag_lock:
            with open(DIAG_LOG_PATH, "a", encoding="utf-8") as fh:
                fh.write(line)
    except Exception:
        pass


def _has_non_latin_script(text: str) -> bool:
    """True when text contains non-Latin script (Korean/Japanese/Chinese/Thai/etc.), not pure English."""
    return any(ord(ch) > 0x024F and not ch.isspace() for ch in (text or ""))


def _line_needs_translation(text: str, target_lang: str) -> bool:
    """Skip translating lines already written purely in the user's target language."""
    s = (text or "").strip()
    if not s:
        return False
    lang = (target_lang or "th").split("-")[0].lower()
    if lang == "th":
        # Needs translation only if it contains non-Thai letters (English, Korean, Japanese, etc.)
        return any(ch.isalpha() and not ("\u0e00" <= ch <= "\u0e7f") for ch in s)
    if lang == "en":
        return _has_non_latin_script(s)
    if lang == "ko":
        return any(ch.isalpha() and not ("\uac00" <= ch <= "\ud7af" or "\u1100" <= ch <= "\u11ff" or "\u3130" <= ch <= "\u318f") for ch in s)
    if lang == "ja":
        return any(ch.isalpha() and not ("\u3040" <= ch <= "\u30ff" or "\u4e00" <= ch <= "\u9fff") for ch in s)
    return True


def _line_needs_pronunciation(text: str, target_lang: str) -> bool:
    """Only generate English phonetics for foreign non-Latin scripts (not English and not the user's own target script)."""
    s = (text or "").strip()
    if not s:
        return False
    lang = (target_lang or "th").split("-")[0].lower()
    for ch in s:
        if not ch.isalpha():
            continue
        if ord(ch) <= 0x024F:
            continue
        if lang == "th" and "\u0e00" <= ch <= "\u0e7f":
            continue
        if lang == "ko" and ("\uac00" <= ch <= "\ud7af" or "\u1100" <= ch <= "\u11ff" or "\u3130" <= ch <= "\u318f"):
            continue
        if lang == "ja" and ("\u3040" <= ch <= "\u30ff" or "\u4e00" <= ch <= "\u9fff"):
            continue
        return True
    return False


def detect_best_device():
    """
    Hardware priority for AI Stem Separation & CUE-DETR:
    1. NPU (if runnable NPU backend & >= 40 TOPS INT8)
    2. Discrete GPU: CUDA (NVIDIA) -> DirectML dGPU (AMD Radeon / Intel Arc discrete) -> Apple MPS (Metal)
    3. Integrated GPU: DirectML iGPU (Intel Arc / Iris Xe / UHD / AMD iGPU)
    4. CPU fallback (last resort)
    """
    if torch is None:
        return "cpu", "Standard DSP (CPU)"

    dml_mod = None
    dml_adapters = []
    try:
        import torch_directml  # type: ignore

        dml_mod = torch_directml
        cnt = torch_directml.device_count() if hasattr(torch_directml, "device_count") else 1
        for idx in range(max(1, cnt)):
            dml_name = str(torch_directml.device_name(idx)) if hasattr(torch_directml, "device_name") else f"DirectML #{idx}"
            dml_adapters.append((idx, dml_name, dml_name.lower()))
    except Exception:
        pass

    # 1. NPU first (only if runnable via DirectML NPU adapter & >= 40 TOPS INT8)
    if dml_mod is not None:
        for idx, dml_name, low_name in dml_adapters:
            if any(k in low_name for k in ("npu", "neural", "ai boost", "xdna", "hexagon")):
                tops = _estimate_npu_tops(dml_name)
                if tops >= 40.0:
                    return dml_mod.device(idx), f"NPU ({dml_name} · {int(tops)} TOPS)"

    # 2. Discrete GPU: NVIDIA CUDA -> AMD Radeon / Intel Arc dGPU (DirectML) -> Apple MPS (Metal)
    if torch.cuda.is_available():
        name = torch.cuda.get_device_name(0)
        return "cuda", f"CUDA ({name})"

    if dml_mod is not None:
        for idx, dml_name, low_name in dml_adapters:
            if any(k in low_name for k in ("npu", "neural", "ai boost", "xdna", "hexagon", "microsoft basic")):
                continue
            is_igpu = any(k in low_name for k in ("uhd", "iris", "hd graphics", "vega", "radeon(tm) graphics", "integrated"))
            if not is_igpu and any(k in low_name for k in ("radeon rx", "radeon pro", "geforce", "rtx", "gtx", "quadro", "arc a", "arc b")):
                return dml_mod.device(idx), f"dGPU DirectML ({dml_name})"

    if hasattr(torch.backends, "mps") and torch.backends.mps.is_available():
        return "mps", "MPS / Metal (Apple Silicon)"

    # 3. Integrated GPU (Intel Arc iGPU / Iris Xe / UHD / AMD iGPU via DirectML)
    if dml_mod is not None:
        for idx, dml_name, low_name in dml_adapters:
            if any(k in low_name for k in ("npu", "neural", "ai boost", "xdna", "hexagon", "microsoft basic")):
                continue
            return dml_mod.device(idx), f"iGPU DirectML ({dml_name})"

    # 4. CPU fallback (last resort)
    try:
        import openvino as ov  # type: ignore

        devs = ov.Core().available_devices
        if "NPU" in devs:
            return "cpu", "CPU (OpenVINO NPU detected)"
    except Exception:
        pass
    return "cpu", "CPU"


class StemSeparator:
    def __init__(self) -> None:
        self.device, self.device_label = detect_best_device()
        self._lock = threading.Lock()
        self._model = None

    def model(self):
        with self._lock:
            if self._model is None:
                from demucs.pretrained import get_model

                log(f"loading Demucs htdemucs on {self.device_label}...")
                m = get_model("htdemucs")
                m.to(self.device).eval()
                self._model = m
            return self._model

    def separate(self, mix: np.ndarray) -> Dict[str, np.ndarray]:
        if torch is None:
            return self._separate_dsp_fallback(mix)
        try:
            from demucs.apply import apply_model
        except ImportError:
            return self._separate_dsp_fallback(mix)

        model = self.model()
        wav = torch.from_numpy(np.ascontiguousarray(mix.T))  # (2, n)
        ref = wav.mean(0)
        mean, std = ref.mean(), ref.std() + 1e-8
        wav = (wav - mean) / std
        is_gpu = str(self.device) != "cpu"
        use_cuda_amp = str(self.device) == "cuda"
        amp_ctx = torch.autocast("cuda", dtype=torch.float16) if use_cuda_amp else nullcontext()
        with self._lock, torch.inference_mode(), amp_ctx:
            out = apply_model(
                model, wav.unsqueeze(0).to(self.device),
                shifts=0, split=True, overlap=0.25 if is_gpu else 0.1, progress=False,
            )[0]
        out = (out.float().cpu() * std + mean).numpy()
        if use_cuda_amp:
            torch.cuda.empty_cache()
        return {name: np.ascontiguousarray(out[i].T, dtype=np.float32)
                for i, name in enumerate(model.sources)}

    def unload(self) -> None:
        with self._lock:
            self._model = None
        _trim_process_memory()

    @staticmethod
    def _separate_dsp_fallback(mix: np.ndarray) -> Dict[str, np.ndarray]:
        """Lightweight Mid-Side + filter-bank 4-stem approximation for Standard (Lite) edition."""
        from scipy.signal import butter
        sos_lp = butter(4, 180.0 / (SAMPLE_RATE * 0.5), btype="low", output="sos")
        sos_bp = butter(2, [260.0 / (SAMPLE_RATE * 0.5), 4200.0 / (SAMPLE_RATE * 0.5)], btype="band", output="sos")
        bass = sosfilt(sos_lp, mix, axis=0).astype(np.float32)
        mid = ((mix[:, 0] + mix[:, 1]) * 0.5).astype(np.float32)
        side = ((mix[:, 0] - mix[:, 1]) * 0.5).astype(np.float32)
        mid_bp = sosfilt(sos_bp, np.column_stack([mid, mid]), axis=0).astype(np.float32)
        vocals = np.ascontiguousarray(mid_bp * 0.85, dtype=np.float32)
        drums = np.ascontiguousarray(bass * 0.45, dtype=np.float32)
        bass_stem = np.ascontiguousarray(bass * 0.55, dtype=np.float32)
        other = np.ascontiguousarray(mix - vocals - drums - bass_stem, dtype=np.float32)
        return {"vocals": vocals, "drums": drums, "bass": bass_stem, "other": other}


def analyze_beats(mix: np.ndarray) -> tuple[float, np.ndarray]:
    try:
        import librosa
        mono = mix[::2].mean(axis=1)  # 22050 Hz mono
        tempo, beats = librosa.beat.beat_track(y=mono, sr=SAMPLE_RATE // 2, units="time")
        bpm = float(np.atleast_1d(tempo)[0]) if np.size(tempo) else 0.0
        return bpm, np.asarray(beats, dtype=np.float32)
    except ImportError:
        # Lightweight NumPy onset-energy beat grid for Standard (Lite) edition
        sr = SAMPLE_RATE // 4
        mono = mix[::4].mean(axis=1).astype(np.float32)
        hop = 256
        n_frames = len(mono) // hop
        if n_frames < 16:
            return 120.0, np.arange(0.0, len(mono) / sr, 0.5, dtype=np.float32)
        frames = mono[: n_frames * hop].reshape(n_frames, hop)
        rms = np.sqrt(np.mean(frames * frames, axis=1) + 1e-9)
        onset = np.maximum(0.0, np.diff(rms, prepend=rms[0]))
        fps = sr / hop
        min_lag = max(1, int(fps * 60.0 / 170.0))
        max_lag = max(min_lag + 1, int(fps * 60.0 / 70.0))
        ac = np.correlate(onset - onset.mean(), onset - onset.mean(), mode="full")[len(onset) - 1 :]
        best_lag = min_lag + int(np.argmax(ac[min_lag : min(len(ac), max_lag)]))
        bpm = float(60.0 * fps / max(1, best_lag))
        beat_period = 60.0 / max(40.0, bpm)
        dur = len(mono) / sr
        beats = np.arange(0.0, dur, beat_period, dtype=np.float32)
        return bpm, beats


class CueDetrDetector:
    """
    CUE-DETR (ISMIR — disco-eth/cue-detr): DJ Cue Point & Phrase Boundary
    estimation via Object Detection (DETR) on Mel-Spectrograms.
    """

    PROCESSOR_ID = "facebook/detr-resnet-50"
    PROCESSOR_REV = "1d5f47bd3bdd2c4bbfa585418ffe6da5028b4c0b"
    MODEL_ID = "disco-eth/cue-detr"
    MODEL_REV = "caca89ab48f3187a98beb0fdf782e7f0626dcad2"
    OVERLAP = 0.75
    W_WIN = 355
    PADDING = 266

    def __init__(self, device: object) -> None:
        # DirectML lacks a couple of DETR ops on some drivers; CUDA/MPS/CPU run DETR natively
        dev_str = str(device)
        self.device = device if dev_str in ("cuda", "mps", "cpu") else "cpu"
        self._lock = threading.Lock()
        self._processor = None
        self._model = None
        self.available = False
        self._unavailable = False

    def _ensure_loaded(self):
        with self._lock:
            if self._unavailable:
                raise RuntimeError("CUE-DETR unavailable")
            if self._model is None:
                try:
                    from transformers import DetrForObjectDetection, DetrImageProcessor
                except Exception as imp_exc:
                    self._unavailable = True
                    raise RuntimeError(str(imp_exc)) from imp_exc

                log(f"loading CUE-DETR ({self.MODEL_ID}) on {self.device}...")
                proc = DetrImageProcessor.from_pretrained(self.PROCESSOR_ID, revision=self.PROCESSOR_REV)
                mdl = DetrForObjectDetection.from_pretrained(self.MODEL_ID, revision=self.MODEL_REV)
                mdl.to(self.device).eval()
                self._processor = proc
                self._model = mdl
                self.available = True
            elif str(self.device) != "cpu":
                self._model.to(self.device)
            return self._processor, self._model

    def offload(self, drop_weights: bool = True) -> None:
        with self._lock:
            if self._model is not None:
                if drop_weights:
                    self._model = None
                    self._processor = None
                elif str(self.device) != "cpu":
                    self._model.to("cpu")
        _trim_process_memory()

    def detect_cues(self, mix: np.ndarray, sensitivity: float = 0.58, radius: int = 16) -> list[float]:
        if self._unavailable:
            return []
        y = np.ascontiguousarray(mix[::2].mean(axis=1), dtype=np.float32)  # 22050 Hz mono
        if len(y) < 22050 * 15:
            return []

        import librosa
        from matplotlib import cm
        from PIL import Image
        from scipy.signal import find_peaks

        processor, model = self._ensure_loaded()

        m_spec = librosa.feature.melspectrogram(y=y, sr=22050, n_fft=2048, hop_length=512)
        m_db = librosa.power_to_db(m_spec, ref=np.max)

        arr = m_db[::-1]
        sm = cm.ScalarMappable(cmap="viridis")
        sm.set_clim(float(arr.min()), float(arr.max()))
        rgba = np.require(sm.to_rgba(arr, bytes=True), requirements="C")
        im = Image.frombuffer("RGBA", (rgba.shape[1], rgba.shape[0]), rgba, "raw", "RGBA", 0, 1)
        image = np.array(im)[:, :, :3]

        step = self.W_WIN * (1.0 - self.OVERLAP)
        n_windows = int(np.floor((image.shape[1] + self.PADDING) / step))
        if n_windows <= 0:
            self.offload()
            return []

        images = []
        borders = []
        for i in range(n_windows):
            l = int(np.floor(i * step)) - self.PADDING
            r = l + self.W_WIN
            borders.append(l)
            if l < 0:
                seg = image[:, :r]
                seg = np.pad(seg, ((0, 0), (-l, 0), (0, 0)), mode="linear_ramp")
            elif r > image.shape[1]:
                seg = image[:, l:]
                seg = np.pad(seg, ((0, 0), (0, r - l - seg.shape[1]), (0, 0)), mode="linear_ramp")
            else:
                seg = image[:, l:r]
            images.append(seg)

        scores_all: list[float] = []
        pos_all: list[int] = []
        batch_size = 8
        use_cuda_amp = str(self.device) == "cuda"
        with self._lock, torch.inference_mode():
            if str(self.device) != "cpu":
                model.to(self.device)
            try:
                for b0 in range(0, len(images), batch_size):
                    batch_imgs = images[b0:b0 + batch_size]
                    batch_borders = borders[b0:b0 + batch_size]
                    enc = processor.preprocess(batch_imgs, do_resize=False, return_tensors="pt")
                    pv = enc["pixel_values"].to(self.device)
                    amp_ctx = torch.autocast("cuda", dtype=torch.float16) if use_cuda_amp else nullcontext()
                    with amp_ctx:
                        outputs = model(pv)
                    preds = processor.post_process_object_detection(outputs, 0.0, [(128, self.W_WIN)] * pv.shape[0])
                    for p, border in zip(preds, batch_borders):
                        sc = p["scores"].detach().float().cpu().tolist()
                        bx = p["boxes"].detach().float().cpu()
                        centers = ((bx[:, 0] + bx[:, 2]) // 2 + border).long().tolist()
                        scores_all.extend(sc)
                        pos_all.extend(centers)
            finally:
                self._model = None
                self._processor = None
        _trim_process_memory()

        if not scores_all:
            return []

        pairs = sorted(zip(pos_all, scores_all), key=lambda x: x[0])
        positions = np.array([p for p, _ in pairs], dtype=np.int64)
        sc_arr = np.array([s for _, s in pairs], dtype=np.float32)
        denom = float(sc_arr.max() - sc_arr.min())
        if denom > 1e-6:
            sc_norm = (sc_arr - sc_arr.min()) / denom
        else:
            sc_norm = sc_arr

        peaks, _ = find_peaks(sc_norm, height=sensitivity, distance=radius)
        valid_frames = [int(positions[idx]) for idx in peaks if 0 <= positions[idx] < m_db.shape[1]]
        times = librosa.frames_to_time(valid_frames, sr=22050, hop_length=512)
        return sorted({round(float(t), 2) for t in times if t >= 0.0})


def snap_to_beat(sec: float, beats: np.ndarray) -> float:
    if len(beats) == 0:
        return sec
    idx = int(np.argmin(np.abs(beats - sec)))
    return float(beats[idx]) if abs(float(beats[idx]) - sec) <= 1.2 else sec


_upgrade_state = {
    "running": False,
    "progress": 0.0,
    "stage": "",
    "speed_text": "",
    "eta_text": "",
    "logs": [],
    "error": None,
}
_llm_setup_state = {
    "running": False,
    "progress": 0.0,
    "stage": "",
    "error": None,
    "ready": False,
}


def _llm_consent_path() -> Path:
    return Path(__file__).resolve().parent / "llm_consent.json"


def _read_llm_consent() -> Optional[bool]:
    import json as pyjson
    try:
        p = _llm_consent_path()
        if not p.exists():
            return None
        data = pyjson.loads(p.read_text(encoding="utf-8"))
        val = data.get("install_llm")
        if isinstance(val, bool):
            return val
        if isinstance(val, (int, float)):
            return bool(val)
        if isinstance(val, str):
            s = val.strip().lower()
            if s in ("true", "1", "yes"):
                return True
            if s in ("false", "0", "no"):
                return False
    except Exception:
        pass
    return None


def _is_pro_packages_installed() -> bool:
    if torch is None:
        return False
    import importlib.util
    return importlib.util.find_spec("demucs") is not None


def _get_edition_info() -> dict:
    import json as pyjson
    pro_installed = _is_pro_packages_installed()
    edition = "deluxe" if pro_installed else "standard"
    try:
        edition_file = Path(__file__).resolve().parent / "edition.json"
        if edition_file.exists():
            data = pyjson.loads(edition_file.read_text(encoding="utf-8"))
            raw = str(data.get("edition", "")).strip().lower()
            if raw == "pro":
                edition = "deluxe"
            elif raw in ("standard", "deluxe"):
                edition = raw
    except Exception:
        pass
    if edition == "deluxe" and not pro_installed:
        edition = "standard"
    return {
        "edition": edition,
        "pro_installed": pro_installed,
        "deluxe_installed": pro_installed,
        "upgrade_cost": "~3.8 GB download & storage (PyTorch + Demucs v4 + CUE-DETR); 16 GB RAM & GPU > 4 GB VRAM recommended",
    }


_warmup_state = {"progress": 0.0, "stage": "Starting Audio Engine...", "ready": False}


def warmup(sep: StemSeparator, cue_detr: CueDetrDetector) -> None:
    """Fast lazy startup: verify edition & hardware device without pre-allocating idle PyTorch/DETR buffers."""
    try:
        ed = _get_edition_info()
        if not ed["pro_installed"] or ed["edition"] == "standard":
            _warmup_state.update({"progress": 1.0, "stage": "Standard DSP Ready", "ready": True})
            log("warm-up done (Standard DSP mode)")
            return
        _warmup_state.update({"progress": 1.0, "stage": f"Ready ({sep.device_label})", "ready": True})
        log(f"warm-up done (Lazy AI mode ready on {sep.device_label}; zero idle model RAM)")
    except Exception as exc:
        _warmup_state.update({"progress": 1.0, "stage": "Ready (Fallback)", "ready": True})
        log(f"warm-up warning: {exc}")


EQ_10_CENTER_HZ = (32.0, 64.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)


def _peaking_biquad_sos(fc: float, gain_db: float, q: float = 1.05, fs: float = SAMPLE_RATE) -> np.ndarray:
    """Audio EQ Cookbook peaking filter returned as a 1x6 SOS row [b0, b1, b2, 1.0, a1, a2]."""
    a_amp = 10.0 ** (gain_db / 40.0)
    w0 = 2.0 * np.pi * min(fc, fs * 0.45) / fs
    alpha = np.sin(w0) / (2.0 * q)
    cos_w0 = np.cos(w0)
    b0 = 1.0 + alpha * a_amp
    b1 = -2.0 * cos_w0
    b2 = 1.0 - alpha * a_amp
    a0 = 1.0 + alpha / a_amp
    a1 = -2.0 * cos_w0
    a2 = 1.0 - alpha / a_amp
    return np.array([b0 / a0, b1 / a0, b2 / a0, 1.0, a1 / a0, a2 / a0], dtype=np.float64)


def _low_shelf_biquad_sos(fc: float, gain_db: float, s: float = 0.85, fs: float = SAMPLE_RATE) -> np.ndarray:
    """Audio EQ Cookbook low-shelf filter for punchy 32Hz sub-bass response."""
    a_amp = 10.0 ** (gain_db / 40.0)
    w0 = 2.0 * np.pi * min(fc, fs * 0.45) / fs
    cos_w0 = np.cos(w0)
    sin_w0 = np.sin(w0)
    alpha = sin_w0 * 0.5 * np.sqrt((a_amp + 1.0 / a_amp) * (1.0 / s - 1.0) + 2.0)
    two_sqrt_a_alpha = 2.0 * np.sqrt(a_amp) * alpha
    b0 = a_amp * ((a_amp + 1.0) - (a_amp - 1.0) * cos_w0 + two_sqrt_a_alpha)
    b1 = 2.0 * a_amp * ((a_amp - 1.0) - (a_amp + 1.0) * cos_w0)
    b2 = a_amp * ((a_amp + 1.0) - (a_amp - 1.0) * cos_w0 - two_sqrt_a_alpha)
    a0 = (a_amp + 1.0) + (a_amp - 1.0) * cos_w0 + two_sqrt_a_alpha
    a1 = -2.0 * ((a_amp - 1.0) + (a_amp + 1.0) * cos_w0)
    a2 = (a_amp + 1.0) + (a_amp - 1.0) * cos_w0 - two_sqrt_a_alpha
    return np.array([b0 / a0, b1 / a0, b2 / a0, 1.0, a1 / a0, a2 / a0], dtype=np.float64)


def _high_shelf_biquad_sos(fc: float, gain_db: float, s: float = 0.85, fs: float = SAMPLE_RATE) -> np.ndarray:
    """Audio EQ Cookbook high-shelf filter for airy 16kHz sparkle."""
    a_amp = 10.0 ** (gain_db / 40.0)
    w0 = 2.0 * np.pi * min(fc, fs * 0.45) / fs
    cos_w0 = np.cos(w0)
    sin_w0 = np.sin(w0)
    alpha = sin_w0 * 0.5 * np.sqrt((a_amp + 1.0 / a_amp) * (1.0 / s - 1.0) + 2.0)
    two_sqrt_a_alpha = 2.0 * np.sqrt(a_amp) * alpha
    b0 = a_amp * ((a_amp + 1.0) + (a_amp - 1.0) * cos_w0 + two_sqrt_a_alpha)
    b1 = -2.0 * a_amp * ((a_amp - 1.0) + (a_amp + 1.0) * cos_w0)
    b2 = a_amp * ((a_amp + 1.0) + (a_amp - 1.0) * cos_w0 - two_sqrt_a_alpha)
    a0 = (a_amp + 1.0) - (a_amp - 1.0) * cos_w0 + two_sqrt_a_alpha
    a1 = 2.0 * ((a_amp - 1.0) - (a_amp + 1.0) * cos_w0)
    a2 = (a_amp + 1.0) - (a_amp - 1.0) * cos_w0 - two_sqrt_a_alpha
    return np.array([b0 / a0, b1 / a0, b2 / a0, 1.0, a1 / a0, a2 / a0], dtype=np.float64)


def _normalized_bpm_ratio(bpm_a: float, bpm_b: float) -> float:
    """Folds Deck B BPM into Deck A's octave (60<->120) matching Apple/Zenith TransitionPlanner."""
    if bpm_a <= 50.0 or bpm_b <= 50.0:
        return 1.0
    ratio = bpm_a / bpm_b
    while ratio > 1.5:
        ratio *= 0.5
    while ratio < 0.67:
        ratio *= 2.0
    return ratio


def _estimate_key_and_energy(mix: np.ndarray) -> tuple[int, float]:
    key_idx, energy, _ = _estimate_audio_profile(mix)
    return key_idx, energy


def _estimate_audio_profile(mix: np.ndarray) -> tuple[int, float, float]:
    """Lightweight 12-bin FFT chroma peak (0..11), normalized RMS energy (0..1), and valence/mood proxy (0..1)."""
    if mix is None or len(mix) < 4096:
        return -1, 0.5, 0.5
    try:
        mono = mix[::4].mean(axis=1).astype(np.float32)
        rms = float(np.sqrt(np.mean(mono * mono) + 1e-12))
        energy = float(np.clip(rms / 0.25, 0.0, 1.0))
        sr = SAMPLE_RATE / 4.0
        max_n = min(len(mono), int(sr * 60))
        start = max(0, (len(mono) - max_n) // 2)
        seg = mono[start:start + max_n]
        n_fft = 8192
        if len(seg) < n_fft:
            seg = np.pad(seg, (0, n_fft - len(seg)))
        hop = max(2048, len(seg) // 16)
        chroma = np.zeros(12, dtype=np.float64)
        freqs = np.fft.rfftfreq(n_fft, d=1.0 / sr)
        valid = (freqs >= 65.0) & (freqs <= 2100.0)
        vf = freqs[valid]
        midi = np.round(69.0 + 12.0 * np.log2(vf / 440.0)).astype(np.int32) % 12
        win = np.hanning(n_fft).astype(np.float32)
        centroid_sum = 0.0
        centroid_count = 0
        for pos in range(0, len(seg) - n_fft + 1, hop):
            mag = np.abs(np.fft.rfft(seg[pos:pos + n_fft] * win))[valid]
            np.add.at(chroma, midi, mag)
            mag_sum = float(np.sum(mag))
            if mag_sum > 1e-9:
                centroid_sum += float(np.sum(vf * mag) / mag_sum)
                centroid_count += 1
        key_idx = int(np.argmax(chroma)) if float(np.max(chroma)) > 0.0 else -1
        # Valence proxy: combine major-vs-minor third brightness with spectral centroid
        brightness = 0.5
        if centroid_count > 0:
            mean_centroid = centroid_sum / centroid_count
            brightness = float(np.clip((mean_centroid - 350.0) / 1150.0, 0.0, 1.0))
        major_bias = 0.5
        if key_idx >= 0:
            maj_3 = float(chroma[(key_idx + 4) % 12])
            min_3 = float(chroma[(key_idx + 3) % 12])
            denom = maj_3 + min_3
            if denom > 1e-9:
                major_bias = float(np.clip(maj_3 / denom, 0.0, 1.0))
        valence = float(np.clip(0.55 * brightness + 0.45 * major_bias, 0.0, 1.0))
        return key_idx, round(energy, 4), round(valence, 4)
    except Exception:
        return -1, 0.5, 0.5


def _load_automix_model() -> Optional[dict]:
    import json as pyjson
    global _automix_model_cache
    if _automix_model_cache is not None:
        return _automix_model_cache
    for cand in (AUTOMIX_MODEL_CACHE_PATH, AUTOMIX_MODEL_HOME_PATH):
        try:
            if cand.exists():
                data = pyjson.loads(cand.read_text(encoding="utf-8"))
                if isinstance(data, dict) and isinstance(data.get("weights"), list):
                    _automix_model_cache = data
                    return data
        except Exception:
            pass
    return None


def _save_automix_model(model: dict) -> dict:
    import json as pyjson
    global _automix_model_cache
    AUTOMIX_MODEL_CACHE_PATH.parent.mkdir(parents=True, exist_ok=True)
    AUTOMIX_MODEL_CACHE_PATH.write_text(pyjson.dumps(model, indent=2), encoding="utf-8")
    _automix_model_cache = model
    return model


def score_automix_transition(features: dict) -> float:
    model = _load_automix_model()
    if not model:
        return 0.5
    try:
        names = model.get("feature_names") or [
            "bpm_a", "bpm_b", "bpm_diff", "key_diff", "energy_a", "energy_b",
            "out_sec", "out_beat", "in_sec", "in_beat", "crossfade_sec",
        ]
        mean = model.get("mean") or [0.0] * len(names)
        std = model.get("std") or [1.0] * len(names)
        weights = model.get("weights") or []
        bias = float(model.get("bias", 0.0))
        if len(weights) != len(names):
            return 0.5
        z = bias
        for idx, name in enumerate(names):
            val = float(features.get(name, 0.0))
            s = float(std[idx]) if idx < len(std) and abs(float(std[idx])) > 1e-6 else 1.0
            m = float(mean[idx]) if idx < len(mean) else 0.0
            z += ((val - m) / s) * float(weights[idx])
        z = max(-30.0, min(30.0, z))
        return round(float(1.0 / (1.0 + np.exp(-z))), 4)
    except Exception:
        return 0.5


# --------------------------------------------------------------------------- #
# Player
# --------------------------------------------------------------------------- #
@dataclass
class Track:
    track_id: str
    video_id: str = ""
    title: str = ""
    artist: str = ""
    album_art: str = ""
    album_name: str = ""
    mix: np.ndarray = field(default_factory=lambda: EMPTY)
    stems: Optional[Dict[str, np.ndarray]] = None
    playable: bool = False
    stems_ready: bool = False
    sep_submitted: bool = False
    stem_blend: float = 0.0
    evicted: bool = False
    bpm: float = 0.0
    beats: np.ndarray = field(default_factory=lambda: np.zeros(0, dtype=np.float32))
    cues_sec: list[float] = field(default_factory=list)
    cue_source: str = "beat"
    duration_sec: float = 0.0
    intro_cue: int = 0
    outro_cue: int = 0
    key_idx: int = -1
    energy: float = 0.5
    valence: float = 0.5
    source_quality: str = "high"
    source_format: str = "Opus / WebM"
    source_bitrate_kbps: int = 160
    loudness_lufs: Optional[float] = None
    error: Optional[str] = None

    @property
    def num_samples(self) -> int:
        return len(self.mix)


class _WsolaKeyLock:
    """
    Real-time stateful WSOLA (Waveform Similarity Overlap-Add) time-scaler
    for Master Tempo / Key Lock: changes playback tempo (`rate`) without
    altering pitch or timbre (eliminating the chipmunk effect).
    """

    WIN = 1200      # ~27.2 ms at 44.1 kHz
    HOP = 600       # 50% overlap (exact COLA Hann window)
    DELTA = 260     # +/- 5.9 ms similarity search radius
    CORR = 256      # cross-correlation window length

    def __init__(self) -> None:
        n = np.arange(self.WIN, dtype=np.float32)
        self._win = (0.5 * (1.0 - np.cos(2.0 * np.pi * n / self.WIN)))[:, None]
        self._out_buf = np.zeros((0, 2), dtype=np.float32)
        self._ola_tail = np.zeros((self.HOP, 2), dtype=np.float32)
        self._in_pos: float = 0.0
        self._initialized: bool = False

    def reset(self) -> None:
        self._out_buf = np.zeros((0, 2), dtype=np.float32)
        self._ola_tail.fill(0.0)
        self._in_pos = 0.0
        self._initialized = False

    @staticmethod
    def _slice_pad(arr: np.ndarray, start: int, length: int) -> np.ndarray:
        n_tot = len(arr)
        if start >= 0 and start + length <= n_tot:
            return arr[start : start + length]
        out = np.zeros((length, 2), dtype=np.float32)
        s0 = max(0, start)
        s1 = min(n_tot, start + length)
        if s1 > s0:
            d0 = s0 - start
            out[d0 : d0 + (s1 - s0)] = arr[s0:s1]
        return out

    def process(self, arr: np.ndarray, pos_b: int, k: int, rate: float) -> np.ndarray:
        if k <= 0:
            return np.zeros((0, 2), dtype=np.float32)
        if not self._initialized or abs(self._in_pos - pos_b) > self.WIN * 3:
            self._out_buf = np.zeros((0, 2), dtype=np.float32)
            head = self._slice_pad(arr, pos_b, self.HOP)
            self._ola_tail = head * self._win[self.HOP :]
            self._in_pos = float(pos_b)
            self._initialized = True

        chunks = [self._out_buf] if len(self._out_buf) > 0 else []
        avail = len(self._out_buf)
        n_tot = len(arr)

        while avail < k:
            t_pos = int(round(self._in_pos))
            best_d = 0
            if self.DELTA > 0 and t_pos - self.DELTA >= 0 and t_pos + self.DELTA + self.CORR <= n_tot:
                ref = self._ola_tail[: self.CORR].mean(axis=1)
                cand_slice = arr[t_pos - self.DELTA : t_pos + self.DELTA + self.CORR]
                cand = cand_slice.mean(axis=1)
                if float(np.max(np.abs(ref))) > 1e-5:
                    corr = np.correlate(cand, ref, mode="valid")
                    c2 = cand * cand
                    csum = np.empty(len(c2) + 1, dtype=np.float32)
                    csum[0] = 0.0
                    np.cumsum(c2, out=csum[1:])
                    win_e = csum[self.CORR :] - csum[: -self.CORR]
                    norm_corr = corr / np.sqrt(np.maximum(win_e, 1e-7))
                    best_d = int(np.argmax(norm_corr)) - self.DELTA

            grain = self._slice_pad(arr, t_pos + best_d, self.WIN) * self._win
            hop_out = self._ola_tail + grain[: self.HOP]
            self._ola_tail = grain[self.HOP :].copy()
            chunks.append(hop_out)
            avail += self.HOP
            self._in_pos += self.HOP * rate

        merged = np.vstack(chunks) if len(chunks) > 1 else chunks[0]
        out = np.ascontiguousarray(merged[:k], dtype=np.float32)
        self._out_buf = merged[k:].copy()
        return out


class Player:
    def __init__(self, sep: StemSeparator, cue_detr: CueDetrDetector) -> None:
        self.sep = sep
        self.cue_detr = cue_detr
        self.io_pool = ThreadPoolExecutor(max_workers=4)
        self.analysis_pool = ThreadPoolExecutor(max_workers=2)
        self.gpu_pool = ThreadPoolExecutor(max_workers=1)
        self.lock = threading.RLock()
        self.tracks: Dict[str, Track] = {}

        self.deck_a: Optional[Track] = None
        self.deck_b: Optional[Track] = None
        self.next_id: Optional[str] = None
        self.ended_id: Optional[str] = None
        self._eof_wait_since: float = 0.0
        self.preload_ids: list[str] = []
        self.pos_a = 0
        self.pos_b = 0.0
        self.mix_rate_b = 1.0
        self.is_playing = False
        self.mixing = False
        self.mix_progress = 0
        self.mix_len = 14 * SAMPLE_RATE

        self.automix_mode = "dynamic"
        self.automix_duration_sec = 14.0
        self.automix_enabled = True
        self.smart_dj_enabled: bool = True
        ed0 = _get_edition_info()
        self._deluxe_active: bool = bool(ed0["pro_installed"] and ed0["edition"] != "standard")
        self.mix_completed_seq: int = 0
        self._active_mix_meta: Optional[dict] = None
        self.last_completed_mix: Optional[dict] = None
        self.vocal_volume = 1.0
        self.master_volume = 1.0
        self.spatial_enabled = False
        self.spatial_layout: str = "auto"
        self._detected_spatial_mode: str = "headphones"
        self._detected_output_channels: int = 2
        self._detected_spatial_reason: str = "2-channel stereo output"
        self._binaural_delay_buf = np.zeros((16, 2), dtype=np.float32)
        self.bass_energy: float = 0.0
        self.audio_quality: str = "high"
        self.source_quality: str = "high"
        self.eq_preset = "Flat"
        self.eq_gains = [0.0, 0.0, 0.0]  # legacy 3-band fallback
        self.eq_10_gains = [0.0] * 10
        self.eq_preamp = 0.0
        self._eq_auto_trim_db = 0.0
        self._vg = 1.0
        self._mv = 1.0
        self._eq_sos: Optional[np.ndarray] = None
        self._eq_zi: Optional[np.ndarray] = None
        self._mix_hpf_state = np.zeros(2, dtype=np.float32)
        self._mix_lpf_state = np.zeros(2, dtype=np.float32)
        self._mix_is_filter_style = False
        self._wsola_drums = _WsolaKeyLock()
        self._wsola_other = _WsolaKeyLock()

        self.output_device_id: Optional[int] = None
        self.stream_samplerate: int = SAMPLE_RATE
        self._resamp_frac: float = 0.0
        self._resamp_prev: Optional[np.ndarray] = None
        self._hotplug_lock = threading.Lock()
        self._user_pinned_device: bool = False
        self._known_winmm_devs: tuple[str, ...] = self._winmm_output_names()
        self.output_device_name: str = self._resolve_device_name(None)
        self._cleanup_event = threading.Event()
        threading.Thread(target=self._cleanup_worker, daemon=True, name="EngineCleanupWorker").start()
        self.stream, self.output_device_id, self.stream_samplerate, self.output_device_name = (
            self._open_stream_with_fallback(None)
        )
        self._refresh_detected_spatial_profile()

    @staticmethod
    def _winmm_output_names() -> tuple[str, ...]:
        if sys.platform != "win32":
            return ()
        try:
            import ctypes
            import ctypes.wintypes as wt

            class _WAVEOUTCAPSW(ctypes.Structure):
                _fields_ = [
                    ("wMid", wt.WORD),
                    ("wPid", wt.WORD),
                    ("vDriverVersion", wt.UINT),
                    ("szPname", wt.WCHAR * 32),
                    ("dwFormats", wt.DWORD),
                    ("wChannels", wt.WORD),
                    ("wReserved1", wt.WORD),
                    ("dwSupport", wt.DWORD),
                ]

            winmm = ctypes.windll.winmm
            n = winmm.waveOutGetNumDevs()
            names: list[str] = []
            for i in range(n):
                caps = _WAVEOUTCAPSW()
                if winmm.waveOutGetDevCapsW(i, ctypes.byref(caps), ctypes.sizeof(caps)) == 0:
                    names.append(str(caps.szPname).strip())
            return tuple(sorted(names))
        except Exception:
            return ()

    def refresh_hotplug_devices(self, force: bool = False) -> bool:
        """Detect newly plugged/unplugged Windows audio devices (e.g. Bluetooth/USB headphones) and refresh PortAudio."""
        if not self._hotplug_lock.acquire(blocking=False):
            return False
        try:
            live = self._winmm_output_names()
            if not force and (not live or live == self._known_winmm_devs):
                return False
            prev = self._known_winmm_devs
            self._known_winmm_devs = live
            old_stream = None
            with self.lock:
                old_stream = self.stream
                self.stream = None
            if old_stream is not None:
                try:
                    old_stream.stop()
                    old_stream.close()
                except Exception:
                    pass
            try:
                sd._terminate()
                sd._initialize()
            except Exception as exc:
                log(f"PortAudio reinit warning: {exc}")

            target_id: Optional[int] = None
            added = set(live) - set(prev)
            if self._user_pinned_device and not added and self.output_device_name:
                want = self.output_device_name.strip().lower()
                for idx, dev in enumerate(sd.query_devices()):
                    if dev.get("max_output_channels", 0) >= 2 and str(dev.get("name", "")).strip().lower() == want:
                        target_id = idx
                        break

            new_stream, actual_id, actual_sr, resolved_name = self._open_stream_with_fallback(target_id)
            with self.lock:
                self.stream = new_stream
                self.output_device_id = actual_id
                self.stream_samplerate = actual_sr
                self.output_device_name = resolved_name
                self._resamp_frac = 0.0
                self._resamp_prev = None
            self._refresh_detected_spatial_profile()
            log(f"Audio hot-plug refreshed -> {resolved_name} (id={actual_id}, {actual_sr} Hz, auto_spatial={self._detected_spatial_mode})")
            return True
        except Exception as exc:
            log(f"Audio hot-plug refresh failed: {exc}")
            return False
        finally:
            self._hotplug_lock.release()

    @staticmethod
    def _detect_spatial_profile(device_id: Optional[int], fallback_name: str = "") -> tuple[str, int, str]:
        try:
            devices = sd.query_devices()
            dev_info = None
            if device_id is not None and 0 <= device_id < len(devices):
                dev_info = devices[device_id]
            else:
                def_out = sd.default.device[1]
                if def_out is not None and 0 <= def_out < len(devices):
                    dev_info = devices[def_out]
            if dev_info is not None:
                name = str(dev_info.get("name", fallback_name)).strip()
                max_ch = int(dev_info.get("max_output_channels", 2) or 2)
            else:
                name = fallback_name
                max_ch = 2
            low = name.lower()
            if any(k in low for k in _HEADPHONE_KEYWORDS):
                return "headphones", max_ch, f"Headphones detected ({name or '2ch'})"
            if max_ch >= 8:
                return "7.1", max_ch, f"{max_ch}-channel surround output detected"
            if max_ch >= 6:
                return "5.1", max_ch, f"{max_ch}-channel surround output detected"
            return "laptop", max(2, max_ch), f"Laptop / Speakers detected ({name or '2ch'})"
        except Exception:
            return "headphones", 2, "Default 2-channel binaural stage"

    def _refresh_detected_spatial_profile(self) -> None:
        mode, ch, reason = self._detect_spatial_profile(self.output_device_id, self.output_device_name)
        with self.lock:
            self._detected_spatial_mode = mode
            self._detected_output_channels = ch
            self._detected_spatial_reason = reason

    def _effective_spatial_mode_locked(self) -> str:
        if self.spatial_layout == "auto":
            return self._detected_spatial_mode
        if self.spatial_layout in SPATIAL_LAYOUT_PROFILES:
            return self.spatial_layout
        return self._detected_spatial_mode

    def _cleanup_worker(self) -> None:
        while True:
            triggered = self._cleanup_event.wait(timeout=2.5)
            if triggered:
                self._cleanup_event.clear()
                time.sleep(0.25)
                self._evict_others()
            self.refresh_hotplug_devices()

    @staticmethod
    def _resolve_device_name(device_id: Optional[int]) -> str:
        try:
            if device_id is None:
                default_out = sd.default.device[1]
                if default_out is not None and default_out >= 0:
                    return str(sd.query_devices(default_out)["name"])
                return "System Default"
            return str(sd.query_devices(device_id)["name"])
        except Exception:
            return "System Default"

    @staticmethod
    def _resolve_output_api(device_id: Optional[int]) -> str:
        try:
            dev_id = device_id
            if dev_id is None:
                default_out = sd.default.device[1]
                if default_out is not None and default_out >= 0:
                    dev_id = default_out
            if dev_id is not None:
                return str(sd.query_hostapis(sd.query_devices(dev_id)["hostapi"])["name"])
        except Exception:
            pass
        return "System Audio"

    def _try_open_stream(self, device_id: Optional[int], samplerate: int) -> sd.OutputStream:
        want_ch = 2
        try:
            devices = sd.query_devices()
            d_info = devices[device_id] if (device_id is not None and 0 <= device_id < len(devices)) else sd.query_devices(kind="output")
            max_ch = int(d_info.get("max_output_channels", 2) or 2)
            if max_ch >= 8:
                want_ch = 8
            elif max_ch >= 6:
                want_ch = 6
        except Exception:
            want_ch = 2
        for ch_try in ([want_ch, 6, 2] if want_ch == 8 else ([6, 2] if want_ch == 6 else [2])):
            try:
                s = sd.OutputStream(
                    samplerate=samplerate,
                    channels=ch_try,
                    blocksize=BLOCK_SIZE,
                    dtype="float32",
                    device=device_id,
                    latency="high",
                    callback=self._callback,
                )
                s.start()
                self.stream_channels = ch_try
                return s
            except Exception:
                if ch_try == 2:
                    raise
        raise RuntimeError("Failed to open output stream")

    def _open_stream_with_fallback(
        self, requested_id: Optional[int]
    ) -> tuple[sd.OutputStream, Optional[int], int, str]:
        devices = sd.query_devices()
        candidates: list[Optional[int]] = [requested_id]
        target_name = ""
        if requested_id is not None and 0 <= requested_id < len(devices):
            target_name = str(devices[requested_id].get("name", "")).strip()
            # Append alternate HostAPIs (DirectSound / MME / WASAPI) sharing the exact same device name
            for idx, dev in enumerate(devices):
                if idx == requested_id or dev.get("max_output_channels", 0) < 2:
                    continue
                if str(dev.get("name", "")).strip().lower() == target_name.lower():
                    candidates.append(idx)

        last_err: Optional[Exception] = None
        for cid in candidates:
            dev_info = None
            if cid is not None and 0 <= cid < len(devices):
                dev_info = devices[cid]
            elif cid is None:
                def_out = sd.default.device[1]
                if def_out is not None and 0 <= def_out < len(devices):
                    dev_info = devices[def_out]
            native_sr = int(round(float(dev_info.get("default_samplerate", SAMPLE_RATE)))) if dev_info else SAMPLE_RATE
            rates = list(dict.fromkeys([SAMPLE_RATE, native_sr, 48000, 44100]))
            for sr in rates:
                if sr <= 0:
                    continue
                try:
                    stream = self._try_open_stream(cid, sr)
                    resolved_name = self._resolve_device_name(cid)
                    return stream, cid, sr, resolved_name
                except Exception as exc:
                    last_err = exc
        raise last_err if last_err else RuntimeError("No usable audio output stream")

    def list_outputs(self) -> list[dict]:
        self.refresh_hotplug_devices()
        devices = sd.query_devices()
        hostapis = sd.query_hostapis()
        default_out = sd.default.device[1]
        # Prefer WASAPI on Windows (cleanest names, lowest latency) or CoreAudio on macOS
        preferred_api = None
        for idx, api in enumerate(hostapis):
            name = api.get("name", "").lower()
            if "wasapi" in name or "core audio" in name:
                preferred_api = idx
                break

        seen_names: set[str] = set()
        result: list[dict] = []
        active_id = self.output_device_id if self.output_device_id is not None else default_out
        active_name_norm = self.output_device_name.strip().lower()

        # First pass: preferred host API
        for idx, dev in enumerate(devices):
            if dev.get("max_output_channels", 0) < 2:
                continue
            if preferred_api is not None and dev.get("hostapi") != preferred_api:
                continue
            name = str(dev.get("name", f"Output {idx}")).strip()
            if name in seen_names:
                continue
            seen_names.add(name)
            result.append({
                "id": idx,
                "name": name,
                "is_active": idx == active_id or (active_name_norm != "" and name.lower() == active_name_norm),
            })

        # Fallback if preferred API yielded nothing
        if not result:
            for idx, dev in enumerate(devices):
                if dev.get("max_output_channels", 0) < 2:
                    continue
                name = str(dev.get("name", f"Output {idx}")).strip()
                if name in seen_names:
                    continue
                seen_names.add(name)
                result.append({
                    "id": idx,
                    "name": name,
                    "is_active": idx == active_id or (active_name_norm != "" and name.lower() == active_name_norm),
                })
        return result

    def set_output_device(self, device_id: Optional[int]) -> str:
        self._user_pinned_device = device_id is not None
        # Open stream OUTSIDE self.lock to prevent PortAudio callback/lock deadlock!
        new_stream, actual_id, actual_sr, resolved_name = self._open_stream_with_fallback(device_id)
        with self.lock:
            old_stream = self.stream
            self.stream = new_stream
            self.output_device_id = actual_id
            self.stream_samplerate = actual_sr
            self.output_device_name = resolved_name
            self._resamp_frac = 0.0
            self._resamp_prev = None
        if old_stream is not None:
            try:
                old_stream.stop()
                old_stream.close()
            except Exception:
                pass
        self._refresh_detected_spatial_profile()
        log(f"Audio output switched to: {resolved_name} (id={actual_id}, {actual_sr} Hz, auto_spatial={self._detected_spatial_mode})")
        return resolved_name

    def shutdown(self) -> None:
        log("Shutting down audio engine cleanly...")
        with self.lock:
            self.is_playing = False
            try:
                self.stream.stop()
                self.stream.close()
            except Exception:
                pass
            self.tracks.clear()
            self.deck_a = None
            self.deck_b = None
        try:
            self.io_pool.shutdown(wait=False, cancel_futures=True)
            self.analysis_pool.shutdown(wait=False, cancel_futures=True)
            self.gpu_pool.shutdown(wait=False, cancel_futures=True)
        except Exception:
            pass
        if str(self.sep.device) == "cuda":
            try:
                torch.cuda.empty_cache()
            except Exception:
                pass
        gc.collect()

    # ---- preparation ---------------------------------------------------- #
    def prepare(
        self,
        track_id: str,
        video_id: str,
        source: str,
        title: str,
        artist: str,
        album_art: str = "",
        album_name: str = "",
    ) -> Track:
        clean_vid = (video_id or "").strip()
        if not clean_vid and "_" in (track_id or ""):
            cand = track_id.rsplit("_", 1)[0]
            if re.fullmatch(r"[A-Za-z0-9_-]{6,20}", cand):
                clean_vid = cand
        clean_art = (album_art or "").strip()
        if not clean_art and re.fullmatch(r"[A-Za-z0-9_-]{11}", clean_vid):
            clean_art = f"https://i.ytimg.com/vi/{clean_vid}/hqdefault.jpg"
        with self.lock:
            t = self.tracks.get(track_id)
            if t is not None and t.error is None:
                if clean_vid and not t.video_id:
                    t.video_id = clean_vid
                if clean_art and not t.album_art:
                    t.album_art = clean_art
                if album_name and not t.album_name:
                    t.album_name = album_name
                if title and not t.title:
                    t.title = title
                if artist and not t.artist:
                    t.artist = artist
                return t
            t = Track(
                track_id=track_id,
                video_id=clean_vid,
                title=title,
                artist=artist,
                album_art=clean_art,
                album_name=album_name or "",
            )
            self.tracks[track_id] = t
        self.io_pool.submit(self._load, t, clean_vid or video_id, source)
        return t

    def _load(self, t: Track, video_id: str, source: str) -> None:
        try:
            t0 = time.time()
            with self.lock:
                quality = self.audio_quality
            path = fetch_audio(video_id, source, audio_quality=quality)
            try:
                mix = decode(path)
            except Exception:
                # Cached file may be corrupt/truncated; wipe and retry cleanly once via yt-dlp/direct
                path = fetch_audio(video_id, source, force_refresh=True, audio_quality=quality)
                mix = decode(path)
            n = len(mix)
            dur_sec = n / SAMPLE_RATE
            ext_fmt = {
                ".webm": "Opus / WebM",
                ".opus": "Opus",
                ".m4a": "AAC / M4A",
                ".mp4": "AAC / MP4",
                ".mp3": "MP3",
                ".wav": "PCM / WAV",
                ".flac": "FLAC",
            }.get(path.suffix.lower(), "Opus / WebM")
            fallback_kbps = {"low": 64, "medium": 128, "high": 160}.get(quality, 160)
            src_kbps = fallback_kbps
            try:
                if dur_sec > 1.0 and path.exists():
                    est = int(round((path.stat().st_size * 8.0) / (dur_sec * 1000.0)))
                    if 16 <= est <= 1500:
                        src_kbps = est
            except Exception:
                pass
            lufs_val: Optional[float] = None
            try:
                if n >= 64:
                    sub = mix[::64]
                    rms = float(np.sqrt(np.mean(sub * sub) + 1e-12))
                    if rms > 1e-7:
                        lufs_val = round(max(-70.0, min(0.0, 20.0 * float(np.log10(rms)) - 0.691)), 1)
            except Exception:
                lufs_val = None
            with self.lock:
                if t.evicted:
                    return
                t.mix = mix
                t.duration_sec = dur_sec
                t.intro_cue = 0
                t.outro_cue = max(0, n - 24 * SAMPLE_RATE)
                t.source_quality = quality
                t.source_format = ext_fmt
                t.source_bitrate_kbps = src_kbps
                t.loudness_lufs = lufs_val
                t.playable = True
                if self.deck_a is None or self.deck_a is t:
                    self.source_quality = quality
                should_sep = self._should_separate_locked(t)
                if should_sep:
                    t.sep_submitted = True
            log(f"PLAYABLE in {time.time() - t0:.1f}s: {t.title} ({t.duration_sec:.0f}s)")
            if should_sep:
                self.gpu_pool.submit(self._separate, t)
            self.analysis_pool.submit(self._beats, t)
        except Exception as exc:
            with self.lock:
                t.error = str(exc)[:300]
            log(f"error loading {t.title}: {exc}")

    def _separate(self, t: Track) -> None:
        if t.evicted:
            return
        ed = _get_edition_info()
        with self.lock:
            use_smart_dj = bool(self.smart_dj_enabled and ed["pro_installed"] and ed["edition"] != "standard")

        if not use_smart_dj:
            try:
                t0 = time.time()
                stems = self.sep._separate_dsp_fallback(t.mix)
                with self.lock:
                    if t.evicted:
                        return
                    t.stems = stems
                    t.stems_ready = True
                log(f"4 STEMS (Default DJ DSP) in {time.time() - t0:.2f}s: {t.title}")
            except Exception as exc:
                log(f"DSP separation failed for {t.title}: {exc}")
            self._refine_cues_with_stems(t, retrack_beats=False)
            return

        try:
            t0 = time.time()
            with _gpu_ai_lock:
                stems = self.sep.separate(t.mix)
            with self.lock:
                if t.evicted:
                    return
                t.stems = stems
                t.stems_ready = True
            log(f"4 STEMS in {time.time() - t0:.1f}s ({self.sep.device_label}): {t.title}")
        except Exception as exc:
            log(f"separation failed for {t.title}: {exc}")

        # Run CUE-DETR phrase boundary detection on the same GPU worker queue (skip if unavailable)
        if not t.evicted and not self.cue_detr._unavailable:
            try:
                t1 = time.time()
                with _gpu_ai_lock:
                    cues = self.cue_detr.detect_cues(t.mix)
                with self.lock:
                    t.cues_sec = cues
                if cues:
                    log(f"CUE-DETR found {len(cues)} phrase cues in {time.time() - t1:.1f}s: {cues}")
            except Exception as exc:
                log(f"CUE-DETR disabled (using stem fallback): {exc}")

        self._refine_cues_with_stems(t, retrack_beats=True)
        if use_smart_dj:
            with self.lock:
                pending_sep = any(
                    x is not t and x.playable and x.sep_submitted and not x.stems_ready and not x.evicted and x.error is None
                    for x in self.tracks.values()
                )
            if not pending_sep:
                self.sep.unload()
            else:
                _trim_process_memory()
        else:
            _trim_process_memory()

    def _refine_cues_with_stems(self, t: Track, retrack_beats: bool = True) -> None:
        """
        Combines CUE-DETR DJ phrase boundaries + Beat grid + Demucs 4-Stem vocal/body energy:
        1. If CUE-DETR found phrase boundaries in the intro (0..22s) / outro (dur-42s..dur-14s),
           pick the phrase cue with the cleanest stem transition (lowest vocal clash on outro,
           strong beat entry on intro), snapped directly onto the beat grid!
        2. Fallback to pure stem-energy + beat grid if CUE-DETR found no cue in that window.
        """
        dur = t.duration_sec
        if dur < 40.0:
            return
        try:
            stems = t.stems
            beats = t.beats
            cues = t.cues_sec
            hop = SAMPLE_RATE // 4
            v_rms = b_rms = None
            v_peak = b_peak = 1.0

            if stems is not None:
                vocals = stems["vocals"]
                drums = stems["drums"]
                body = drums + stems["bass"] + stems["other"]
                n_frames = len(vocals) // hop
                if n_frames >= 30:
                    v_rms = np.array([np.sqrt(np.mean(vocals[i * hop:(i + 1) * hop] ** 2)) for i in range(n_frames)])
                    b_rms = np.array([np.sqrt(np.mean(body[i * hop:(i + 1) * hop] ** 2)) for i in range(n_frames)])
                    v_peak = float(np.max(v_rms)) + 1e-6
                    b_peak = float(np.max(b_rms)) + 1e-6
                # Re-track beat grid cleanly on isolated Demucs drums for kick-accurate phase lock
                if retrack_beats and float(np.max(np.abs(drums))) > 1e-3:
                    d_bpm, d_beats = analyze_beats(drums)
                    if d_bpm > 45.0 and len(d_beats) >= 8:
                        bpm, beats = d_bpm, d_beats
                        with self.lock:
                            t.bpm = bpm
                            t.beats = beats

            used_detr = False

            # --- INTRO CUE --- (Range: 0s .. min(60s, 35% of track), tighten to first musical onset so entries don't lag)
            intro_candidates = [c for c in cues if 0.0 <= c <= min(60.0, dur * 0.35)]
            if intro_candidates:
                chosen_intro = intro_candidates[0]
                if b_rms is not None:
                    for c in intro_candidates:
                        f = min(len(b_rms) - 1, int(c * 4))
                        if float(np.mean(b_rms[f:min(len(b_rms), f + 6)])) / b_peak >= 0.07:
                            chosen_intro = c
                            break
                intro_sec = snap_to_beat(chosen_intro, beats)
                used_detr = True
            elif b_rms is not None:
                intro_f = 0
                for i in range(min(48, len(b_rms))):
                    if b_rms[i] / b_peak >= 0.07 or (v_rms is not None and v_rms[i] / v_peak >= 0.07):
                        intro_f = i
                        break
                intro_sec = snap_to_beat(intro_f * 0.25, beats)
            else:
                intro_sec = float(t.intro_cue) / SAMPLE_RATE

            # --- OUTRO CUE --- (Range: 18s .. 60s before track end)
            out_min = max(18.0, dur - 60.0)
            out_max = max(out_min + 2.0, dur - 18.0)
            outro_candidates = [c for c in cues if out_min <= c <= out_max]
            if outro_candidates:
                best_c = outro_candidates[0]
                best_score = 1e9
                for c in outro_candidates:
                    # Prefer phrase boundaries ~24-30s before end, and with lower vocal energy
                    dist_penalty = abs((dur - c) - 26.0) * 0.03
                    v_pen = 0.0
                    if v_rms is not None:
                        f = min(len(v_rms) - 1, int(c * 4))
                        v_pen = float(np.mean(v_rms[f:min(len(v_rms), f + 16)])) / v_peak
                    sc = v_pen + dist_penalty
                    if sc < best_score:
                        best_score = sc
                        best_c = c
                outro_sec = snap_to_beat(best_c, beats)
                used_detr = True
            elif v_rms is not None and b_rms is not None:
                n_f = len(v_rms)
                start_f = max(0, n_f - int(60 * 4))
                end_f = max(start_f + 1, n_f - int(18 * 4))
                best_f = max(0, n_f - int(24 * 4))
                best_score = 1e9
                for f in range(start_f, end_f):
                    v_win = float(np.mean(v_rms[f:min(n_f, f + 12)])) / v_peak
                    b_win = float(np.mean(b_rms[f:min(n_f, f + 12)])) / b_peak
                    sc = v_win * 2.0 - min(b_win, 0.5) * 0.4
                    if sc < best_score:
                        best_score = sc
                        best_f = f
                outro_sec = snap_to_beat(best_f * 0.25, beats)
            else:
                outro_sec = float(t.outro_cue) / SAMPLE_RATE

            with self.lock:
                t.intro_cue = int(max(0.0, intro_sec) * SAMPLE_RATE)
                t.outro_cue = int(max(0.0, min(dur - 8.0, outro_sec)) * SAMPLE_RATE)
                t.cue_source = "CUE-DETR + 4-Stem" if used_detr else "4-Stem Energy"
            log(f"[{t.cue_source}] {t.title}: intro={t.intro_cue/SAMPLE_RATE:.1f}s, outro={t.outro_cue/SAMPLE_RATE:.1f}s/{dur:.0f}s")
        except Exception as exc:
            log(f"cue refinement failed: {exc}")

    def _beats(self, t: Track) -> None:
        try:
            bpm, beats = analyze_beats(t.mix)
            key_idx, energy, valence = _estimate_audio_profile(t.mix)
            dur = t.duration_sec
            intro = float(beats[beats >= 1.0][0]) if np.any(beats >= 1.0) else 0.0
            target = max(0.0, dur - 24.0)
            outro = float(beats[beats >= target][0]) if np.any(beats >= target) else target
            with self.lock:
                t.bpm = bpm
                t.beats = beats
                t.key_idx = key_idx
                t.energy = energy
                t.valence = valence
                if t.cue_source == "beat":
                    t.intro_cue = int(min(intro, 8.0) * SAMPLE_RATE)
                    t.outro_cue = int(outro * SAMPLE_RATE)
        except Exception as exc:
            log(f"beat analysis failed for {t.title}: {exc}")

    def _stem_keep_ids_locked(self) -> set[str]:
        keep = {x.track_id for x in (self.deck_a, self.deck_b) if x is not None}
        if self.next_id:
            keep.add(self.next_id)
        for tid in self.preload_ids[:2]:
            if tid:
                keep.add(tid)
        return keep

    def _should_separate_locked(self, t: Track) -> bool:
        if len(self.preload_ids) < 2:
            return True
        return t.track_id in self._stem_keep_ids_locked()

    def ensure_active_stems(self) -> None:
        to_submit: list[Track] = []
        with self.lock:
            for tid in self._stem_keep_ids_locked():
                t = self.tracks.get(tid)
                if t is not None and t.playable and not t.stems_ready and not t.sep_submitted and not t.evicted and t.error is None:
                    t.sep_submitted = True
                    to_submit.append(t)
        for t in to_submit:
            self.gpu_pool.submit(self._separate, t)

    # ---- control --------------------------------------------------------- #
    def _evict_others(self) -> None:
        evicted: list[Track] = []
        trimmed_stems: list[dict] = []
        with self.lock:
            keep = {x.track_id for x in (self.deck_a, self.deck_b) if x is not None}
            if self.next_id:
                keep.add(self.next_id)
            for tid in self.preload_ids[:4]:
                if tid:
                    keep.add(tid)
            stem_keep = self._stem_keep_ids_locked()
            for tid in list(self.tracks):
                t = self.tracks[tid]
                if tid not in keep and (t.playable or t.error):
                    t.evicted = True
                    evicted.append(self.tracks.pop(tid))
                elif tid in keep and tid not in stem_keep and t.stems is not None:
                    trimmed_stems.append(t.stems)
                    t.stems = None
                    t.stems_ready = False
                    t.stem_blend = 0.0
                    t.sep_submitted = False
        had_freed = bool(evicted or trimmed_stems)
        for t in evicted:
            t.mix = EMPTY
            t.stems = None
        trimmed_stems.clear()
        if had_freed:
            _trim_process_memory()

    def _rebuild_eq_locked(self) -> None:
        sections = []
        for idx, (fc, db) in enumerate(zip(EQ_10_CENTER_HZ, self.eq_10_gains)):
            if abs(db) <= 0.05:
                continue
            if idx == 0:
                sections.append(_low_shelf_biquad_sos(48.0, db))
            elif idx == 9:
                sections.append(_high_shelf_biquad_sos(12000.0, db))
            else:
                sections.append(_peaking_biquad_sos(fc, db, q=1.05))
        max_boost = max(0.0, max(self.eq_10_gains))
        self._eq_auto_trim_db = -0.52 * max_boost if max_boost > 0.2 else 0.0
        if not sections:
            self._eq_sos = None
            self._eq_zi = None
            return
        sos = np.vstack(sections)
        if self._eq_sos is None or self._eq_sos.shape[0] != sos.shape[0] or self._eq_zi is None:
            zi1 = sosfilt_zi(sos)  # shape (n_sec, 2)
            self._eq_zi = np.repeat(zi1[:, :, None], 2, axis=2) * 0.0
        self._eq_sos = sos

    @staticmethod
    def _compute_downbeat_aligned_pos_b(a: Track, b: Track, pos_a: int, fallback_cue: int) -> float:
        """
        Aligns Deck B's entry point onto Deck B's beat/4-beat downbeat grid matching Deck A's
        exact current bar position & fractional beat phase, then micro-snaps (+-70ms) against
        isolated drum stems so kick transients align sample-tight.
        """
        beats_a = a.beats
        beats_b = b.beats
        if beats_a is None or len(beats_a) < 4 or beats_b is None or len(beats_b) < 4:
            return float(max(0, min(fallback_cue, max(0, b.num_samples - SAMPLE_RATE * 2))))

        t_a = float(pos_a) / SAMPLE_RATE
        idx_a = int(np.searchsorted(beats_a, t_a, side="right")) - 1
        idx_a = max(0, min(idx_a, len(beats_a) - 2))
        b0_a = float(beats_a[idx_a])
        b1_a = float(beats_a[idx_a + 1])
        ibi_a = max(0.25, min(1.25, b1_a - b0_a))
        frac_a = max(0.0, min(0.999, (t_a - b0_a) / ibi_a))
        bar_slot_a = idx_a % 4

        target_b_sec = float(fallback_cue) / SAMPLE_RATE
        idx_b = int(np.searchsorted(beats_b, target_b_sec, side="left"))
        idx_b = max(0, min(idx_b, len(beats_b) - 2))
        shift = (bar_slot_a - (idx_b % 4)) % 4
        if idx_b + shift < len(beats_b) - 1:
            idx_b += shift
        b0_b = float(beats_b[idx_b])
        b1_b = float(beats_b[min(idx_b + 1, len(beats_b) - 1)])
        ibi_b = max(0.25, min(1.25, b1_b - b0_b))
        aligned_sample = int((b0_b + frac_a * ibi_b) * SAMPLE_RATE)

        # Micro-phase transient lock (+-70ms) using isolated drum stems when both are ready
        if a.stems_ready and b.stems_ready and a.stems is not None and b.stems is not None:
            try:
                win = int(SAMPLE_RATE * 2.0)
                max_lag = int(SAMPLE_RATE * 0.070)
                da = a.stems["drums"]
                db = b.stems["drums"]
                if pos_a + win < len(da) and aligned_sample - max_lag >= 0 and aligned_sample + win + max_lag < len(db):
                    env_a = np.mean(np.abs(da[pos_a:pos_a + win]), axis=1)[::32]
                    env_b = np.mean(np.abs(db[aligned_sample - max_lag:aligned_sample + win + max_lag]), axis=1)[::32]
                    lag_steps = (2 * max_lag) // 32
                    if len(env_b) > len(env_a) + lag_steps:
                        best_k = lag_steps // 2
                        best_score = -1.0
                        for k_step in range(lag_steps + 1):
                            sc = float(np.dot(env_a, env_b[k_step:k_step + len(env_a)]))
                            if sc > best_score:
                                best_score = sc
                                best_k = k_step
                        delta_samples = best_k * 32 - max_lag
                        aligned_sample += delta_samples
            except Exception:
                pass

        return float(max(0, min(aligned_sample, max(0, b.num_samples - SAMPLE_RATE * 2))))

    def _start_mix_locked(self, a: Track, b: Track, duration_sec: float, fallback_cue: int) -> None:
        folded_ratio = _normalized_bpm_ratio(a.bpm, b.bpm)
        can_beatmatch = (a.bpm > 50 and b.bpm > 50 and 0.88 <= folded_ratio <= 1.13)
        self.deck_b = b
        self.next_id = b.track_id
        self.mixing = True
        self.mix_progress = 0
        self.mix_rate_b = folded_ratio if can_beatmatch else 1.0
        self._mix_is_filter_style = not can_beatmatch
        self._mix_hpf_state.fill(0.0)
        self._mix_lpf_state.fill(0.0)
        self._wsola_drums.reset()
        self._wsola_other.reset()
        self.pos_b = self._compute_downbeat_aligned_pos_b(a, b, self.pos_a, fallback_cue)
        remaining_a = max(1, a.num_samples - self.pos_a)
        remaining_b = max(1, int(max(1.0, b.num_samples - self.pos_b)))
        self.mix_len = int(min(max(1.5, duration_sec) * SAMPLE_RATE, remaining_a, remaining_b))
        is_smart_dj = bool(self.smart_dj_enabled and self._deluxe_active)
        bpm_a = round(float(a.bpm), 2)
        bpm_b = round(float(b.bpm), 2)
        bpm_diff = round(abs(bpm_a - bpm_b), 2)
        if a.key_idx >= 0 and b.key_idx >= 0:
            raw_kd = abs(a.key_idx - b.key_idx) % 12
            key_diff = int(min(raw_kd, 12 - raw_kd))
        else:
            key_diff = 0
        out_sec = round(float(self.pos_a) / SAMPLE_RATE, 2)
        in_sec = round(float(self.pos_b) / SAMPLE_RATE, 2)
        out_beat = int(np.searchsorted(a.beats, out_sec)) if a.beats is not None and len(a.beats) > 0 else 0
        in_beat = int(np.searchsorted(b.beats, in_sec)) if b.beats is not None and len(b.beats) > 0 else 0
        crossfade_sec = round(self.mix_len / SAMPLE_RATE, 2)
        self._active_mix_meta = {
            "from_id": a.track_id,
            "from_title": a.title,
            "to_id": b.track_id,
            "to_title": b.title,
            "bpm_a": bpm_a,
            "bpm_b": bpm_b,
            "bpm_diff": bpm_diff,
            "key_diff": key_diff,
            "energy_a": round(float(a.energy), 4),
            "energy_b": round(float(b.energy), 4),
            "out_sec": out_sec,
            "out_beat": out_beat,
            "in_sec": in_sec,
            "in_beat": in_beat,
            "crossfade_sec": crossfade_sec,
            "dj_mode": "smart" if is_smart_dj else "default",
            "style": "filter" if self._mix_is_filter_style else "blend",
            "duration_sec": crossfade_sec,
        }

    def play(self, track_id: str, next_id: Optional[str]) -> None:
        with self.lock:
            t = self.tracks.get(track_id)
            if t is None or not t.playable:
                raise ValueError("track not playable yet")
            self.deck_a, self.pos_a = t, 0
            self.deck_b, self.next_id = None, next_id
            self.ended_id = None
            self._eof_wait_since = 0.0
            self.mixing, self.mix_progress = False, 0
            self._wsola_drums.reset()
            self._wsola_other.reset()
            self._active_mix_meta = None
            self.source_quality = t.source_quality
            self.is_playing = True
        self._cleanup_event.set()

    def force_transition(self, track_id: str, duration_sec: float = 6.0) -> None:
        """
        Smoothly transitions from the currently playing track into [track_id]
        even if the current track has not reached its outro cue yet.
        """
        with self.lock:
            t = self.tracks.get(track_id)
            if t is None or not t.playable:
                raise ValueError("track not playable yet")
            a = self.deck_a
            sing_active = self.vocal_volume < 0.98
            if sing_active or a is None or not a.playable or not self.is_playing or a.track_id == track_id:
                self.deck_a, self.pos_a = t, 0
                self.deck_b, self.next_id = None, None
                self.ended_id = None
                self._eof_wait_since = 0.0
                self.mixing, self.mix_progress, self.mix_rate_b = False, 0, 1.0
                self._wsola_drums.reset()
                self._wsola_other.reset()
                self._active_mix_meta = None
                self.source_quality = t.source_quality
                self.is_playing = True
                self._cleanup_event.set()
                return

            if self.mixing and self.deck_b is not None and self.deck_b.track_id == track_id:
                return

            self.ended_id = None
            self._eof_wait_since = 0.0
            fallback_cue = t.intro_cue if t.intro_cue < 8 * SAMPLE_RATE else 0
            self._start_mix_locked(a, t, duration_sec, fallback_cue)
            log(f"FORCED MIX ({self.mix_len / SAMPLE_RATE:.1f}s): {a.title} -> {t.title}")
        self._cleanup_event.set()

    def set_next(self, track_id: Optional[str]) -> None:
        with self.lock:
            if not track_id:
                if not self.mixing:
                    self.next_id = None
                    self.deck_b = None
                return
            if self.mixing or (self.deck_a and self.deck_a.track_id == track_id):
                return
            if self.deck_b and self.deck_b.track_id == track_id:
                self.next_id = track_id
                return
            self.next_id = track_id
            self.deck_b = self.tracks.get(track_id)

    # ---- audio ------------------------------------------------------------ #
    @staticmethod
    def _render(t: Track, pos: int, frames: int, vocal, bass, drums, other) -> np.ndarray:
        out = np.zeros((frames, 2), dtype=np.float32)
        end = min(pos + frames, t.num_samples)
        n = end - pos
        if n <= 0:
            return out
        body_gain = 0.5 * (drums + other)
        s = t.stems if t.stems_ready else None
        if s is not None:
            stems_seg = (
                (s["vocals"][pos:end] * vocal[:n] if isinstance(vocal, np.ndarray) else s["vocals"][pos:end] * vocal)
                + (s["bass"][pos:end] * bass[:n] if isinstance(bass, np.ndarray) else s["bass"][pos:end] * bass)
                + (s["drums"][pos:end] * drums[:n] if isinstance(drums, np.ndarray) else s["drums"][pos:end] * drums)
                + (s["other"][pos:end] * other[:n] if isinstance(other, np.ndarray) else s["other"][pos:end] * other)
            )
            if t.stem_blend < 0.999:
                mix_seg = t.mix[pos:end] * (body_gain[:n] if isinstance(body_gain, np.ndarray) else body_gain)
                start_b = t.stem_blend
                end_b = min(1.0, start_b + n / 3000.0)
                alpha = np.linspace(start_b, end_b, n, dtype=np.float32)[:, None]
                out[:n] = mix_seg * (1.0 - alpha) + stems_seg * alpha
                t.stem_blend = end_b
            else:
                out[:n] = stems_seg
        else:
            out[:n] = t.mix[pos:end] * (body_gain[:n] if isinstance(body_gain, np.ndarray) else body_gain)
        return out

    def _promote(self) -> None:
        # Zero-allocation promotion inside audio callback (cleanup runs asynchronously)
        old = self.deck_a
        was_mixing = self.mixing
        self.deck_a, self.pos_a = self.deck_b, int(round(self.pos_b)) if was_mixing else 0
        self.deck_b, self.next_id, self.pos_b = None, None, 0.0
        self.ended_id = None
        self._eof_wait_since = 0.0
        self.mixing, self.mix_progress, self.mix_rate_b = False, 0, 1.0
        self._wsola_drums.reset()
        self._wsola_other.reset()
        if was_mixing:
            self.mix_completed_seq += 1
            self.last_completed_mix = self._active_mix_meta
            self._active_mix_meta = None
        if self.deck_a is not None:
            self.source_quality = self.deck_a.source_quality
        else:
            self.is_playing = False
        if old is not None:
            self._cleanup_event.set()

    def _render_mix_segment(self, a: Track, b: Track, k: int, vg: float) -> np.ndarray:
        t_vec = np.clip((self.mix_progress + np.arange(k, dtype=np.float32)) / max(1, self.mix_len), 0.0, 1.0)[:, None]
        t_mid = float(t_vec[k // 2, 0]) if k > 0 else 1.0

        # Vocals: Deck A clears by 0.34, Deck B enters cleanly at 0.62 (never clash!)
        va = vg * 0.5 * (1.0 + np.cos(np.pi * np.clip(t_vec / 0.34, 0.0, 1.0)))
        vb = vg * 0.5 * (1.0 - np.cos(np.pi * np.clip((t_vec - 0.62) / 0.38, 0.0, 1.0)))

        if self._mix_is_filter_style:
            # DJ_FILTER mode (tempi >13% apart): Melody-Lead + crisp Downbeat Swap (no double-beat clash)
            u_swap = np.clip((t_vec - 0.46) / 0.08, 0.0, 1.0)
            ba = np.cos(u_swap * (np.pi * 0.5))
            bb = np.sin(u_swap * (np.pi * 0.5))
            drums_a = np.cos(u_swap * (np.pi * 0.5))
            drums_b = np.sin(u_swap * (np.pi * 0.5))
            other_a = np.cos(np.clip((t_vec - 0.44) / 0.48, 0.0, 1.0) * (np.pi * 0.5))
            other_b = np.sin(np.clip((t_vec - 0.12) / 0.48, 0.0, 1.0) * (np.pi * 0.5))
        else:
            # DJ_BLEND mode (Melody-Lead + Clean Downbeat Swap):
            # 1) [0.00..0.47]: Deck A keeps drums+bass alone while Deck B floats in ONLY melody (`other`) via Key Lock.
            # 2) [0.47..0.53]: Crisp single-beat swap from Deck A drums+bass to Deck B drums+bass at pure 1.0x!
            # 3) [0.53..1.00]: Deck A `other` fades out while Deck B vocals enter cleanly.
            u_swap = np.clip((t_vec - 0.47) / 0.06, 0.0, 1.0)
            ba = np.cos(u_swap * (np.pi * 0.5))
            bb = np.sin(u_swap * (np.pi * 0.5))
            drums_a = np.cos(u_swap * (np.pi * 0.5))
            drums_b = np.sin(u_swap * (np.pi * 0.5))
            other_a = np.cos(np.clip((t_vec - 0.46) / 0.46, 0.0, 1.0) * (np.pi * 0.5))
            other_b = np.sin(np.clip((t_vec - 0.12) / 0.48, 0.0, 1.0) * (np.pi * 0.5))

        # Stretch ONLY Deck B melody (`other`) during [0.00..0.40], then relax back to 1.0x by 0.47
        # BEFORE the crisp drums+bass swap at [0.47..0.53] so drums & bass always hit at native 1.0x!
        cur_rate = self.mix_rate_b + (1.0 - self.mix_rate_b) * min(1.0, max(0.0, (t_mid - 0.40) / 0.07))
        if k > 0 and float(t_vec[0, 0]) >= 0.47:
            cur_rate = 1.0

        mix_a = self._render(a, self.pos_a, k, va, ba, drums_a, other_a)
        # Apply DJ High-Pass sweep on outgoing mix_a during swap/exit to thin out clashing lows cleanly
        if t_mid > 0.35 and k > 0:
            hpf_strength = min(1.0, max(0.0, (t_mid - 0.35) / 0.25))
            alpha_lp = float(np.clip(0.015 + 0.115 * hpf_strength, 0.015, 0.14))
            st = self._mix_hpf_state
            one_m_a = 1.0 - alpha_lp
            zi = (one_m_a * st)[None, :].astype(np.float32, copy=False)
            lp_out, _ = lfilter(
                np.array([alpha_lp], dtype=np.float32),
                np.array([1.0, -one_m_a], dtype=np.float32),
                mix_a,
                axis=0,
                zi=zi,
            )
            self._mix_hpf_state = lp_out[-1].astype(np.float32, copy=True)
            mix_a = mix_a - lp_out.astype(np.float32, copy=False) * (0.92 * hpf_strength)

        sb = b.stems if b.stems_ready else None
        if sb is not None and abs(cur_rate - 1.0) > 0.004 and float(t_vec[-1, 0]) < 0.47 and k > 1:
            pos0 = int(self.pos_b)
            # Key Lock (WSOLA) ONLY on melodic `other` during Melody-Lead phase (drums_b==0, bb==0, vb==0).
            # Drums & bass NEVER pass through WSOLA and always enter at native 1.0x on the Downbeat Swap!
            other_kl = self._wsola_other.process(sb["other"], pos0, k, cur_rate)
            mix_b = other_kl * other_b
            self.pos_b += k * cur_rate
        else:
            mix_b = self._render(b, int(round(self.pos_b)), k, vb, bb, drums_b, other_b)
            self.pos_b += k

        # Warm incoming low-pass opening during DJ_FILTER entry (or non-stem fallback) so it never sounds like a flat fade
        if (self._mix_is_filter_style or sb is None) and t_mid < 0.55 and k > 0:
            open_frac = min(1.0, max(0.0, t_mid / 0.55))
            alpha_in = float(np.clip(0.03 + 0.87 * (open_frac ** 1.4), 0.03, 0.90))
            st_in = self._mix_lpf_state
            one_m_in = 1.0 - alpha_in
            zi_in = (one_m_in * st_in)[None, :].astype(np.float32, copy=False)
            mix_b_lp, _ = lfilter(
                np.array([alpha_in], dtype=np.float32),
                np.array([1.0, -one_m_in], dtype=np.float32),
                mix_b,
                axis=0,
                zi=zi_in,
            )
            mix_b = mix_b_lp.astype(np.float32, copy=False)
            self._mix_lpf_state = mix_b[-1].astype(np.float32, copy=True)

        self.pos_a += k
        self.mix_progress += k
        return mix_a + mix_b

    def _render_pcm_locked(self, frames: int) -> Optional[np.ndarray]:
        if frames <= 0:
            return np.zeros((0, 2), dtype=np.float32)
        a = self.deck_a
        if not self.is_playing or a is None or not a.playable:
            self.bass_energy *= 0.72
            return None
        if not self.mixing and self.next_id and self.next_id != a.track_id:
            if self.deck_b is None or self.deck_b.track_id != self.next_id:
                self.deck_b = self.tracks.get(self.next_id)
        b = self.deck_b
        b_ok = b is not None and b.playable and b.error is None

        self._vg += (self.vocal_volume - self._vg) * 0.2
        self._mv += (self.master_volume - self._mv) * 0.2
        vg = self._vg
        mv = self._mv

        # If Sing Mode is active (vocal_volume < 98%), disable AutoMix so the song isn't cut early
        sing_active = self.vocal_volume < 0.98

        if (self.automix_enabled and not sing_active and not self.mixing and b_ok
                and self.pos_a >= a.outro_cue and a.num_samples - self.pos_a > SAMPLE_RATE * 4):
            if self.automix_mode == "dynamic":
                if a.bpm > 50 and b.bpm > 50:
                    bpm_ratio = _normalized_bpm_ratio(a.bpm, b.bpm)
                    if 0.88 <= bpm_ratio <= 1.13:
                        mix_dur = 14.0 if b.stems_ready else 9.0
                    else:
                        mix_dur = 5.5
                else:
                    mix_dur = 7.5
            else:
                mix_dur = float(self.automix_duration_sec) if self.automix_duration_sec >= 2.0 else 12.0
            self._start_mix_locked(a, b, mix_dur, b.intro_cue)

        if self.mixing and b_ok:
            rem_mix = max(0, self.mix_len - self.mix_progress)
            k = min(frames, rem_mix)
            if k > 0:
                head = self._render_mix_segment(a, b, k, vg)
            else:
                head = np.zeros((0, 2), dtype=np.float32)

            if self.mix_progress >= self.mix_len or self.pos_a >= a.num_samples:
                self._promote()
                tail_n = frames - k
                if tail_n > 0 and self.deck_a is not None:
                    tail = self._render(self.deck_a, self.pos_a, tail_n, vg, 1.0, 1.0, 1.0)
                    self.pos_a += tail_n
                    mixed = np.vstack([head, tail]) if k > 0 else tail
                else:
                    mixed = head if k == frames else np.pad(head, ((0, frames - k), (0, 0)))
            else:
                mixed = head
        else:
            if self.mixing:
                self.mixing = False
                self.mix_progress = 0
                self.mix_rate_b = 1.0
                self._active_mix_meta = None
            if self.pos_a >= a.num_samples:
                if b_ok:
                    self._promote()
                    a = self.deck_a
                    if a is not None and a.playable:
                        mixed = self._render(a, self.pos_a, frames, vg, 1.0, 1.0, 1.0)
                        self.pos_a += frames
                    else:
                        self.is_playing = False
                        self.bass_energy = 0.0
                        return None
                else:
                    b_loading = (b is not None and not b.playable and b.error is None)
                    if b_loading:
                        now_m = time.monotonic()
                        if self._eof_wait_since <= 0.0:
                            self._eof_wait_since = now_m
                        if (now_m - self._eof_wait_since) < 2.5:
                            self.bass_energy *= 0.8
                            return None  # brief grace wait while deck_b finishes decoding
                    self.is_playing = False
                    self.ended_id = a.track_id
                    self._eof_wait_since = 0.0
                    self.bass_energy = 0.0
                    return None
            else:
                self._eof_wait_since = 0.0
                mixed = self._render(a, self.pos_a, frames, vg, 1.0, 1.0, 1.0)
                self.pos_a += frames

        if self.spatial_enabled:
            effective_mode = self._effective_spatial_mode_locked()
            if effective_mode == "headphones" and len(mixed) >= 1:
                n_blk = len(mixed)
                buf = np.vstack([self._binaural_delay_buf, mixed])
                self._binaural_delay_buf = buf[-16:].copy()
                # Exact causal 14-sample (~0.32ms) ITD delay with 5-tap warm low-pass crossfeed (zero block-edge clicks)
                d_pad = buf[:n_blk + 4]
                warm_cross = (
                    0.12 * d_pad[:-4]
                    + 0.22 * d_pad[1:-3]
                    + 0.32 * d_pad[2:-2]
                    + 0.22 * d_pad[3:-1]
                    + 0.12 * d_pad[4:]
                )
                mid = 0.5 * (mixed[:, 0] + mixed[:, 1])
                side = 0.5 * (mixed[:, 0] - mixed[:, 1]) * 1.45
                l_stage = mid + side
                r_stage = mid - side
                mixed[:, 0] = (l_stage + 0.15 * warm_cross[:, 1]) * 0.88
                mixed[:, 1] = (r_stage + 0.15 * warm_cross[:, 0]) * 0.88
            else:
                side_gain, out_scale = SPATIAL_LAYOUT_PROFILES.get(effective_mode, (2.15, 0.84))
                mid = 0.5 * (mixed[:, 0] + mixed[:, 1])
                side = 0.5 * (mixed[:, 0] - mixed[:, 1]) * side_gain
                mixed[:, 0] = (mid + side) * out_scale
                mixed[:, 1] = (mid - side) * out_scale

        # Vectorized C-speed 10-Band Biquad IIR Filter Cascade (scipy.signal.sosfilt) + Auto Headroom + Soft Limiter
        sos = self._eq_sos
        total_preamp_db = self.eq_preamp + (self._eq_auto_trim_db if sos is not None else 0.0)
        if abs(total_preamp_db) > 0.05:
            mixed = mixed * float(10.0 ** (total_preamp_db / 20.0))

        if sos is not None and self._eq_zi is not None:
            y64, self._eq_zi = sosfilt(sos, mixed.astype(np.float64, copy=False), axis=0, zi=self._eq_zi)
            mixed = y64.astype(np.float32, copy=False)

        mixed *= mv
        if len(mixed) >= 64:
            sub_mono = 0.5 * (mixed[::4, 0] + mixed[::4, 1])
            if len(sub_mono) >= 32:
                spec = np.abs(np.fft.rfft(sub_mono))
                lo = spec[1:min(5, len(spec))]
                raw_bass = float(np.mean(lo) / max(1.0, len(sub_mono) * 0.22)) if len(lo) > 0 else 0.0
                raw_bass = min(1.0, max(0.0, raw_bass))
                alpha_b = 0.45 if raw_bass > self.bass_energy else 0.22
                self.bass_energy = self.bass_energy * (1.0 - alpha_b) + raw_bass * alpha_b
        peak = float(np.max(np.abs(mixed)))
        if peak > 0.92:
            abs_m = np.abs(mixed)
            mixed = np.where(
                abs_m > 0.92,
                np.sign(mixed) * (0.92 + 0.06 * np.tanh((abs_m - 0.92) / 0.12)),
                mixed,
            ).astype(np.float32, copy=False)
        return np.clip(mixed, -0.98, 0.98)

    @staticmethod
    def _write_out_channels(outdata: np.ndarray, lr_pcm: np.ndarray, n: int) -> None:
        ch = outdata.shape[1]
        if ch <= 2:
            outdata[:n, :2] = lr_pcm[:n, :2]
            return
        L = lr_pcm[:n, 0]
        R = lr_pcm[:n, 1]
        mid = 0.5 * (L + R)
        side_l = L - mid * 0.45
        side_r = R - mid * 0.45
        outdata[:n, 0] = L * 0.90
        outdata[:n, 1] = R * 0.90
        outdata[:n, 2] = mid * 0.65          # Center
        outdata[:n, 3] = mid * 0.45          # LFE (.1)
        outdata[:n, 4] = side_l * 0.72       # Rear Left
        outdata[:n, 5] = side_r * 0.72       # Rear Right
        if ch >= 8:
            outdata[:n, 6] = side_l * 0.58   # Side Left (7.1)
            outdata[:n, 7] = side_r * 0.58   # Side Right (7.1)

    def _stream_latency_ms(self) -> float:
        try:
            s = getattr(self, "stream", None)
            if s is not None and getattr(s, "latency", None) is not None:
                return float(s.latency) * 1000.0
        except Exception:
            pass
        return 35.0

    def _callback(self, outdata, frames, time_info, status) -> None:
        cb_t0 = time.perf_counter()
        if status:
            self._diag_glitches = getattr(self, "_diag_glitches", 0) + 1
            self._diag_last_status = str(status)
        outdata.fill(0.0)
        with self.lock:
            pm = globals().get("_party_mgr")
            sr = self.stream_samplerate
            if sr == SAMPLE_RATE:
                if pm is not None and pm.mode == "client":
                    pcm = pm.pull_client_pcm(frames, self._stream_latency_ms())
                else:
                    pcm = self._render_pcm_locked(frames)
                    if pcm is not None and pm is not None and pm.mode == "host":
                        pcm = pm.process_host_pcm(pcm, self._stream_latency_ms())
                if pcm is not None:
                    self._write_out_channels(outdata, pcm, len(pcm))
                return

            # Smooth continuous sample-rate conversion when hardware WASAPI stream runs at 48000 Hz
            step = SAMPLE_RATE / float(sr)
            self._resamp_frac += frames * step
            src_n = int(self._resamp_frac)
            self._resamp_frac -= src_n
            if pm is not None and pm.mode == "client":
                pcm = pm.pull_client_pcm(max(1, src_n), self._stream_latency_ms())
            else:
                pcm = self._render_pcm_locked(max(1, src_n))
                if pcm is not None and pm is not None and pm.mode == "host":
                    pcm = pm.process_host_pcm(pcm, self._stream_latency_ms())
            if pcm is None:
                return
            if self._resamp_prev is not None:
                src = np.vstack([self._resamp_prev[np.newaxis, :], pcm])
            else:
                src = np.vstack([pcm[:1], pcm])
            self._resamp_prev = pcm[-1].copy()
            x_src = np.arange(len(src), dtype=np.float32)
            x_out = np.linspace(0.0, float(len(src) - 1), frames, endpoint=False, dtype=np.float32)
            lr = np.column_stack((
                np.interp(x_out, x_src, src[:, 0]),
                np.interp(x_out, x_src, src[:, 1]),
            )).astype(np.float32, copy=False)
            self._write_out_channels(outdata, lr, frames)
        cb_ms = (time.perf_counter() - cb_t0) * 1000.0
        if cb_ms > getattr(self, "_diag_max_cb_ms", 0.0):
            self._diag_max_cb_ms = round(cb_ms, 2)
        if cb_ms > 25.0:
            self._diag_glitches = getattr(self, "_diag_glitches", 0) + 1
            self._diag_last_cb_ms = round(cb_ms, 1)


def _start_diag_monitor() -> None:
    def _mon():
        prev_cpu = time.process_time()
        prev_wall = time.monotonic()
        prev_glitches = 0
        while True:
            time.sleep(2.5)
            now_cpu = time.process_time()
            now_wall = time.monotonic()
            dt_w = max(0.1, now_wall - prev_wall)
            cpu_pct = ((now_cpu - prev_cpu) / dt_w) * 100.0
            prev_cpu, prev_wall = now_cpu, now_wall
            p = globals().get("player")
            glitches = getattr(p, "_diag_glitches", 0) if p is not None else 0
            cur_title = ""
            pending_sep = 0
            if p is not None:
                try:
                    with p.lock:
                        cur = p.deck_a
                        cur_title = cur.title if cur else ""
                        pending_sep = sum(
                            1 for x in p.tracks.values()
                            if x.playable and x.sep_submitted and not x.stems_ready and not x.evicted and x.error is None
                        )
                except Exception:
                    pass
            max_cb = getattr(p, "_diag_max_cb_ms", 0.0) if p is not None else 0.0
            if p is not None:
                p._diag_max_cb_ms = 0.0
            if glitches > prev_glitches:
                _diag_record(
                    "audio_glitch",
                    count=glitches - prev_glitches,
                    status=getattr(p, "_diag_last_status", ""),
                    cb_ms=getattr(p, "_diag_last_cb_ms", 0.0),
                    max_cb_ms=max_cb,
                    track=cur_title,
                    pending_sep=pending_sep,
                )
                prev_glitches = glitches
            if cpu_pct >= 55.0:
                vram_mb = 0
                try:
                    if torch is not None and torch.cuda.is_available():
                        vram_mb = int(torch.cuda.memory_allocated(0) / (1024 * 1024))
                except Exception:
                    pass
                _diag_record(
                    "cpu_spike",
                    engine_cpu_pct=round(cpu_pct, 1),
                    max_cb_ms=max_cb,
                    vram_mb=vram_mb,
                    track=cur_title,
                    pending_sep=pending_sep,
                )
    threading.Thread(target=_mon, daemon=True, name="DiagMonitor").start()


_start_diag_monitor()


# --------------------------------------------------------------------------- #
# HTTP API (the desktop app talks to this)
# --------------------------------------------------------------------------- #
if __name__ == "__main__":
    import socket as _dup_sock
    try:
        with _dup_sock.create_connection(("127.0.0.1", 8765), timeout=0.35):
            log("Audio engine already listening on 127.0.0.1:8765; exiting duplicate instance without touching auth token.")
            sys.exit(0)
    except OSError:
        pass

separator = StemSeparator()
cue_detector = CueDetrDetector(separator.device)
_party_mgr = None
player = Player(separator, cue_detector)
threading.Thread(target=warmup, args=(separator, cue_detector), daemon=True).start()
threading.Thread(target=_prune_cache_dir, daemon=True, name="CachePruner").start()
app = FastAPI(title="Zenith PC Audio Engine")

_ALLOWED_LOCAL_HOSTS = {"127.0.0.1:8765", "localhost:8765", "127.0.0.1", "localhost"}
_ENGINE_TOKEN_PATH = Path.home() / ".zenith_engine.token"


def _init_engine_auth_token() -> str:
    token = secrets.token_hex(32)
    try:
        tmp = _ENGINE_TOKEN_PATH.with_name(".zenith_engine.token.tmp")
        tmp.write_text(token, encoding="utf-8")
        if os.name != "nt":
            os.chmod(tmp, 0o600)
        tmp.replace(_ENGINE_TOKEN_PATH)
        if os.name == "nt":
            user = os.environ.get("USERNAME", "").strip()
            if user:
                subprocess.run(
                    ["icacls", str(_ENGINE_TOKEN_PATH), "/inheritance:r", "/grant:r", f"{user}:(R,W)"],
                    capture_output=True,
                    timeout=5,
                    creationflags=NO_WINDOW,
                )
        else:
            os.chmod(_ENGINE_TOKEN_PATH, 0o600)
    except Exception as exc:
        log(f"warn: could not restrict engine token file: {exc}")
    return token


ENGINE_AUTH_TOKEN = _init_engine_auth_token()


@app.middleware("http")
async def _guard_local_engine(request: Request, call_next):
    # Defense-in-depth:
    # 1. Block DNS rebinding (must be localhost Host)
    # 2. Block browser CSRF (reject any Origin header)
    # 3. Require per-session 256-bit X-Zennith-Token (blocks unauthorized local processes)
    host = (request.headers.get("host") or "").strip().lower()
    if host not in _ALLOWED_LOCAL_HOSTS:
        return JSONResponse(status_code=403, content={"detail": "forbidden_host"})
    if request.headers.get("origin"):
        return JSONResponse(status_code=403, content={"detail": "forbidden_browser_origin"})
    got_tok = (request.headers.get("x-zennith-token") or "").strip()
    if not got_tok or not hmac.compare_digest(got_tok, ENGINE_AUTH_TOKEN):
        return JSONResponse(status_code=401, content={"detail": "unauthorized_local_engine"})
    return await call_next(request)


class PrepareReq(BaseModel):
    track_id: str
    source: str
    video_id: str = ""
    title: str = ""
    artist: str = ""
    album_art: str = ""
    album_name: str = ""


class PlayReq(BaseModel):
    track_id: str
    next_track_id: Optional[str] = None


class PreloadWindowReq(BaseModel):
    keep_ids: list[str] = []


class SettingsReq(BaseModel):
    automix_enabled: Optional[bool] = None
    automix_mode: Optional[str] = None
    automix_duration_sec: Optional[float] = None
    smart_dj_enabled: Optional[bool] = None
    vocal_volume: Optional[float] = None
    master_volume: Optional[float] = None
    spatial_enabled: Optional[bool] = None
    spatial_layout: Optional[str] = None
    audio_quality: Optional[str] = None
    eq_preset: Optional[str] = None
    eq_gains: Optional[list[float]] = None
    eq_10_gains: Optional[list[float]] = None
    eq_preamp: Optional[float] = None
    seek_sec: Optional[float] = None
    paused: Optional[bool] = None


def _deck(t: Optional[Track]):
    if t is None:
        return None
    return {
        "track_id": t.track_id,
        "video_id": t.video_id,
        "title": t.title,
        "artist": t.artist,
        "album_art": t.album_art,
        "album_name": t.album_name,
        "duration_sec": round(float(t.duration_sec), 3),
        "duration_ms": int(round(float(t.duration_sec) * 1000.0)),
        "bpm": t.bpm,
        "energy": t.energy,
        "valence": t.valence,
        "key_idx": t.key_idx,
        "playable": t.playable,
        "stems_ready": t.stems_ready,
        "cue_source": t.cue_source,
        "intro_cue_sec": round(t.intro_cue / SAMPLE_RATE, 2),
        "outro_cue_sec": round(t.outro_cue / SAMPLE_RATE, 2),
        "cues_sec": t.cues_sec,
        "error": t.error,
    }


def _current_track_snapshot_locked() -> Optional[dict]:
    a = player.deck_a
    if a is None:
        return None
    pos_sec = player.pos_a / SAMPLE_RATE
    dur_sec = float(a.duration_sec)
    return {
        "track_id": a.track_id,
        "video_id": a.video_id,
        "title": a.title,
        "artist": a.artist,
        "album_art": a.album_art,
        "album_name": a.album_name,
        "duration_sec": round(dur_sec, 3),
        "duration_ms": int(round(dur_sec * 1000.0)),
        "position_sec": round(pos_sec, 3),
        "position_ms": int(round(pos_sec * 1000.0)),
        "is_playing": player.is_playing,
        "mixing": player.mixing,
        "mix_progress": player.mix_progress / max(1, player.mix_len) if player.mixing else 0.0,
        "playable": a.playable,
        "stems_ready": a.stems_ready,
        "bpm": a.bpm,
        "energy": a.energy,
        "valence": a.valence,
        "key_idx": a.key_idx,
        "error": a.error,
    }


class OutputReq(BaseModel):
    device_id: Optional[int] = None


@app.get("/outputs")
def get_outputs():
    return {"active": player.output_device_name, "devices": player.list_outputs()}


@app.get("/spatial_info")
def get_spatial_info():
    player._refresh_detected_spatial_profile()
    with player.lock:
        selected = player.spatial_layout
        detected = player._detected_spatial_mode
        effective = player._effective_spatial_mode_locked()
        return {
            "enabled": player.spatial_enabled,
            "selected_layout": selected,
            "effective_layout": effective,
            "detected_layout": detected,
            "output_device": player.output_device_name,
            "output_channels": player._detected_output_channels,
            "detection_reason": player._detected_spatial_reason,
            "available_layouts": list(SPATIAL_LAYOUT_PROFILES.keys()),
        }


@app.post("/output")
def select_output(req: OutputReq):
    try:
        name = player.set_output_device(req.device_id)
        return {"ok": True, "name": name}
    except Exception as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/shutdown")
def shutdown_engine():
    player.shutdown()
    threading.Timer(0.15, lambda: os._exit(0)).start()
    return {"ok": True}


@app.get("/current_track")
def current_track():
    with player.lock:
        a = player.deck_a
        cur = _current_track_snapshot_locked()
        return {
            "has_track": a is not None,
            "is_playing": player.is_playing,
            "mixing": player.mixing,
            "mix_progress": player.mix_progress / max(1, player.mix_len) if player.mixing else 0.0,
            "position_sec": player.pos_a / SAMPLE_RATE if a else 0.0,
            "position_ms": int(round((player.pos_a / SAMPLE_RATE) * 1000.0)) if a else 0,
            "duration_sec": a.duration_sec if a else 0.0,
            "duration_ms": int(round(a.duration_sec * 1000.0)) if a else 0,
            "vocal_volume": player.vocal_volume,
            "master_volume": player.master_volume,
            "automix_enabled": player.automix_enabled,
            "current_track": cur,
            "deck_a": _deck(a),
            "deck_b": _deck(player.deck_b),
        }


@app.get("/status")
def status():
    ed = _get_edition_info()
    llm_consent = _read_llm_consent()
    llm_setup = dict(_llm_setup_state)
    applied_patch = _read_applied_patch()
    with player.lock:
        a = player.deck_a
        stream_sr = int(player.stream_samplerate)
        spatial_enabled = player.spatial_enabled
        spatial_layout = player.spatial_layout
        audio_quality = player.audio_quality
        smart_dj_enabled = bool(player.smart_dj_enabled)
        is_smart_dj = bool(ed["pro_installed"] and ed["edition"] != "standard" and smart_dj_enabled)
        player._deluxe_active = bool(ed["pro_installed"] and ed["edition"] != "standard")
        dj_mode = "smart" if is_smart_dj else "default"
        mix_completed_seq = player.mix_completed_seq
        last_completed_mix = player.last_completed_mix
        dev_id = player.output_device_id
        dev_name = player.output_device_name
        dev_name_low = dev_name.lower()
        route_label = (
            "HEADPHONES"
            if any(k in dev_name_low for k in ("headphone", "ear", "bud", "airpod"))
            else ("BLUETOOTH" if "bluetooth" in dev_name_low else "SPEAKERS")
        )
        eq_preamp_val = round(float(player.eq_preamp), 1)
        passthrough = (stream_sr == SAMPLE_RATE)
        block_ms = (BLOCK_SIZE * 1000.0) / max(1, stream_sr)
        sr_khz = f"{stream_sr / 1000.0:.1f} kHz"
        mixer_prefix = (
            "Windows Mixer"
            if sys.platform == "win32"
            else ("CoreAudio Mixer" if sys.platform == "darwin" else "System Mixer")
        )
        bit_exact = False
        src_fmt = a.source_format if a is not None else "Opus / WebM"
        src_kbps = (
            a.source_bitrate_kbps
            if a is not None
            else {"low": 64, "medium": 128, "high": 160}.get(audio_quality, 160)
        )
        measured_lufs = a.loudness_lufs if a is not None else None
        effective_spatial = player._effective_spatial_mode_locked()
        detected_spatial = player._detected_spatial_mode
        out_channels = player._detected_output_channels
        spatial_reason = player._detected_spatial_reason
        stereo_expand_pct = (
            int(round(SPATIAL_LAYOUT_PROFILES.get(effective_spatial, (1.45, 0.90))[0] * 100))
            if spatial_enabled
            else 100
        )
        spatial_channels_label = (
            f"Surround Auto ({effective_spatial})"
            if spatial_enabled and spatial_layout == "auto"
            else (f"Surround ({effective_spatial})" if spatial_enabled else "Stereo")
        )
        payload = {
            "device": separator.device_label,
            "output_name": player.output_device_name,
            "cue_engine": (
                "Beat & Energy Grid"
                if (ed["edition"] == "standard" or not smart_dj_enabled)
                else ("CUE-DETR (disco-eth/cue-detr)" if (cue_detector.available or _warmup_state.get("ready")) else "CUE-DETR (warming up)")
            ),
            "edition": ed["edition"],
            "pro_installed": ed["pro_installed"],
            "deluxe_installed": ed["deluxe_installed"],
            "smart_dj_enabled": smart_dj_enabled,
            "dj_mode": dj_mode,
            "llm_consent": llm_consent,
            "llm_setup": llm_setup,
            "engine_version": ENGINE_SCRIPT_VERSION,
            "applied_patch": applied_patch,
            "mix_completed_seq": mix_completed_seq,
            "last_completed_mix": last_completed_mix,
            "upgrade_running": bool(_upgrade_state["running"]),
            "upgrade_progress": float(_upgrade_state["progress"]),
            "upgrade_stage": str(_upgrade_state["stage"]),
            "upgrade_speed": str(_upgrade_state.get("speed_text", "")),
            "upgrade_eta": str(_upgrade_state.get("eta_text", "")),
            "upgrade_logs": list(_upgrade_state.get("logs", [])),
            "upgrade_error": _upgrade_state.get("error"),
            "warmup_progress": float(_warmup_state.get("progress", 0.0)),
            "warmup_stage": str(_warmup_state.get("stage", "Starting...")),
            "warmup_ready": bool(_warmup_state.get("ready", False)),
            "is_playing": player.is_playing,
            "mixing": player.mixing,
            "mix_progress": player.mix_progress / max(1, player.mix_len) if player.mixing else 0.0,
            "ended_id": player.ended_id,
            "next_id": player.next_id,
            "bass_level": round(float(player.bass_energy), 3) if player.is_playing else 0.0,
            "automix_enabled": player.automix_enabled,
            "vocal_volume": player.vocal_volume,
            "master_volume": player.master_volume,
            "spatial_enabled": spatial_enabled,
            "spatial_layout": spatial_layout,
            "spatial_effective_layout": effective_spatial,
            "spatial_detected_layout": detected_spatial,
            "spatial_output_channels": out_channels,
            "spatial_detection_reason": spatial_reason,
            "audio_quality": audio_quality,
            "eq_preset": player.eq_preset,
            "eq_gains": player.eq_gains,
            "position_sec": player.pos_a / SAMPLE_RATE if a else 0.0,
            "position_ms": int(round((player.pos_a / SAMPLE_RATE) * 1000.0)) if a else 0,
            "duration_sec": a.duration_sec if a else 0.0,
            "duration_ms": int(round(a.duration_sec * 1000.0)) if a else 0,
            "current_track": _current_track_snapshot_locked(),
            "deck_a": _deck(a),
            "deck_b": _deck(player.deck_b),
            "pipeline": {
                "sample_rate": stream_sr,
                "source_rate": SAMPLE_RATE,
                "audio_quality": audio_quality,
                "dj_mode": dj_mode,
                "source_name": "YouTube Music",
                "source_format": src_fmt,
                "bit_depth": "24-bit" if "FLAC" in src_fmt else "—",
                "bitrate_kbps": src_kbps,
                "pcm_data_rate_kbps": int(stream_sr * 32 * 2 / 1000),
                "channels": spatial_channels_label,
                "decoder": "FFmpeg (f32le)",
                "resampler_io": f"{SAMPLE_RATE} Hz -> {stream_sr} Hz",
                "resampler_type": "Linear + Hold" if not passthrough else "Bypass (1:1 Native)",
                "resampler_cutoff": "—" if passthrough else f"{min(SAMPLE_RATE, stream_sr) / 2000.0:.2f} kHz",
                "resampler_quality": "Bypass 1:1" if passthrough else "High Precision Sinc",
                "pcm_format": "Float32",
                "gain_db": eq_preamp_val,
                "measured_lufs": measured_lufs,
                "stereo_expand_pct": stereo_expand_pct,
                "spatial_layout": spatial_layout,
                "spatial_effective_layout": effective_spatial,
                "buffers_text": f"2x ({round(block_ms)}ms, {BLOCK_SIZE} frames)",
                "output_api": "System Audio",
                "route": route_label,
                "transport": "Direct" if bit_exact else "Shared",
                "direct_text": "Bypassed Mixer" if bit_exact else "Not Supported (Mixed Path)",
                "system_text": f"{mixer_prefix} {sr_khz}, Float32",
                "fallback_text": f"Resampling {SAMPLE_RATE} -> {stream_sr} Hz via mixer" if not passthrough else "",
                "bit_exact": bit_exact,
            },
            "prepared": {
                k: {"playable": v.playable, "ready": v.stems_ready, "stems_ready": v.stems_ready,
                    "video_id": v.video_id, "title": v.title, "artist": v.artist,
                    "album_art": v.album_art, "album_name": v.album_name,
                    "bpm": v.bpm, "energy": v.energy, "valence": v.valence, "key_idx": v.key_idx,
                    "duration_sec": v.duration_sec, "duration_ms": int(round(float(v.duration_sec) * 1000.0)),
                    "error": v.error}
                for k, v in player.tracks.items()
            },
        }
    payload["pipeline"]["output_api"] = Player._resolve_output_api(dev_id)
    return payload


@app.post("/prepare")
def prepare(req: PrepareReq):
    t = player.prepare(
        req.track_id,
        req.video_id,
        req.source,
        req.title,
        req.artist,
        album_art=req.album_art,
        album_name=req.album_name,
    )
    return {"track_id": t.track_id, "playable": t.playable}


class TransitionReq(BaseModel):
    track_id: str
    duration_sec: float = 6.0


@app.post("/play")
def play(req: PlayReq):
    try:
        player.play(req.track_id, req.next_track_id)
        player.ensure_active_stems()
        return {"ok": True}
    except ValueError as e:
        raise HTTPException(status_code=409, detail=str(e))


@app.post("/transition")
def transition(req: TransitionReq):
    try:
        player.force_transition(req.track_id, req.duration_sec)
        return {"ok": True}
    except ValueError as e:
        raise HTTPException(status_code=409, detail=str(e))


@app.post("/next")
def set_next(req: PlayReq):
    player.set_next(req.track_id)
    player.ensure_active_stems()
    return {"ok": True}


@app.post("/preload_window")
def preload_window(req: PreloadWindowReq):
    with player.lock:
        player.preload_ids = [tid for tid in req.keep_ids[:4] if tid]
        kept = len(player.preload_ids)
    player.ensure_active_stems()
    player._cleanup_event.set()
    return {"ok": True, "kept": kept}


@app.post("/trim_memory")
def trim_memory():
    player._evict_others()
    _trim_process_memory()
    return {"ok": True}


@app.post("/settings")
def settings(req: SettingsReq):
    with player.lock:
        if req.automix_enabled is not None:
            player.automix_enabled = req.automix_enabled
        if req.automix_mode is not None:
            player.automix_mode = req.automix_mode.strip().lower()
        if req.automix_duration_sec is not None:
            if req.automix_duration_sec > 0:
                player.automix_duration_sec = float(max(3.0, min(35.0, req.automix_duration_sec)))
        if req.smart_dj_enabled is not None:
            player.smart_dj_enabled = bool(req.smart_dj_enabled)
        if req.vocal_volume is not None:
            # Sing Mode (vocal attenuation) requires Deluxe AI 4-stem separation; keep 1.0 on Standard DSP
            player.vocal_volume = float(max(0.0, min(1.0, req.vocal_volume))) if _is_pro_packages_installed() else 1.0
        if req.master_volume is not None:
            player.master_volume = float(max(0.0, min(1.0, req.master_volume)))
        if req.spatial_enabled is not None:
            player.spatial_enabled = req.spatial_enabled
        if req.spatial_layout is not None:
            layout = _LEGACY_SPATIAL_LAYOUT_MAP.get(req.spatial_layout.strip().lower())
            if layout in SPATIAL_LAYOUT_PROFILES:
                player.spatial_layout = layout
        if req.audio_quality is not None:
            quality = req.audio_quality.strip().lower()
            if quality in AUDIO_QUALITY_FORMATS:
                player.audio_quality = quality
        if req.eq_preset is not None:
            player.eq_preset = req.eq_preset
        eq_dirty = False
        if req.eq_10_gains is not None and len(req.eq_10_gains) == 10:
            player.eq_10_gains = [float(max(-12.0, min(12.0, g))) for g in req.eq_10_gains]
            eq_dirty = True
        elif req.eq_gains is not None and len(req.eq_gains) == 3:
            b_db, m_db, t_db = [float(max(-12.0, min(12.0, g))) for g in req.eq_gains]
            player.eq_gains = [b_db, m_db, t_db]
            player.eq_10_gains = [b_db, b_db, b_db, m_db, m_db, m_db, m_db, t_db, t_db, t_db]
            eq_dirty = True
        if req.eq_preamp is not None:
            player.eq_preamp = float(max(-12.0, min(12.0, req.eq_preamp)))
        if eq_dirty:
            player._rebuild_eq_locked()
        if req.seek_sec is not None and player.deck_a is not None:
            import math
            seek_val = float(req.seek_sec)
            if math.isfinite(seek_val):
                dur = max(player.deck_a.duration_sec, player.deck_a.num_samples / float(SAMPLE_RATE))
                target = max(0.0, min(max(0.0, dur - 0.25), seek_val))
                player.pos_a = int(target * SAMPLE_RATE)
                player.ended_id = None
                player._eof_wait_since = 0.0
                if player.mixing:
                    player.mixing = False
                    player.mix_progress = 0
                    player.mix_rate_b = 1.0
                    player.deck_b = None
                    player._active_mix_meta = None
        if req.paused is not None:
            player.is_playing = not req.paused
            if player.is_playing:
                player.ended_id = None
                player._eof_wait_since = 0.0
        pos_sec = player.pos_a / float(SAMPLE_RATE) if player.deck_a is not None else 0.0
    if req.smart_dj_enabled is False:
        player.sep.unload()
        player.cue_detr.offload(drop_weights=True)
    return {"ok": True, "position_sec": pos_sec}


_TRUSTED_CANVAS_DOMAINS = (
    "apple.com",
    "mzstatic.com",
    "scdn.co",
    "spotifycdn.com",
)


def _validate_canvas_url(raw_url: str) -> str:
    clean = (raw_url or "").strip()
    if not clean or len(clean) > 2048 or clean.startswith("-") or any(c.isspace() for c in clean):
        raise HTTPException(status_code=400, detail="Invalid canvas URL")
    parsed = urlparse(clean)
    host = (parsed.hostname or "").lower()
    if parsed.scheme != "https" or not host:
        raise HTTPException(status_code=400, detail="Canvas URL must be https://")
    if not any(host == d or host.endswith("." + d) for d in _TRUSTED_CANVAS_DOMAINS):
        raise HTTPException(status_code=400, detail=f"Untrusted canvas media host: {host}")
    return clean


def _resolve_canvas_media(safe_url: str, tmp_dir: Path) -> str:
    """Resolve Apple Music multi-variant HLS (skipping 4K HEVC/trickPlay) or direct MP4 into a fast local temp file."""
    hdrs = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/122.0.0.0 Safari/537.36"}
    try:
        with httpx.Client(timeout=20.0, follow_redirects=True, headers=hdrs) as cl:
            parsed_path = urlparse(safe_url).path.lower()
            if ".m3u8" not in parsed_path:
                resp = cl.get(safe_url)
                _validate_canvas_url(str(resp.url))
                if resp.status_code == 200 and len(resp.content) >= 1024:
                    p = tmp_dir / "input.mp4"
                    p.write_bytes(resp.content)
                    return str(p)
                return safe_url

            master_resp = cl.get(safe_url)
            _validate_canvas_url(str(master_resp.url))
            if master_resp.status_code != 200:
                return safe_url
            master_base = str(master_resp.url)
            master_lines = master_resp.text.splitlines()

            variants: list[tuple[int, str]] = []
            for idx, line in enumerate(master_lines):
                if line.startswith("#EXT-X-STREAM-INF:"):
                    uri = next((l.strip() for l in master_lines[idx + 1:] if l.strip() and not l.startswith("#")), None)
                    if not uri or "trickplay" in uri.lower():
                        continue
                    vurl = urljoin(master_base, uri)
                    res_m = re.search(r"RESOLUTION=(\d+)x(\d+)", line)
                    w = int(res_m.group(1)) if res_m else 720
                    codecs_m = re.search(r'CODECS="([^"]+)"', line)
                    codecs = (codecs_m.group(1) if codecs_m else "").lower()
                    # Pick <=720p variant (avoid 4K 2160x2160 which caused ~13 GB Skia RAM OOM & ~880 MB disk bloat)
                    is_avc = "avc1" in codecs
                    if w <= 720:
                        score = (w * 10) + (50 if is_avc else 0)
                    else:
                        score = max(1, 7200 - (w - 720) * 5) + (50 if is_avc else 0)
                    variants.append((score, vurl))

            variant_url = max(variants, key=lambda x: x[0])[1] if variants else master_base
            variant_url = _validate_canvas_url(variant_url)

            if variant_url != master_base:
                var_resp = cl.get(variant_url)
                _validate_canvas_url(str(var_resp.url))
                var_text = var_resp.text if var_resp.status_code == 200 else ""
                var_base = str(var_resp.url)
            else:
                var_text = master_resp.text
                var_base = master_base

            # Apple Music variants commonly reference a single progressive MP4 with BYTERANGE segments.
            seg_uris: set[str] = set()
            for vline in var_text.splitlines():
                s = vline.strip()
                if s.startswith("#EXT-X-MAP:"):
                    m = re.search(r'URI="([^"]+)"', s)
                    if m:
                        seg_uris.add(m.group(1))
                elif s and not s.startswith("#"):
                    seg_uris.add(s)

            if len(seg_uris) == 1:
                only_uri = next(iter(seg_uris))
                if ".mp4" in only_uri.lower() or ".m4v" in only_uri.lower():
                    mp4_url = _validate_canvas_url(urljoin(var_base, only_uri))
                    with cl.stream("GET", mp4_url) as dl:
                        _validate_canvas_url(str(dl.url))
                        if dl.status_code == 200:
                            p = tmp_dir / "input.mp4"
                            with open(p, "wb") as f_out:
                                total_bytes = 0
                                for part in dl.iter_bytes(65536):
                                    f_out.write(part)
                                    total_bytes += len(part)
                            if total_bytes >= 1024:
                                return str(p)
            return variant_url
    except Exception:
        return safe_url


@app.get("/canvas")
def prepare_canvas(url: str):
    """Decode Apple Music / Spotify looping motion artwork (.m3u8/.mp4) into compact bounded JPEG frames (<=480px, 15fps, <=120 frames)."""
    safe_url = _validate_canvas_url(url)
    key = hashlib.sha256(safe_url.encode()).hexdigest()[:16]
    out_dir = CACHE_DIR / f"canvas_v4_{key}"
    done_flag = out_dir / ".done"
    if done_flag.exists():
        existing = sorted(out_dir.glob("frame_*.jpg"))
        if len(existing) >= 4:
            return {"key": key, "frames": min(len(existing), 120), "fps": 15}

    _prune_cache_dir()
    try:
        if shutil.disk_usage(CACHE_DIR).free < 200 * 1024 * 1024:
            raise HTTPException(status_code=507, detail="insufficient disk space for canvas cache")
    except HTTPException:
        raise
    except Exception:
        pass

    tmp_dir = CACHE_DIR / f".tmp_canvas_{key}_{os.getpid()}_{threading.get_ident()}"
    shutil.rmtree(tmp_dir, ignore_errors=True)
    tmp_dir.mkdir(parents=True, exist_ok=True)
    try:
        media_src = _resolve_canvas_media(safe_url, tmp_dir)
        is_local = not media_src.startswith("http")
        cmd = [ffmpeg_exe(), "-v", "error", "-y"]
        if not is_local:
            cmd += ["-protocol_whitelist", "https,tls,tcp,crypto", "-rw_timeout", "15000000"]
        cmd += [
            "-i", media_src,
            "-t", "8",
            "-vf", "fps=15,scale='min(480,iw)':'min(480,ih)':force_original_aspect_ratio=decrease",
            "-frames:v", "120",
            "-q:v", "6",
            str(tmp_dir / "frame_%04d.jpg"),
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=120, creationflags=NO_WINDOW)
        frames = sorted(tmp_dir.glob("frame_*.jpg"))
        if res.returncode != 0 or len(frames) < 4:
            raise HTTPException(status_code=502, detail=f"canvas decode failed: {res.stderr[-200:]}")
        tmp_mp4 = tmp_dir / "input.mp4"
        if tmp_mp4.exists():
            tmp_mp4.unlink(missing_ok=True)
        (tmp_dir / ".done").write_text("ok", encoding="utf-8")
        if out_dir.exists():
            shutil.rmtree(out_dir, ignore_errors=True)
        os.replace(tmp_dir, out_dir)
        threading.Thread(target=_prune_cache_dir, daemon=True).start()
        return {"key": key, "frames": min(len(frames), 120), "fps": 15}
    finally:
        shutil.rmtree(tmp_dir, ignore_errors=True)


@app.get("/canvas_frame/{key}/{idx}")
def get_canvas_frame(key: str, idx: int):
    if not re.fullmatch(r"[0-9a-f]{16}", key or "") or idx < 1 or idx > 120:
        raise HTTPException(status_code=400, detail="invalid frame request")
    p = (CACHE_DIR / f"canvas_v4_{key}" / f"frame_{idx:04d}.jpg").resolve()
    if not str(p).startswith(str(CACHE_DIR.resolve())) or not p.exists():
        raise HTTPException(status_code=404, detail="frame not found")
    if p.stat().st_size > 1_500_000:
        raise HTTPException(status_code=413, detail="canvas frame exceeds safe size")
    return FileResponse(str(p), media_type="image/jpeg")


class TranslateLineReq(BaseModel):
    time_ms: int
    text: str


class TranslateLyricsReq(BaseModel):
    lines: list[TranslateLineReq]
    target_lang: str = "th"
    target_lang_name: str = "Thai"
    song_title: str = ""
    song_artist: str = ""
    force_google: bool = False
    enable_local_llm: Optional[bool] = None
    llm_endpoint: str = "http://127.0.0.1:11434"
    llm_model: str = "gemma4:e2b"
    video_id: str = ""
    gemini_api_key: Optional[str] = None
    gemini_model: str = ""
    telemetry_url: str = ""
    include_pron: bool = True


class AutomixModelReq(BaseModel):
    version: int = 1
    type: str = "logistic_regression"
    feature_names: list[str] = []
    mean: list[float] = []
    std: list[float] = []
    weights: list[float]
    bias: float = 0.0
    val_accuracy: Optional[float] = None
    n_samples: Optional[int] = None


class ApplyPatchReq(BaseModel):
    patch_version: str = ""
    slang_dict_url: str = ""
    engine_py_url: str = ""
    engine_py_sha256: str = ""
    automix_model_url: str = ""


class TestLlmReq(BaseModel):
    endpoint: str = "http://127.0.0.1:11434"
    model: str = "gemma4:e2b"


def _detect_system_ram_gb() -> float:
    import platform
    sys_name = platform.system()
    try:
        if sys_name == "Windows":
            import ctypes

            class MEMORYSTATUSEX(ctypes.Structure):
                _fields_ = [
                    ("dwLength", ctypes.c_ulong),
                    ("dwMemoryLoad", ctypes.c_ulong),
                    ("ullTotalPhys", ctypes.c_ulonglong),
                    ("ullAvailPhys", ctypes.c_ulonglong),
                    ("ullTotalPageFile", ctypes.c_ulonglong),
                    ("ullAvailPageFile", ctypes.c_ulonglong),
                    ("ullTotalVirtual", ctypes.c_ulonglong),
                    ("ullAvailVirtual", ctypes.c_ulonglong),
                    ("ullAvailExtendedVirtual", ctypes.c_ulonglong),
                ]

            stat = MEMORYSTATUSEX()
            stat.dwLength = ctypes.sizeof(MEMORYSTATUSEX)
            if ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(stat)):
                return stat.ullTotalPhys / (1024.0 ** 3)
        elif sys_name == "Darwin":
            out = subprocess.check_output(["sysctl", "-n", "hw.memsize"], text=True, timeout=2).strip()
            return int(out) / (1024.0 ** 3)
        else:
            with open("/proc/meminfo", "r", encoding="utf-8") as fh:
                for line in fh:
                    if line.startswith("MemTotal:"):
                        kb = int(line.split()[1])
                        return kb / (1024.0 ** 2)
    except Exception:
        pass
    return 0.0


def _detect_dgpu_vram_gb() -> float:
    try:
        if torch is not None and torch.cuda.is_available():
            props = torch.cuda.get_device_properties(0)
            name = (props.name or "").lower()
            vram = props.total_memory / (1024.0 ** 3)
            if not (any(igpu in name for igpu in ("intel", "uhd", "iris")) and vram <= 3.5):
                return vram
    except Exception:
        pass
    try:
        out = subprocess.check_output(
            ["nvidia-smi", "--query-gpu=memory.total", "--format=csv,noheader,nounits"],
            text=True, timeout=2.5, creationflags=NO_WINDOW,
        ).strip()
        if out:
            mib = max(float(line.strip()) for line in out.splitlines() if line.strip())
            return mib / 1024.0
    except Exception:
        pass
    return 0.0


def _hardware_supports_local_llm() -> tuple[bool, dict]:
    import platform
    sys_name = platform.system()
    arch = platform.machine().lower()
    is_macos_arm = (sys_name == "Darwin") and ("arm" in arch or "aarch64" in arch)
    ram_gb = _detect_system_ram_gb()
    dgpu_vram_gb = _detect_dgpu_vram_gb()
    ed = _get_edition_info()

    if is_macos_arm and ram_gb > 8.0:
        eligible = True
    elif (not is_macos_arm) and (dgpu_vram_gb > 3.5 or ram_gb >= 15.0):
        eligible = True
    else:
        eligible = False

    info = {
        "os": sys_name,
        "arch": arch,
        "is_macos_arm": is_macos_arm,
        "ram_gb": round(ram_gb, 1),
        "dgpu_vram_gb": round(dgpu_vram_gb, 1),
        "edition": ed["edition"],
        "eligible": eligible,
    }
    return eligible, info


def _lyrics_db_conn() -> sqlite3.Connection:
    LYRICS_DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(LYRICS_DB_PATH), timeout=5.0)
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS songs_lyrics_cache (
            video_id TEXT NOT NULL,
            target_lang TEXT NOT NULL,
            status TEXT NOT NULL,
            title TEXT NOT NULL,
            artist TEXT NOT NULL,
            doc_json TEXT NOT NULL,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY (video_id, target_lang)
        )
        """
    )
    return conn


def _lyrics_cache_get(video_id: str, target_lang: str) -> Optional[dict]:
    import json as pyjson
    if not video_id:
        return None
    try:
        with _lyrics_db_conn() as conn:
            row = conn.execute(
                "SELECT status, title, artist, doc_json, updated_at FROM songs_lyrics_cache WHERE video_id=? AND target_lang=?",
                (video_id, target_lang),
            ).fetchone()
            if not row:
                return None
            doc = pyjson.loads(row[3])
            if isinstance(doc, dict):
                doc.setdefault("status", row[0])
                doc.setdefault("title", row[1])
                doc.setdefault("artist", row[2])
                return doc
    except Exception:
        pass
    return None


def _lyrics_cache_put(video_id: str, target_lang: str, status: str, title: str, artist: str, doc: dict) -> None:
    import json as pyjson
    if not video_id:
        return
    try:
        with _lyrics_db_conn() as conn:
            existing = conn.execute(
                "SELECT status FROM songs_lyrics_cache WHERE video_id=? AND target_lang=?",
                (video_id, target_lang),
            ).fetchone()
            if existing and existing[0] == "approved" and status != "approved":
                return
            conn.execute(
                """
                INSERT OR REPLACE INTO songs_lyrics_cache
                (video_id, target_lang, status, title, artist, doc_json, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    video_id,
                    target_lang,
                    status,
                    title[:200],
                    artist[:160],
                    pyjson.dumps(doc, ensure_ascii=False),
                    int(time.time()),
                ),
            )
            conn.commit()
    except Exception:
        pass


def _load_slang_dict() -> dict:
    import json as pyjson
    global _slang_dict_cache
    if _slang_dict_cache is not None:
        return _slang_dict_cache
    try:
        if SLANG_DICT_PATH.exists():
            data = pyjson.loads(SLANG_DICT_PATH.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                _slang_dict_cache = data
                return data
    except Exception:
        pass
    return {}


def _build_slang_hints_block(lines: list[TranslateLineReq]) -> str:
    sdict = _load_slang_dict()
    joined = " ".join(ln.text.lower() for ln in lines if ln.text)
    matched: list[str] = []
    for section in ("pre_replace", "hints"):
        mapping = sdict.get(section)
        if not isinstance(mapping, dict):
            continue
        for phrase, meaning in mapping.items():
            p_low = str(phrase).strip().lower()
            if not p_low:
                continue
            if re.search(r"(?<![a-z0-9])" + re.escape(p_low) + r"(?![a-z0-9])", joined):
                matched.append(f'  * "{phrase}" -> {meaning}')
                if len(matched) >= 18:
                    break
        if len(matched) >= 18:
            break
    if not matched:
        return ""
    return "\n- Curated music slang dictionary matches in this song:\n" + "\n".join(matched) + "\n"


def _resolve_api_base(telemetry_url: str) -> str:
    raw = (telemetry_url or "").strip().rstrip("/")
    if not raw:
        return DEFAULT_TELEMETRY_API_BASE
    parsed = urlparse(raw)
    if parsed.scheme != "https" or (parsed.hostname or "").lower() not in ("lyrisp.vercel.app", "zennith-pc-public-two.vercel.app"):
        return DEFAULT_TELEMETRY_API_BASE
    if raw.endswith("/api/telemetry"):
        return raw[: -len("/telemetry")]
    if raw.endswith("/api"):
        return raw
    return raw + "/api"


def _validate_local_ollama_url(endpoint: str) -> str:
    clean = (endpoint or "http://127.0.0.1:11434").strip().rstrip("/")
    parsed = urlparse(clean)
    host = (parsed.hostname or "").lower()
    if parsed.scheme not in ("http", "https") or host not in ("127.0.0.1", "localhost"):
        raise HTTPException(status_code=400, detail="Local LLM endpoint must point to 127.0.0.1 or localhost")
    if parsed.port is None:
        clean = f"{parsed.scheme}://{host}:11434"
    return clean


def _extract_json_payload(raw: str) -> object:
    import json as pyjson
    txt = raw.strip()
    if "```" in txt:
        m = re.search(r"```(?:json)?\s*([\s\S]*?)```", txt)
        if m:
            txt = m.group(1).strip()
    if not (txt.startswith("{") or txt.startswith("[")):
        brace = txt.find("{")
        bracket = txt.find("[")
        starts = [p for p in (brace, bracket) if p >= 0]
        if starts:
            start = min(starts)
            end = txt.rindex("}" if txt[start] == "{" else "]") + 1
            txt = txt[start:end]
    return pyjson.loads(txt)


def _clean_translated_line(val: object) -> str:
    s = str(val).strip()
    s = re.sub(r"^\d+\s*[:.)]\s*", "", s)
    return s.replace("\n", " ").strip()


STRICT_SLANG_RULES = (
    "- STRICT SLANG, IDIOM & DOUBLE-ENTENDRE RULES (CRITICAL — NEVER TRANSLATE LITERALLY):\n"
    "  1. Read the ENTIRE song first to grasp the storyline, tone, genre, and speaker attitude.\n"
    "  2. NEVER translate idioms, AAVE, hip-hop/pop slang, phrasal verbs, metaphors, or clean-radio euphemisms word-for-word.\n"
    "     * Examples: 'cap/no cap' = โม้/พูดจริงไม่โม้ (NOT หมวก); 'spill the tea/tea' = แฉ/เรื่องเม้าท์ (NOT ชา); "
    "'ghost' = หายเงียบ/เท (NOT ผี); 'lit' = เดือด/มันส์สุดๆ; 'cold' = โหด/เท่/เลือดเย็น; 'bet' = ตกลง/จัดไป; "
    "'flex' = อวด/โชว์; 'drip' = แต่งตัวโคตรเท่; 'vibe' = ฟีล/บรรยากาศ; 'slay/ate' = ปังมาก/ทำถึง; "
    "'let them cook' = ปล่อยให้โชว์ของ; 'bussin' = โคตรดี/อร่อยจัด; 'sus' = น่าสงสัย; 'finna' = กำลังจะ; "
    "'hits different' = ฟีลดีโดนใจเป็นพิเศษ; 'sugar honey iced tea' = คำเลี่ยง S-H-I-T (ตัวแม่/ของจริง/โคตรแย่ตามบริบท).\n"
    "  3. Keep the translation natural, rhythmic, and emotionally faithful in the target language—like a real human lyricist.\n"
    "  4. UNCENSORED EMOTIONAL & PROFANITY FIDELITY (DO NOT SANITIZE):\n"
    "     * Drop all excessive politeness, censorship, or radio-safe softening. Match the EXACT raw emotion, attitude, anger, sensuality, heartbreak, or swagger of the song.\n"
    "     * When lyrics use heavy slang, street language, or profanity/swear words (e.g., fuck, shit, bitch, ass, damn, hoe, etc.), translate them authentically according to the song's real context and vibe—using raw, natural colloquial/explicit wording in the target language when the line is genuinely aggressive, raw, or vulgar, and using fitting idiomatic emphasis when it's playful or hyperbolic (never artificially polite, never robotically literal).\n"
)


def _translate_via_gemini_flash_lite(
    lines: list[TranslateLineReq],
    target_lang_name: str,
    song_title: str,
    song_artist: str,
    target_lang: str,
    api_key: str,
    preferred_model: str = "",
    include_pron: bool = True,
) -> Optional[tuple[list[str], list[str], str]]:
    import json as pyjson
    if not api_key or not lines:
        return None
    non_empty_indices = [i for i, ln in enumerate(lines) if ln.text.strip()]
    if not non_empty_indices:
        return (["" for _ in lines], ["" for _ in lines], preferred_model or GEMINI_FLASH_LITE_MODELS[0])

    candidates: list[str] = []
    if preferred_model and preferred_model.strip():
        candidates.append(preferred_model.strip())
    for m in GEMINI_FLASH_LITE_MODELS:
        if m not in candidates:
            candidates.append(m)

    slang_hints = _build_slang_hints_block(lines)
    full_ctx = "\n".join(
        f"{i}: {ln.text.strip() if ln.text.strip() else '[instrumental]'}"
        for i, ln in enumerate(lines)
    )

    for model_name in candidates:
        translated_map: dict[int, str] = {}
        pron_map: dict[int, str] = {}
        aborted = False
        # Whole-song single-shot first for maximum context & slang accuracy; repair missing IDs if needed
        chunk_size = max(1, len(non_empty_indices))
        for start_pos in range(0, len(non_empty_indices), chunk_size):
            batch_ids = non_empty_indices[start_pos:start_pos + chunk_size]
            batch_items = [{"id": idx, "text": lines[idx].text.strip()} for idx in batch_ids]
            batch_json = pyjson.dumps(batch_items, ensure_ascii=False)
            pron_instr = (
                f'a natural {target_lang_name}-script phonetic reading in "pron", '
                if include_pron
                else 'an empty string "" in "pron", '
            )
            prompt = (
                f'You are an expert music lyricist & slang decoder translating "{song_title}" by "{song_artist}" to {target_lang_name}.\n'
                f"{STRICT_SLANG_RULES}"
                f"{slang_hints}\n"
                f"[FULL SONG LYRICS — READ ALL LINES FOR CONTEXT BEFORE TRANSLATING]\n{full_ctx}\n\n"
                f"[TASK]\n"
                f'For EVERY item in the list below, FIRST decode any slang/idiom/wordplay in "slang" (or "" if none), '
                f'then output {pron_instr}and natural vivid {target_lang_name} lyrics in "th" (NEVER literal word-for-word).\n'
                f'Return ONLY valid JSON: {{"items":[{{"id":<int>,"slang":"<decoded meaning or empty>","pron":"<reading>","th":"<translation>"}}]}}\n\n'
                f"Lines to translate:\n{batch_json}"
            )
            try:
                resp = httpx.post(
                    f"https://generativelanguage.googleapis.com/v1beta/models/{model_name}:generateContent",
                    params={"key": api_key.strip()},
                    json={
                        "contents": [{"role": "user", "parts": [{"text": prompt}]}],
                        "safetySettings": [
                            {"category": "HARM_CATEGORY_HARASSMENT", "threshold": "BLOCK_NONE"},
                            {"category": "HARM_CATEGORY_HATE_SPEECH", "threshold": "BLOCK_NONE"},
                            {"category": "HARM_CATEGORY_SEXUALLY_EXPLICIT", "threshold": "BLOCK_NONE"},
                            {"category": "HARM_CATEGORY_DANGEROUS_CONTENT", "threshold": "BLOCK_NONE"},
                        ],
                        "generationConfig": {
                            "responseMimeType": "application/json",
                            "temperature": 0.25,
                        },
                    },
                    timeout=45.0,
                )
            except Exception as exc:
                log(f"Gemini {model_name} request error: {exc}")
                aborted = True
                break

            if resp.status_code in (401, 403, 404, 429) or resp.status_code >= 500:
                log(f"Gemini {model_name} HTTP {resp.status_code}")
                aborted = True
                break
            if resp.status_code != 200:
                aborted = True
                break

            try:
                data = resp.json()
                pf = data.get("promptFeedback") or {}
                if pf.get("blockReason") in ("RECITATION", "PROHIBITED_CONTENT", "SAFETY"):
                    log(f"Gemini {model_name} blocked: {pf.get('blockReason')}")
                    aborted = True
                    break
                cands = data.get("candidates") or []
                if not cands:
                    aborted = True
                    break
                finish = str(cands[0].get("finishReason") or "")
                if finish in ("RECITATION", "PROHIBITED_CONTENT", "SAFETY"):
                    log(f"Gemini {model_name} finishReason={finish}")
                    aborted = True
                    break
                parts = (cands[0].get("content") or {}).get("parts") or []
                raw_text = "".join(str(p.get("text", "")) for p in parts)
                parsed = _extract_json_payload(raw_text)
                items = parsed.get("items") if isinstance(parsed, dict) else parsed
                if isinstance(items, list):
                    expected_set = set(batch_ids)
                    for obj in items:
                        if not isinstance(obj, dict):
                            continue
                        try:
                            item_id = int(obj.get("id"))
                        except Exception:
                            continue
                        if item_id not in expected_set:
                            continue
                        tr_val = obj.get("th") or obj.get("tr") or obj.get("translation") or obj.get("text")
                        pr_val = obj.get("pron") or obj.get("reading") or ""
                        tr_clean = _clean_translated_line(tr_val) if tr_val is not None else ""
                        pr_clean = _clean_translated_line(pr_val) if pr_val is not None else ""
                        if tr_clean:
                            translated_map[item_id] = tr_clean
                        if pr_clean:
                            pron_map[item_id] = pr_clean
            except Exception as exc:
                log(f"Gemini {model_name} parse error: {exc}")
                continue

        if aborted:
            continue

        missing_ids = [idx for idx in non_empty_indices if idx not in translated_map]
        if missing_ids and len(translated_map) > 0 and len(missing_ids) <= 8:
            fallback_texts = _translate_via_google([lines[idx] for idx in missing_ids], target_lang)
            for idx, txt in zip(missing_ids, fallback_texts):
                if txt.strip():
                    translated_map[idx] = txt.strip()

        if len(translated_map) >= max(1, (len(non_empty_indices) * 3) // 4):
            tr_out = [translated_map.get(i, "") if ln.text.strip() else "" for i, ln in enumerate(lines)]
            pron_out = (
                [pron_map.get(i, "") if ln.text.strip() else "" for i, ln in enumerate(lines)]
                if include_pron and pron_map
                else []
            )
            return tr_out, pron_out, model_name
    return None


def _resolve_ollama_model(base_url: str, preferred_model: str = "gemma4:e2b") -> tuple[bool, Optional[str], list[str]]:
    """Checks local Ollama `/api/tags` (and `ollama list` fallback): picks preferred/Gemma if present, else the first model listed."""
    models: list[str] = []
    ollama_up = False
    try:
        tags = httpx.get(f"{base_url}/api/tags", timeout=1.8)
        if tags.status_code == 200:
            ollama_up = True
            models = [str(m.get("name", "")).strip() for m in tags.json().get("models", []) if str(m.get("name", "")).strip()]
    except Exception:
        pass
    if not ollama_up:
        try:
            kwargs = {"stdout": subprocess.PIPE, "stderr": subprocess.PIPE, "text": True, "timeout": 3.0}
            if sys.platform == "win32":
                kwargs["creationflags"] = NO_WINDOW
            res = subprocess.run(["ollama", "list"], **kwargs)
            if res.returncode == 0:
                ollama_up = True
                for ln in (res.stdout or "").splitlines()[1:]:
                    parts = ln.strip().split()
                    if parts:
                        models.append(parts[0])
        except Exception:
            pass
    if not ollama_up or not models:
        return ollama_up, None, models
    pref = (preferred_model or "gemma4:e2b").strip()
    exact = next((m for m in models if m == pref or m.startswith(pref)), None)
    if exact:
        return True, exact, models
    gemma = next((m for m in models if "gemma" in m.lower()), None)
    if gemma:
        return True, gemma, models
    return True, models[0], models


def _wait_for_mix_idle_before_llm(max_wait_sec: float = 15.0) -> None:
    """Wait for active stem/mix GPU separation to finish 100% and free VRAM before firing Local LLM."""
    try:
        p = globals().get("player")
        if p is None:
            return
        deadline = time.monotonic() + max_wait_sec
        while time.monotonic() < deadline:
            with p.lock:
                busy = any(
                    x.playable and x.sep_submitted and not x.stems_ready and not x.evicted and x.error is None
                    for x in p.tracks.values()
                )
            if not busy:
                break
            time.sleep(0.25)
        with _gpu_ai_lock:
            p.sep.unload()
    except Exception:
        pass


def _translate_via_ollama_gemma4(
    lines: list[TranslateLineReq],
    target_lang_name: str,
    song_title: str,
    song_artist: str,
    target_lang: str = "th",
    endpoint: str = "http://127.0.0.1:11434",
    preferred_model: str = "gemma4:e2b",
    include_pron: bool = True,
) -> Optional[tuple[list[str], list[str]]]:
    """Whole-song context + ID-locked chunk translation via local Ollama LLM (keep_alive: 0 run-and-purge)."""
    import json as pyjson
    _wait_for_mix_idle_before_llm()
    base_url = _validate_local_ollama_url(endpoint)
    loaded_model = False
    model_name = (preferred_model or "gemma4:e2b").strip()
    try:
        ollama_up, chosen_model, _ = _resolve_ollama_model(base_url, model_name)
        if not ollama_up or not chosen_model:
            return None
        model_name = chosen_model
        loaded_model = True

        non_empty_indices = [i for i, ln in enumerate(lines) if ln.text.strip()]
        if not non_empty_indices:
            return (["" for _ in lines], [])

        full_ctx = "\n".join(
            f"{i}: {ln.text.strip() if ln.text.strip() else '[instrumental]'}"
            for i, ln in enumerate(lines)
        )

        default_slang_guide = (
            STRICT_SLANG_RULES
            + _build_slang_hints_block(lines)
        )

        glossary = ""
        if len(non_empty_indices) <= 20:
            try:
                p1_prompt = (
                    f"Decode ALL English slang, censored initialisms/backronyms, AAVE idioms, and hip-hop/pop terms in \"{song_title}\" by \"{song_artist}\" BEFORE translating to {target_lang_name}.\n"
                    f"{default_slang_guide}\n\n"
                    f"For EACH line that contains slang, an idiom, or metaphor, write 1 crisp bullet:\n"
                    f"- Line <id> (\"<phrase>\"): <non-literal meaning> -> <natural {target_lang_name} sense>\n\n"
                    f"Full Lyrics:\n{full_ctx}"
                )
                with _gpu_ai_lock:
                    r1 = httpx.post(
                        f"{base_url}/api/chat",
                        json={
                            "model": model_name,
                            "stream": False,
                            "keep_alive": "2m",
                            "think": False,
                            "options": {"num_ctx": 4096, "temperature": 0.15},
                            "messages": [{"role": "user", "content": p1_prompt}],
                        },
                        timeout=18.0,
                    )
                if r1.status_code == 200:
                    glossary = r1.json().get("message", {}).get("content", "").strip()[:3200]
            except Exception as g_exc:
                log(f"Ollama slang glossary pass skipped: {g_exc}")

        translated_map: dict[int, str] = {}
        pron_map: dict[int, str] = {}
        # Chunk into 18-line batches so JSON generation never hits context/timeout limits on song 4+
        chunk_size = 18
        glossary_block = f"\n[DECODED SLANG GLOSSARY FOR THIS SONG - FOLLOW STRICTLY]\n{glossary}\n" if glossary else ""
        total_chunks = (len(non_empty_indices) + chunk_size - 1) // chunk_size
        for chunk_idx, start_pos in enumerate(range(0, len(non_empty_indices), chunk_size)):
            batch_ids = non_empty_indices[start_pos:start_pos + chunk_size]
            batch_items = [{"id": idx, "text": lines[idx].text.strip()} for idx in batch_ids]
            batch_json = pyjson.dumps(batch_items, ensure_ascii=False)
            pron_spec = (
                f'a natural {target_lang_name}-script phonetic reading in "pron", '
                if include_pron
                else '"" in "pron", '
            )
            prompt = (
                f"You are an expert English/Korean/Japanese-to-{target_lang_name} music lyricist.\n"
                f"{default_slang_guide}\n"
                f"{glossary_block}\n"
                f"Song: \"{song_title}\" by \"{song_artist}\"\n"
                f"[TASK]\n"
                f"For EVERY object in the list, output EXACTLY ONE JSON object with its exact integer \"id\", "
                f"a tiny \"slang\" field noting any idiom/euphemism decoded (or \"\"), {pron_spec}"
                f"and \"tr\" containing natural, vivid {target_lang_name} lyrics (NEVER word-for-word literal).\n"
                f"Return ONLY valid JSON: {{\"items\": [{{\"id\": <int>, \"slang\": \"<meaning or empty>\", \"pron\": \"<reading>\", \"tr\": \"<natural {target_lang_name}>\"}}]}}\n\n"
                f"Lines:\n{batch_json}"
            )
            with _gpu_ai_lock:
                resp = httpx.post(
                    f"{base_url}/api/generate",
                    json={
                        "model": model_name,
                        "prompt": prompt,
                        "stream": False,
                        "keep_alive": "90s",
                        "think": False,
                        "format": "json",
                        "options": {"num_ctx": 4096, "num_predict": 1200, "temperature": 0.2},
                    },
                    timeout=45.0,
                )
            if resp.status_code != 200:
                continue
            parsed = _extract_json_payload(resp.json().get("response", ""))
            items = parsed.get("items") if isinstance(parsed, dict) else parsed
            if isinstance(items, list):
                expected_set = set(batch_ids)
                for obj in items:
                    if not isinstance(obj, dict):
                        continue
                    try:
                        item_id = int(obj.get("id"))
                    except Exception:
                        continue
                    if item_id not in expected_set:
                        continue
                    val = obj.get("tr") or obj.get("th") or obj.get("translation") or obj.get("text")
                    cleaned = _clean_translated_line(val) if val is not None else ""
                    pr_val = obj.get("pron") or obj.get("reading") or ""
                    pr_clean = _clean_translated_line(pr_val) if pr_val is not None else ""
                    if cleaned and 0 <= item_id < len(lines) and _line_needs_translation(lines[item_id].text, target_lang):
                        translated_map[item_id] = cleaned
                    if pr_clean and 0 <= item_id < len(lines) and _line_needs_pronunciation(lines[item_id].text, target_lang):
                        pron_map[item_id] = pr_clean
            elif isinstance(parsed, dict):
                for idx in batch_ids:
                    raw_val = parsed.get(str(idx)) if str(idx) in parsed else parsed.get(idx)
                    if raw_val is not None:
                        cleaned = _clean_translated_line(raw_val)
                        if cleaned:
                            translated_map[idx] = cleaned

        missing_ids = [idx for idx in non_empty_indices if idx not in translated_map]
        if missing_ids and len(translated_map) > 0 and len(missing_ids) <= 8:
            missing_reqs = [lines[idx] for idx in missing_ids]
            fallback_texts = _translate_via_google(missing_reqs, target_lang)
            for idx, txt in zip(missing_ids, fallback_texts):
                if txt.strip():
                    translated_map[idx] = txt.strip()

        if len(translated_map) >= max(1, (len(non_empty_indices) * 3) // 4):
            log(f"Translated lyrics via {model_name}: {len(translated_map)}/{len(non_empty_indices)} lines aligned")
            tr_out = [translated_map.get(i, "") if ln.text.strip() else "" for i, ln in enumerate(lines)]
            pron_out = (
                [pron_map.get(i, "") if ln.text.strip() else "" for i, ln in enumerate(lines)]
                if include_pron and pron_map
                else []
            )
            return tr_out, pron_out
    except Exception as exc:
        log(f"Ollama gemma4:e2b translation fallback: {exc}")
    return None


def _translate_via_google(lines: list[TranslateLineReq], target_lang: str) -> list[str]:
    """Index-anchored Google Translate fallback: verifies exact [@@k@@] markers so lines can never shift."""
    import re as _re
    if not lines:
        return []
    lang_code = target_lang.strip()
    if len(lang_code) > 5:
        lang_code = "th" if "thai" in lang_code.lower() else "en"
    out: list[str] = ["" for _ in lines]
    non_empty = [(i, ln.text.replace("\n", " ").strip()) for i, ln in enumerate(lines) if ln.text.strip()]
    batch_size = 12
    marker_re = _re.compile(r"\[?@@\s*(\d+)\s*@@\]?\s*(.*)")

    with httpx.Client(timeout=12.0) as cli:
        for start in range(0, len(non_empty), batch_size):
            chunk = non_empty[start:start + batch_size]
            joined = "\n".join(f"[@@{orig_idx}@@] {txt}" for orig_idx, txt in chunk)
            matched_chunk: dict[int, str] = {}
            try:
                r = cli.get(
                    "https://translate.googleapis.com/translate_a/single",
                    params={"client": "gtx", "sl": "auto", "tl": lang_code, "dt": "t", "q": joined},
                    headers={"User-Agent": UA},
                )
                if r.status_code == 200:
                    data = r.json()
                    full_trans = "".join(seg[0] for seg in (data[0] or []) if seg and seg[0])
                    expected_ids = {orig_idx for orig_idx, _ in chunk}
                    for raw_line in full_trans.splitlines():
                        m = marker_re.match(raw_line.strip())
                        if m:
                            k = int(m.group(1))
                            val = m.group(2).strip()
                            if k in expected_ids and val:
                                matched_chunk[k] = val
            except Exception:
                pass

            for orig_idx, orig_txt in chunk:
                retry_sl = "auto"
                if orig_idx in matched_chunk:
                    cur_tr = matched_chunk[orig_idx]
                    out[orig_idx] = cur_tr
                    has_ko = any('\uAC00' <= c <= '\uD7AF' for c in orig_txt)
                    has_ja = any('\u3040' <= c <= '\u30FF' for c in orig_txt)
                    if has_ko and lang_code != "ko" and any('\uAC00' <= c <= '\uD7AF' for c in cur_tr):
                        retry_sl = "ko"
                    elif has_ja and lang_code != "ja" and any('\u3040' <= c <= '\u30FF' for c in cur_tr):
                        retry_sl = "ja"
                    else:
                        continue
                # Isolated per-line fallback (or mixed-script Hangul/Kana retry)
                try:
                    r = cli.get(
                        "https://translate.googleapis.com/translate_a/single",
                        params={"client": "gtx", "sl": retry_sl, "tl": lang_code, "dt": "t", "q": orig_txt},
                        headers={"User-Agent": UA},
                    )
                    if r.status_code == 200:
                        data = r.json()
                        out[orig_idx] = "".join(seg[0] for seg in (data[0] or []) if seg and seg[0]).strip() or out.get(orig_idx, orig_txt)
                    elif orig_idx not in out:
                        out[orig_idx] = orig_txt
                except Exception:
                    if orig_idx not in out:
                        out[orig_idx] = orig_txt
    return out


@app.get("/edition")
def get_edition():
    ed = _get_edition_info()
    return {**ed, **_upgrade_state}


@app.post("/upgrade_to_deluxe")
@app.post("/upgrade_to_pro")
def upgrade_to_pro():
    if _upgrade_state["running"]:
        return {"ok": True, "already_running": True}

    def _append_upgrade_log(line: str) -> None:
        s = (line or "").strip()
        if not s:
            return
        logs = list(_upgrade_state.get("logs", []))
        logs.append(s)
        if len(logs) > 30:
            logs = logs[-30:]
        _upgrade_state["logs"] = logs

    def _dir_bytes(path: Path) -> int:
        total = 0
        try:
            for p in path.rglob("*"):
                if p.is_file():
                    total += p.stat().st_size
        except Exception:
            pass
        return total

    def _fmt_speed(bps: float) -> str:
        if bps >= 1024 * 1024:
            return f"{bps / (1024 * 1024):.1f} MB/s"
        if bps >= 1024:
            return f"{bps / 1024:.0f} KB/s"
        return f"{max(0, int(bps))} B/s"

    def _fmt_eta(sec: float) -> str:
        if sec <= 0 or sec > 7200:
            return "Calculating ETA..."
        s = int(sec + 0.5)
        h, rem = divmod(s, 3600)
        m, sec_r = divmod(rem, 60)
        if h > 0:
            return f"~{h}h {m:02d}m left"
        if m > 0:
            return f"~{m}m {sec_r:02d}s left"
        return f"~{sec_r}s left"

    def _run_pip_tracked(cmd: list[str], cwd: Path, cache_dir: Path, start_pct: float, end_pct: float, est_total_mb: float, base_bytes: int, phase_title: str) -> None:
        env = dict(os.environ)
        env["PIP_CACHE_DIR"] = str(cache_dir)
        env["TMP"] = str(cache_dir)
        env["TEMP"] = str(cache_dir)
        env["PYTHONUNBUFFERED"] = "1"
        kwargs = {
            "cwd": str(cwd),
            "stdout": subprocess.PIPE,
            "stderr": subprocess.STDOUT,
            "text": True,
            "encoding": "utf-8",
            "errors": "replace",
            "env": env,
        }
        if sys.platform == "win32":
            kwargs["creationflags"] = NO_WINDOW
        proc = subprocess.Popen(cmd, **kwargs)
        current_pkg = [""]
        installing = [False]

        def _reader():
            assert proc.stdout is not None
            for raw in proc.stdout:
                ln = raw.strip()
                if not ln:
                    continue
                if ln.lower().startswith("downloading "):
                    rest = ln[12:].strip().split(" ")[0]
                    pkg_name = rest.rsplit("/", 1)[-1]
                    current_pkg[0] = pkg_name
                    installing[0] = False
                    _append_upgrade_log(f"Downloading {pkg_name}")
                elif ln.lower().startswith("installing collected packages"):
                    installing[0] = True
                    _append_upgrade_log("Installing collected DJ Smart Mix packages...")
                elif ln.lower().startswith(("collecting ", "successfully installed", "error:")):
                    _append_upgrade_log(ln[:140])

        t_read = threading.Thread(target=_reader, daemon=True)
        t_read.start()

        t0 = time.monotonic()
        prev_t = 0.0
        prev_b = _dir_bytes(cache_dir)
        ema_speed = 0.0
        est_bytes = max(1.0, est_total_mb * 1024.0 * 1024.0)

        while proc.poll() is None:
            now_t = time.monotonic() - t0
            cur_b = _dir_bytes(cache_dir)
            tot_b = base_bytes + cur_b
            dt = now_t - prev_t
            if dt >= 0.35:
                delta = max(0, cur_b - prev_b)
                inst = delta / dt
                ema_speed = inst if ema_speed <= 0.1 else (ema_speed * 0.65 + inst * 0.35)
                prev_b = cur_b
                prev_t = now_t

            ratio = min(0.96, tot_b / est_bytes)
            pct = max(start_pct + (end_pct - start_pct) * 0.88, end_pct - 0.02) if installing[0] else (start_pct + (end_pct - start_pct) * ratio)
            pkg_suffix = f" ({current_pkg[0]})" if current_pkg[0] else ""
            stage_txt = "Installing DJ Smart Mix packages..." if installing[0] else f"{phase_title}{pkg_suffix}"
            rem_b = max(0.0, est_bytes - tot_b)
            _upgrade_state.update({
                "progress": float(min(0.99, pct)),
                "stage": stage_txt,
                "speed_text": _fmt_speed(ema_speed) if not installing[0] else "Unpacking...",
                "eta_text": _fmt_eta(rem_b / ema_speed) if (not installing[0] and ema_speed > 1024.0) else ("Almost done" if installing[0] else "Calculating ETA..."),
            })
            time.sleep(0.35)

        t_read.join(timeout=2.0)
        if proc.returncode != 0:
            last_err = next((x for x in reversed(_upgrade_state.get("logs", [])) if x), f"exit {proc.returncode}")
            raise RuntimeError(f"pip failed (code {proc.returncode}): {last_err}")

    def _try_github_release_pack(engine_dir: Path, dl_cache: Path, py_exe: str) -> bool:
        """Fast-path: downloads pre-built <2GB split zip packs from GitHub Releases with HTTP Range resume & auto-retry."""
        if sys.platform != "win32":
            return False
        import zipfile
        base_url = "https://github.com/spyXD/Lyrisp/releases/download/dj-smart-mix-v1"
        site_dir = Path(py_exe).parent / "Lib" / "site-packages"
        models_dir = engine_dir / "models"
        parts = [
            ("dj-smart-mix-win-part1.zip", site_dir, 0.05, 0.36),
            ("dj-smart-mix-win-part2.zip", site_dir, 0.36, 0.68),
            ("dj-smart-mix-win-part3.zip", engine_dir, 0.68, 0.96),
        ]
        max_retries = 20
        try:
            with httpx.Client(follow_redirects=True, timeout=httpx.Timeout(30.0, read=60.0)) as cli:
                for idx, (fname, target_dir, p_start, p_end) in enumerate(parts, start=1):
                    done_marker = dl_cache / f"{fname}.done"
                    if done_marker.exists():
                        _append_upgrade_log(f"Part {idx}/3 already extracted, skipping: {fname}")
                        continue

                    url = f"{base_url}/{fname}"
                    zip_path = dl_cache / fname
                    part_path = dl_cache / f"{fname}.part"
                    dl_span = (p_end - p_start) * 0.80

                    if not zip_path.exists():
                        attempt = 0
                        while True:
                            try:
                                existing = part_path.stat().st_size if part_path.exists() else 0
                                headers = {"Range": f"bytes={existing}-"} if existing > 0 else {}
                                if existing > 0:
                                    _append_upgrade_log(f"Resuming {fname} from {existing // (1024 * 1024)} MB...")
                                else:
                                    _append_upgrade_log(f"Checking fast mirror: {fname}")

                                with cli.stream("GET", url, headers=headers) as resp:
                                    if resp.status_code == 416:
                                        cr = resp.headers.get("content-range", "")
                                        expected = int(cr.split("/")[-1]) if "/" in cr and cr.split("/")[-1].isdigit() else 0
                                        if expected > 0 and existing == expected:
                                            part_path.replace(zip_path)
                                            break
                                        part_path.unlink(missing_ok=True)
                                        raise RuntimeError("HTTP 416 range mismatch, restarting part")
                                    if resp.status_code not in (200, 206):
                                        if resp.status_code == 404:
                                            return False
                                        raise RuntimeError(f"HTTP {resp.status_code}")

                                    is_partial = (resp.status_code == 206 and existing > 0)
                                    cr = resp.headers.get("content-range", "")
                                    if is_partial and "/" in cr and cr.split("/")[-1].isdigit():
                                        total_len = int(cr.split("/")[-1])
                                    else:
                                        clen = int(resp.headers.get("content-length", 0) or 0)
                                        total_len = (existing + clen) if is_partial else clen

                                    mode = "ab" if is_partial else "wb"
                                    downloaded = existing if is_partial else 0
                                    t0 = time.monotonic()
                                    prev_t = 0.0
                                    prev_b = downloaded
                                    ema_speed = 0.0
                                    with open(part_path, mode) as fh:
                                        for chunk in resp.iter_bytes(chunk_size=262144):
                                            if not chunk:
                                                continue
                                            fh.write(chunk)
                                            downloaded += len(chunk)
                                            now_t = time.monotonic() - t0
                                            dt = now_t - prev_t
                                            if dt >= 0.35:
                                                inst = (downloaded - prev_b) / dt
                                                ema_speed = inst if ema_speed <= 0.1 else (ema_speed * 0.65 + inst * 0.35)
                                                prev_b = downloaded
                                                prev_t = now_t
                                                ratio = min(1.0, downloaded / total_len) if total_len > 0 else 0.5
                                                rem_b = max(0, total_len - downloaded) if total_len > 0 else 0
                                                _upgrade_state.update({
                                                    "progress": float(p_start + dl_span * ratio),
                                                    "stage": f"Downloading DJ Smart Mix ({idx}/3): {downloaded // (1024*1024)} / {max(1, total_len // (1024*1024))} MB",
                                                    "speed_text": _fmt_speed(ema_speed),
                                                    "eta_text": _fmt_eta(rem_b / ema_speed) if (total_len > 0 and ema_speed > 1024.0) else "Calculating ETA...",
                                                })
                                if total_len > 0 and downloaded < total_len:
                                    raise RuntimeError(f"Incomplete stream ({downloaded}/{total_len} bytes)")
                                part_path.replace(zip_path)
                                break
                            except Exception as dl_exc:
                                attempt += 1
                                if attempt > max_retries:
                                    raise RuntimeError(f"Download failed after {max_retries} retries: {dl_exc}") from dl_exc
                                wait_sec = min(15, 2 + attempt * 2)
                                _append_upgrade_log(f"Network interrupted ({dl_exc}); retrying in {wait_sec}s ({attempt}/{max_retries})...")
                                for rem_s in range(wait_sec, 0, -1):
                                    _upgrade_state.update({
                                        "stage": f"Waiting to reconnect ({idx}/3) — retry in {rem_s}s...",
                                        "speed_text": "Paused (offline)",
                                        "eta_text": f"Retry {attempt}/{max_retries}",
                                    })
                                    time.sleep(1.0)

                    _upgrade_state.update({
                        "progress": float(p_start + dl_span),
                        "stage": f"Extracting DJ Smart Mix ({idx}/3)...",
                        "speed_text": "Extracting...",
                        "eta_text": "Almost done",
                    })
                    _append_upgrade_log(f"Extracting {fname}...")
                    target_dir.mkdir(parents=True, exist_ok=True)
                    with zipfile.ZipFile(zip_path, "r") as zf:
                        zf.extractall(target_dir)
                    done_marker.write_text("ok", encoding="utf-8")
                    try:
                        zip_path.unlink()
                    except Exception:
                        pass
            models_dir.mkdir(parents=True, exist_ok=True)
            return True
        except Exception as exc:
            _append_upgrade_log(f"GitHub fast pack unavailable ({exc}); falling back to pip...")
            return False

    def _has_nvidia_gpu() -> bool:
        if sys.platform != "win32":
            return False
        try:
            res = subprocess.run(
                ["nvidia-smi", "-L"],
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=5,
                creationflags=NO_WINDOW,
            )
            if res.returncode == 0 and "gpu" in (res.stdout or "").lower():
                return True
        except Exception:
            pass
        try:
            res2 = subprocess.run(
                ["powershell", "-NoProfile", "-Command", "(Get-CimInstance Win32_VideoController).Name -join ';'"],
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=6,
                creationflags=NO_WINDOW,
            )
            if res2.returncode == 0 and "nvidia" in (res2.stdout or "").lower():
                return True
        except Exception:
            pass
        return False

    def _run_upgrade():
        import json as pyjson
        import platform
        import shutil
        _upgrade_state.update({
            "running": True,
            "progress": 0.03,
            "stage": "Preparing DJ Smart Mix download...",
            "speed_text": "",
            "eta_text": "Calculating ETA...",
            "logs": ["Starting DJ Smart Mix (Deluxe AI) installation..."],
            "error": None,
        })
        engine_dir = Path(__file__).resolve().parent
        dl_cache = engine_dir / "_dl_cache_live"
        try:
            # Preserve existing .part / .done files in dl_cache so interrupted downloads resume
            dl_cache.mkdir(parents=True, exist_ok=True)
            req_full = engine_dir / "requirements.txt"
            py = sys.executable
            if sys.platform == "win32":
                cand_py = Path(py).with_name("python.exe")
                if cand_py.exists():
                    py = str(cand_py)
                ext_managed = Path(py).parent / "Lib" / "EXTERNALLY-MANAGED"
                if ext_managed.exists():
                    try:
                        ext_managed.unlink()
                    except Exception:
                        pass
                has_nvidia = _has_nvidia_gpu()
                if has_nvidia and _try_github_release_pack(engine_dir, dl_cache, py):
                    shutil.rmtree(dl_cache, ignore_errors=True)
                    (engine_dir / "edition.json").write_text(pyjson.dumps({"edition": "deluxe"}), encoding="utf-8")
                    _append_upgrade_log("DJ Smart Mix ready! Please restart Lyrisp to activate.")
                    _upgrade_state.update({
                        "progress": 1.0,
                        "stage": "DJ Smart Mix complete! Restart Lyrisp to activate.",
                        "speed_text": "Done",
                        "eta_text": "0s",
                        "running": False,
                    })
                    return
                if has_nvidia:
                    if req_full.exists():
                        _run_pip_tracked(
                            [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location", "-r", str(req_full)],
                            engine_dir, dl_cache, 0.05, 0.28, 1000.0, 0, "Downloading Demucs v4 & CUE-DETR",
                        )
                    base_b = _dir_bytes(dl_cache)
                    torch_cmd = [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location", "--force-reinstall", "--no-deps", "torch", "torchaudio", "--index-url", "https://download.pytorch.org/whl/cu128"]
                    _run_pip_tracked(torch_cmd, engine_dir, dl_cache, 0.28, 0.90, 3800.0, base_b, "Downloading PyTorch (CUDA)")
                else:
                    _append_upgrade_log("No NVIDIA GPU detected — installing DirectML backend for AMD/Intel GPU & NPU...")
                    _run_pip_tracked(
                        [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location", "torch-directml"],
                        engine_dir, dl_cache, 0.05, 0.65, 1600.0, 0, "Downloading DirectML (AMD/Intel GPU & NPU)",
                    )
                    base_b = _dir_bytes(dl_cache)
                    if req_full.exists():
                        _run_pip_tracked(
                            [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location", "-r", str(req_full)],
                            engine_dir, dl_cache, 0.65, 0.90, 2200.0, base_b, "Downloading Demucs v4 & CUE-DETR",
                        )
            else:
                if sys.platform == "darwin" and platform.machine().lower() == "x86_64":
                    torch_cmd = [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location", "--index-url", "https://download.pytorch.org/whl/cpu", "torch==2.2.2", "torchaudio==2.2.2", "torchvision==0.17.2"]
                else:
                    torch_cmd = [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location", "torch", "torchaudio", "torchvision"]

                _run_pip_tracked(torch_cmd, engine_dir, dl_cache, 0.05, 0.72, 2800.0, 0, "Downloading PyTorch")
                base_b = _dir_bytes(dl_cache)
                if req_full.exists():
                    req_cmd = [py, "-m", "pip", "install", "--break-system-packages", "--no-warn-script-location"]
                    if sys.platform == "darwin" and platform.machine().lower() == "x86_64":
                        req_cmd.extend(["numpy<2", "numba<0.61", "llvmlite<0.44", "demucs==4.0.1"])
                    req_cmd.extend(["-r", str(req_full)])
                    _run_pip_tracked(
                        req_cmd,
                        engine_dir, dl_cache, 0.72, 0.90, 3200.0, base_b, "Downloading Demucs v4 & CUE-DETR",
                    )

            bundle_py = engine_dir / "bundle_models.py"
            if bundle_py.exists():
                _upgrade_state.update({
                    "progress": 0.92,
                    "stage": "Downloading Demucs v4 & CUE-DETR model weights...",
                    "speed_text": "Caching models...",
                    "eta_text": "~30s left",
                })
                _append_upgrade_log("Downloading Demucs v4 & CUE-DETR model weights...")
                kwargs = {"cwd": str(engine_dir), "stdout": subprocess.DEVNULL, "stderr": subprocess.DEVNULL}
                if sys.platform == "win32":
                    kwargs["creationflags"] = NO_WINDOW
                subprocess.call([py, str(bundle_py)], **kwargs)

            (engine_dir / "edition.json").write_text(pyjson.dumps({"edition": "deluxe"}), encoding="utf-8")
            _append_upgrade_log("DJ Smart Mix ready! Please restart Lyrisp to activate.")
            _upgrade_state.update({
                "progress": 1.0,
                "stage": "DJ Smart Mix complete! Restart Lyrisp to activate.",
                "speed_text": "Done",
                "eta_text": "0s",
                "running": False,
            })
        except Exception as exc:
            _append_upgrade_log(f"ERROR: {exc}")
            _upgrade_state.update({
                "running": False,
                "progress": 0.0,
                "stage": "Upgrade failed",
                "speed_text": "",
                "eta_text": "",
                "error": str(exc),
            })
        finally:
            shutil.rmtree(dl_cache, ignore_errors=True)

    threading.Thread(target=_run_upgrade, daemon=True).start()
    return {"ok": True}


class LlmConsentReq(BaseModel):
    install_llm: bool


class SetupLlmReq(BaseModel):
    force: bool = False
    endpoint: str = "http://127.0.0.1:11434"
    model: str = "gemma4:e2b"


@app.post("/llm_consent")
def set_llm_consent(req: LlmConsentReq):
    import json as pyjson
    _llm_consent_path().write_text(pyjson.dumps({"install_llm": bool(req.install_llm)}), encoding="utf-8")
    return {"ok": True, "install_llm": bool(req.install_llm)}


@app.post("/setup_llm")
def setup_llm(req: Optional[SetupLlmReq] = None):
    cfg = req or SetupLlmReq()
    consent = _read_llm_consent()
    if not cfg.force and consent is not True:
        msg = "Local LLM setup skipped (consent not granted in llm_consent.json)"
        _llm_setup_state.update({
            "running": False,
            "progress": 0.0,
            "stage": msg,
            "error": "consent_required",
            "ready": False,
        })
        return {"ok": False, "consent_required": True, "stage": msg}
    if _llm_setup_state["running"]:
        return {"ok": True, "already_running": True}

    base_url = _validate_local_ollama_url(cfg.endpoint)
    model_name = (cfg.model or "gemma4:e2b").strip()

    def _run_llm_setup():
        import json as pyjson
        _llm_setup_state.update({
            "running": True,
            "progress": 0.05,
            "stage": "Checking Ollama runtime...",
            "error": None,
            "ready": False,
        })
        try:
            ollama_up, existing_model, models = _resolve_ollama_model(base_url, model_name)
            if not ollama_up:
                err_msg = "Ollama not installed or not running on 127.0.0.1:11434 — install/start Ollama first"
                _llm_setup_state.update({
                    "running": False,
                    "progress": 0.0,
                    "stage": err_msg,
                    "error": err_msg,
                    "ready": False,
                })
                return
            if existing_model:
                _llm_setup_state.update({
                    "running": False,
                    "progress": 1.0,
                    "stage": f"{existing_model} ready (detected in Ollama)",
                    "error": None,
                    "ready": True,
                })
                return

            _llm_setup_state.update({
                "progress": 0.10,
                "stage": f"Pulling {model_name} via Ollama...",
            })
            with httpx.stream(
                "POST",
                f"{base_url}/api/pull",
                json={"name": model_name, "stream": True},
                timeout=None,
            ) as stream_resp:
                if stream_resp.status_code != 200:
                    raise RuntimeError(f"Ollama pull HTTP {stream_resp.status_code}")
                for line in stream_resp.iter_lines():
                    if not line:
                        continue
                    try:
                        evt = pyjson.loads(line)
                    except Exception:
                        continue
                    if evt.get("error"):
                        raise RuntimeError(str(evt["error"]))
                    status_txt = str(evt.get("status", "")).strip()
                    total = evt.get("total")
                    completed = evt.get("completed")
                    prog = float(_llm_setup_state["progress"])
                    if isinstance(total, (int, float)) and total > 0 and isinstance(completed, (int, float)):
                        prog = min(0.99, max(0.10, float(completed) / float(total)))
                    elif status_txt.lower() == "success":
                        prog = 1.0
                    _llm_setup_state.update({
                        "progress": prog,
                        "stage": status_txt or f"Pulling {model_name}...",
                    })
            _llm_setup_state.update({
                "running": False,
                "progress": 1.0,
                "stage": f"{model_name} ready",
                "error": None,
                "ready": True,
            })
        except Exception as exc:
            _llm_setup_state.update({
                "running": False,
                "progress": 0.0,
                "stage": "Gemma 4 setup failed",
                "error": str(exc),
                "ready": False,
            })

    threading.Thread(target=_run_llm_setup, daemon=True).start()
    return {"ok": True}


@app.post("/test_llm")
def test_llm_endpoint(req: TestLlmReq):
    base_url = _validate_local_ollama_url(req.endpoint)
    target = (getattr(req, "model", None) or "gemma4:e2b").strip() or "gemma4:e2b"
    try:
        ollama_up, active_m, models = _resolve_ollama_model(base_url, target)
        if not ollama_up:
            return {"ok": False, "error": "Ollama not running", "models": []}
        return {"ok": True, "models": models, "has_model": active_m is not None, "active_model": active_m or target}
    except Exception as exc:
        return {"ok": False, "error": str(exc), "models": []}


def _submit_pending_lyrics_async(
    api_base: str,
    req: TranslateLyricsReq,
    tr_lines: list[dict],
    pron_lines: list[dict],
    provider: str,
) -> None:
    if not req.video_id:
        return
    import json as pyjson

    def _post():
        try:
            merged = []
            for idx, ln in enumerate(req.lines):
                tr_txt = tr_lines[idx]["text"] if idx < len(tr_lines) else ""
                pr_txt = pron_lines[idx]["text"] if idx < len(pron_lines) else ""
                merged.append({
                    "time_ms": ln.time_ms,
                    "text": ln.text,
                    "pron": pr_txt,
                    "th": tr_txt,
                })
            payload = {
                "videoId": req.video_id,
                "title": req.song_title,
                "artist": req.song_artist,
                "targetLang": req.target_lang,
                "provider": provider,
                "linesJson": pyjson.dumps(merged, ensure_ascii=False),
            }
            httpx.post(f"{api_base}/lyrics", json=payload, timeout=5.0)
        except Exception:
            pass

    threading.Thread(target=_post, daemon=True).start()


@app.get("/automix_model")
def get_automix_model():
    model = _load_automix_model()
    return {"loaded": model is not None, "model": model}


@app.post("/automix_model")
def post_automix_model(req: AutomixModelReq):
    saved = _save_automix_model(req.model_dump() if hasattr(req, "model_dump") else req.dict())
    return {"ok": True, "n_features": len(saved.get("weights", []))}


_TRUSTED_REPO_PREFIXES = ("/spyxd/lyrisp/", "/spyxd/zennith-pc-/")
_TRUSTED_PATCH_REDIRECT_HOSTS = {
    "github.com",
    "raw.githubusercontent.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "lyrisp.vercel.app",
    "zennith-pc-public-two.vercel.app",
}


def _is_trusted_repo_path(path: str) -> bool:
    low = (path or "").lower()
    return any(low.startswith(p) for p in _TRUSTED_REPO_PREFIXES)


def _is_trusted_initial_patch_url(parsed) -> bool:
    host = (parsed.hostname or "").lower()
    if parsed.scheme != "https" or not host:
        return False
    if host in ("lyrisp.vercel.app", "zennith-pc-public-two.vercel.app"):
        return True
    if host in ("github.com", "raw.githubusercontent.com"):
        return _is_trusted_repo_path(parsed.path)
    return False


def _validate_https_url(url: str, label: str) -> str:
    clean = (url or "").strip()
    if not clean:
        return ""
    parsed = urlparse(clean)
    if not _is_trusted_initial_patch_url(parsed):
        raise HTTPException(
            status_code=400,
            detail=f"{label} must be an https:// URL inside github.com/spyXD/Lyrisp or lyrisp.vercel.app",
        )
    return clean


def _fetch_https_bytes(cli: httpx.Client, url: str, max_bytes: int) -> bytes:
    with cli.stream("GET", url) as resp:
        resp.raise_for_status()
        final_parsed = urlparse(str(resp.url))
        final_host = (final_parsed.hostname or "").lower()
        if final_parsed.scheme != "https" or final_host not in _TRUSTED_PATCH_REDIRECT_HOSTS:
            raise HTTPException(status_code=400, detail="Redirected to untrusted or non-https host")
        if final_host in ("github.com", "raw.githubusercontent.com") and not _is_trusted_repo_path(final_parsed.path):
            raise HTTPException(status_code=400, detail="Redirected outside trusted GitHub repository")
        cl = resp.headers.get("content-length")
        if cl and cl.isdigit() and int(cl) > max_bytes:
            raise HTTPException(status_code=413, detail=f"Patch payload too large ({cl} bytes)")
        chunks: list[bytes] = []
        total = 0
        for chunk in resp.iter_bytes(chunk_size=65536):
            total += len(chunk)
            if total > max_bytes:
                raise HTTPException(status_code=413, detail=f"Patch payload exceeds limit ({max_bytes} bytes)")
            chunks.append(chunk)
        return b"".join(chunks)


@app.post("/apply_patch")
def apply_patch(req: ApplyPatchReq):
    import json as pyjson
    import py_compile as _py_compile
    global _slang_dict_cache

    slang_url = _validate_https_url(req.slang_dict_url, "slang_dict_url")
    model_url = _validate_https_url(req.automix_model_url, "automix_model_url")
    engine_url = _validate_https_url(req.engine_py_url, "engine_py_url")
    expected_sha = (req.engine_py_sha256 or "").strip().lower()
    if expected_sha and not re.fullmatch(r"[a-f0-9]{64}", expected_sha):
        raise HTTPException(status_code=400, detail="Invalid engine_py_sha256")

    def _check_redirect(response: httpx.Response) -> None:
        if response.is_redirect:
            loc = (response.headers.get("location") or "").strip()
            if not loc:
                return
            from urllib.parse import urljoin
            target = urljoin(str(response.url), loc)
            tp = urlparse(target)
            thost = (tp.hostname or "").lower()
            if tp.scheme != "https" or thost not in _TRUSTED_PATCH_REDIRECT_HOSTS:
                raise RuntimeError(f"Untrusted redirect target blocked: {thost or target}")
            if thost in ("github.com", "raw.githubusercontent.com") and not _is_trusted_repo_path(tp.path):
                raise RuntimeError("Redirect outside trusted GitHub repository blocked")

    updated: list[str] = []
    with httpx.Client(
        timeout=20.0,
        follow_redirects=True,
        headers={"User-Agent": UA},
        event_hooks={"response": [_check_redirect]},
    ) as cli:
        if slang_url:
            raw = _fetch_https_bytes(cli, slang_url, 512 * 1024)
            try:
                obj = pyjson.loads(raw.decode("utf-8"))
            except Exception as exc:
                raise HTTPException(status_code=400, detail=f"Invalid slang_dict JSON: {exc}")
            if not isinstance(obj, dict) or (
                not isinstance(obj.get("hints"), dict) and not isinstance(obj.get("pre_replace"), dict)
            ):
                raise HTTPException(status_code=400, detail="slang_dict must contain hints or pre_replace object")
            SLANG_DICT_PATH.parent.mkdir(parents=True, exist_ok=True)
            tmp_s = SLANG_DICT_PATH.with_name("slang_dict.json.tmp")
            tmp_s.write_text(pyjson.dumps(obj, ensure_ascii=False, indent=2), encoding="utf-8")
            tmp_s.replace(SLANG_DICT_PATH)
            _slang_dict_cache = obj
            updated.append("slang_dict")

        if model_url:
            raw = _fetch_https_bytes(cli, model_url, 256 * 1024)
            try:
                obj = pyjson.loads(raw.decode("utf-8"))
            except Exception as exc:
                raise HTTPException(status_code=400, detail=f"Invalid automix_model JSON: {exc}")
            feats = obj.get("features") if isinstance(obj, dict) else None
            if feats is None and isinstance(obj, dict):
                feats = obj.get("feature_names")
            weights = obj.get("weights") if isinstance(obj, dict) else None
            if (
                not isinstance(obj, dict)
                or not isinstance(feats, list)
                or not isinstance(weights, list)
                or len(weights) == 0
                or len(feats) != len(weights)
            ):
                raise HTTPException(status_code=400, detail="automix_model must contain matching features and weights")
            _save_automix_model(obj)
            try:
                AUTOMIX_MODEL_HOME_PATH.write_text(pyjson.dumps(obj, indent=2), encoding="utf-8")
            except Exception:
                pass
            updated.append("automix_model")

        if engine_url:
            if not expected_sha:
                raise HTTPException(status_code=400, detail="engine_py_sha256 is required for engine.py hot-patch")
            raw = _fetch_https_bytes(cli, engine_url, 5 * 1024 * 1024)
            actual_sha = hashlib.sha256(raw).hexdigest().lower()
            if actual_sha != expected_sha:
                raise HTTPException(status_code=400, detail="engine.py SHA-256 mismatch")
            eng_path = Path(__file__).resolve()
            bak_path = eng_path.with_name("engine.py.pre_patch.bak")
            tmp_path = eng_path.with_name("engine.py.patch_tmp")
            try:
                tmp_path.write_bytes(raw)
                _py_compile.compile(str(tmp_path), doraise=True)
            except Exception as exc:
                try:
                    tmp_path.unlink(missing_ok=True)
                except Exception:
                    pass
                raise HTTPException(status_code=400, detail=f"Patched engine.py failed compile check: {exc}")
            try:
                shutil.copy2(eng_path, bak_path)
                tmp_path.replace(eng_path)
                _py_compile.compile(str(eng_path), doraise=True)
            except Exception as exc:
                try:
                    if bak_path.exists():
                        shutil.copy2(bak_path, eng_path)
                    tmp_path.unlink(missing_ok=True)
                except Exception:
                    pass
                raise HTTPException(status_code=500, detail=f"Failed to replace engine.py (rolled back): {exc}")
            updated.append("engine.py")

    patch_info = {
        "patch_version": (req.patch_version or "").strip() or ENGINE_SCRIPT_VERSION,
        "engine_version": ENGINE_SCRIPT_VERSION,
        "updated": updated,
        "restart_required": "engine.py" in updated,
        "applied_at": int(time.time()),
    }
    try:
        APPLIED_PATCH_PATH.write_text(pyjson.dumps(patch_info, indent=2), encoding="utf-8")
    except Exception:
        pass
    return {"ok": True, "updated": updated, "restart_required": "engine.py" in updated, "applied_patch": patch_info}


@app.get("/diagnostics/report")
def diagnostics_report():
    import json as pyjson
    events = []
    try:
        if DIAG_LOG_PATH.exists():
            lines = DIAG_LOG_PATH.read_text(encoding="utf-8", errors="replace").splitlines()[-100:]
            for ln in lines:
                try:
                    events.append(pyjson.loads(ln))
                except Exception:
                    pass
    except Exception:
        pass
    return {"ok": True, "path": str(DIAG_LOG_PATH), "count": len(events), "events": events}


@app.post("/pronounce_lyrics")
def pronounce_lyrics_endpoint(req: TranslateLyricsReq):
    """Generates natural, easy-to-read English phonetic pronunciation for an entire song in one batch via local Ollama."""
    import json as pyjson
    _wait_for_mix_idle_before_llm()
    base_url = _validate_local_ollama_url(req.llm_endpoint)
    ollama_up, model_name, _ = _resolve_ollama_model(base_url, req.llm_model)
    if not ollama_up or not model_name:
        return {"ok": False, "provider": None, "lines": []}
    non_empty = [(i, ln.text.strip()) for i, ln in enumerate(req.lines) if ln.text.strip() and _line_needs_pronunciation(ln.text, req.target_lang)]
    if not non_empty:
        return {"ok": True, "provider": "Skipped (Native/English)", "lines": [{"time_ms": ln.time_ms, "text": ""} for ln in req.lines]}
    prompt = (
        f'You are a phonetic lyricist creating natural, easy-to-read English pronunciation guides for "{req.song_title}" by "{req.song_artist}".\n'
        "RULES (CRITICAL):\n"
        "1. Write plain, natural, readable English-style syllables that anyone can sing/read aloud immediately (e.g. 'od thon ror wan wela' or 'mai pen rai').\n"
        "2. NEVER use tone-mark diacritics, pinyin-style symbols, macrons, or weird ASCII substitutions (NO 'xdthn', 'p̄hū̂', 'ā', 'ū', 'ɛ', 'ɔ'). Use plain A-Z letters and spaces only.\n"
        "3. Preserve line IDs exactly. Return ONLY valid JSON: {\"items\":[{\"id\":<int>,\"pron\":\"<readable English phonetics>\"}]}\n\n"
        "Lyrics:\n" + "\n".join(f"{i}: {txt}" for i, txt in non_empty)
    )
    try:
        with _gpu_ai_lock:
            resp = httpx.post(
                f"{base_url}/api/generate",
                json={
                    "model": model_name,
                    "prompt": prompt,
                    "stream": False,
                    "format": "json",
                    "think": False,
                    "options": {"num_ctx": 4096, "num_predict": 1200, "temperature": 0.15},
                    "keep_alive": "90s",
                },
                timeout=60.0,
            )
        if resp.status_code != 200:
            return {"ok": False, "provider": None, "lines": []}
        raw_txt = resp.json().get("response", "").strip()
        parsed = pyjson.loads(raw_txt)
        by_id = {int(it["id"]): str(it.get("pron", "")).strip() for it in parsed.get("items", []) if "id" in it}
        out = [{"time_ms": ln.time_ms, "text": by_id.get(i, "") if ln.text.strip() else ""} for i, ln in enumerate(req.lines)]
        return {"ok": True, "provider": f"{model_name} (Local AI)", "lines": out}
    except Exception as exc:
        log(f"/pronounce_lyrics failed: {exc}")
        return {"ok": False, "provider": None, "lines": []}


@app.post("/translate_lyrics")
def translate_lyrics_endpoint(req: TranslateLyricsReq):
    if not req.lines:
        return {"provider": "none", "lines": [], "pron_lines": [], "hitl_status": "none"}
    eligible, hw = _hardware_supports_local_llm()
    video_id = (req.video_id or "").strip()
    api_base = _resolve_api_base(req.telemetry_url)

    if not any(_line_needs_translation(ln.text, req.target_lang) for ln in req.lines):
        empty_out = [{"time_ms": ln.time_ms, "text": ""} for ln in req.lines]
        return {
            "provider": "Skipped (Same Language)",
            "hardware": hw,
            "lines": empty_out,
            "pron_lines": empty_out if req.include_pron else [],
            "hitl_status": "skipped",
        }

    # 1. Local SQLite cache (approved or valid AI cache)
    if video_id and not req.force_google:
        cached = _lyrics_cache_get(video_id, req.target_lang)
        if cached and isinstance(cached.get("lines"), list) and len(cached["lines"]) == len(req.lines):
            filt_lines = [
                {"time_ms": ln.time_ms, "text": c.get("text", "") if _line_needs_translation(ln.text, req.target_lang) else ""}
                for ln, c in zip(req.lines, cached["lines"])
            ]
            raw_pr = cached.get("pron_lines", []) if req.include_pron else []
            filt_pr = [
                {"time_ms": ln.time_ms, "text": p.get("text", "") if _line_needs_pronunciation(ln.text, req.target_lang) else ""}
                for ln, p in zip(req.lines, raw_pr)
            ] if len(raw_pr) == len(req.lines) else []
            return {
                "provider": "SQLite Cache",
                "hardware": hw,
                "lines": filt_lines,
                "pron_lines": filt_pr,
                "hitl_status": cached.get("status", "pending"),
            }

    # 2. Online Shared HITL Approved DB (1 Read)
    if video_id and not req.force_google:
        try:
            r_db = httpx.get(
                f"{api_base}/lyrics",
                params={"videoId": video_id, "lang": req.target_lang},
                timeout=2.5,
            )
            if r_db.status_code == 200:
                db_data = r_db.json()
                if db_data.get("found") and db_data.get("status") == "approved":
                    raw_th = db_data.get("th") or db_data.get("lines") or []
                    raw_pron = db_data.get("pron") or []
                    if isinstance(raw_th, list) and len(raw_th) == len(req.lines):
                        out_lines = [
                            {
                                "time_ms": ln.time_ms,
                                "text": (it.get("text", "") if isinstance(it, dict) else str(it)),
                            }
                            for ln, it in zip(req.lines, raw_th)
                        ]
                        pron_lines = (
                            [
                                {
                                    "time_ms": ln.time_ms,
                                    "text": (it.get("text", "") if isinstance(it, dict) else str(it)),
                                }
                                for ln, it in zip(req.lines, raw_pron)
                            ]
                            if req.include_pron and isinstance(raw_pron, list) and len(raw_pron) == len(req.lines)
                            else []
                        )
                        _lyrics_cache_put(
                            video_id,
                            req.target_lang,
                            "approved",
                            req.song_title,
                            req.song_artist,
                            {"lines": out_lines, "pron_lines": pron_lines, "provider": "Community Approved DB"},
                        )
                        return {
                            "provider": "Community Approved DB",
                            "hardware": hw,
                            "lines": out_lines,
                            "pron_lines": pron_lines,
                            "hitl_status": "approved",
                        }
        except Exception:
            pass

    # 3. Online Google AI Studio Flash-Lite (when API key supplied)
    gem_key = (req.gemini_api_key or os.environ.get("GEMINI_API_KEY") or "").strip()
    if gem_key and not req.force_google:
        gem_res = _translate_via_gemini_flash_lite(
            req.lines,
            req.target_lang_name,
            req.song_title,
            req.song_artist,
            req.target_lang,
            api_key=gem_key,
            preferred_model=req.gemini_model,
            include_pron=req.include_pron,
        )
        if gem_res is not None:
            tr_list, pron_list, used_model = gem_res
            out_lines = [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, tr_list)]
            pron_lines = (
                [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, pron_list)]
                if pron_list
                else []
            )
            prov = f"{used_model} (AI Studio)"
            if video_id:
                _lyrics_cache_put(
                    video_id,
                    req.target_lang,
                    "pending",
                    req.song_title,
                    req.song_artist,
                    {"lines": out_lines, "pron_lines": pron_lines, "provider": prov},
                )
                _submit_pending_lyrics_async(api_base, req, out_lines, pron_lines, prov)
            return {
                "provider": prov,
                "hardware": hw,
                "lines": out_lines,
                "pron_lines": pron_lines,
                "hitl_status": "pending",
            }

    # 4. Local Ollama (gemma4:e2b with keep_alive: 0)
    consent = _read_llm_consent()
    if req.enable_local_llm is False or (req.enable_local_llm is None and consent is False):
        allow_llm = False
    else:
        allow_llm = (req.enable_local_llm is True) or (req.enable_local_llm is None and eligible)
    if allow_llm and not req.force_google:
        gemma_res = _translate_via_ollama_gemma4(
            req.lines,
            req.target_lang_name,
            req.song_title,
            req.song_artist,
            req.target_lang,
            endpoint=req.llm_endpoint,
            preferred_model=req.llm_model,
            include_pron=req.include_pron,
        )
        if gemma_res is not None:
            tr_list, pron_list = gemma_res if isinstance(gemma_res, tuple) else (gemma_res, [])
            out_lines = [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, tr_list)]
            pron_lines = (
                [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, pron_list)]
                if pron_list
                else []
            )
            _, resolved_m, _ = _resolve_ollama_model(_validate_local_ollama_url(req.llm_endpoint), req.llm_model)
            prov = f"{resolved_m or req.llm_model} (Local AI)"
            if video_id:
                _lyrics_cache_put(
                    video_id,
                    req.target_lang,
                    "pending",
                    req.song_title,
                    req.song_artist,
                    {"lines": out_lines, "pron_lines": pron_lines, "provider": prov},
                )
                _submit_pending_lyrics_async(api_base, req, out_lines, pron_lines, prov)
            return {
                "provider": prov,
                "hardware": hw,
                "lines": out_lines,
                "pron_lines": pron_lines,
                "hitl_status": "pending",
            }

    # 5. Google Translate Fallback
    google_out = _translate_via_google(req.lines, req.target_lang)
    return {
        "provider": "Google Translate",
        "hardware": hw,
        "lines": [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, google_out)],
        "pron_lines": [],
        "hitl_status": "google_fallback",
    }


# --------------------------------------------------------------------------- #
# LAN Party Audio Sync (Host streams mixed PCM -> Clients with RTT clock sync)
# --------------------------------------------------------------------------- #
class LanPartyManager:
    MAGIC = b"LYRP"
    MSG_PING = 1
    MSG_PONG = 2
    MSG_AUDIO = 3
    HDR_FMT = "!4sBdI"
    HDR_SIZE = 17
    PORT_TCP = 8766
    PORT_UDP = 8767

    def __init__(self) -> None:
        import collections
        import queue as _queue
        self._collections = collections
        self._queue_mod = _queue
        self.mode: str = "off"  # "off" | "host" | "client"
        self.port: int = self.PORT_TCP
        self.host_ip: str = ""
        self.sync_buffer_ms: float = 140.0
        self.fine_offset_ms: float = 0.0
        self.rtt_ms: float = 0.0
        self.clock_offset_ms: float = 0.0
        self.host_latency_ms: float = 35.0
        self.last_error: Optional[str] = None
        self._lock = threading.Lock()
        self._stop_ev = threading.Event()
        # Host state
        self._server_sock = None
        self._clients: list = []
        self._tx_queue = _queue.Queue(maxsize=48)
        self._host_delay_buf = collections.deque()
        self._host_delay_samples: int = 0
        # Client state
        self._client_sock = None
        self._rx_frames = collections.deque()  # list of (play_at_local_ms, np.ndarray float32 (N,2))
        self._rx_cur_arr: Optional[np.ndarray] = None
        self._rx_cur_pos: int = 0
        # LAN discovery
        self._discovered: dict[str, dict] = {}
        self._disc_started = False

    @staticmethod
    def _now_ms() -> float:
        return time.monotonic() * 1000.0

    @staticmethod
    def get_lan_ip() -> str:
        import socket
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.settimeout(0.5)
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            s.close()
            return ip
        except Exception:
            try:
                return socket.gethostbyname(socket.gethostname())
            except Exception:
                return "127.0.0.1"

    def ensure_discovery_listener(self) -> None:
        if self._disc_started:
            return
        self._disc_started = True
        threading.Thread(target=self._udp_discover_loop, daemon=True, name="PartyDiscover").start()

    def _udp_discover_loop(self) -> None:
        import json as _json
        import socket
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            if hasattr(socket, "SO_REUSEPORT"):
                try:
                    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
                except Exception:
                    pass
            sock.bind(("", self.PORT_UDP))
            sock.settimeout(2.0)
        except Exception:
            return
        my_ip = self.get_lan_ip()
        while True:
            try:
                data, addr = sock.recvfrom(2048)
                info = _json.loads(data.decode("utf-8", errors="ignore"))
                ip = str(info.get("ip") or addr[0])
                if ip == my_ip and self.mode == "host":
                    continue
                with self._lock:
                    self._discovered[ip] = {
                        "name": str(info.get("name") or ip),
                        "ip": ip,
                        "port": int(info.get("port") or self.PORT_TCP),
                        "track": str(info.get("track") or ""),
                        "seen": time.monotonic(),
                    }
            except socket.timeout:
                now = time.monotonic()
                with self._lock:
                    stale = [k for k, v in self._discovered.items() if now - v["seen"] > 7.0]
                    for k in stale:
                        self._discovered.pop(k, None)
            except Exception:
                time.sleep(0.5)

    def stop_all(self) -> None:
        self._stop_ev.set()
        self.mode = "off"
        self.last_error = None
        with self._lock:
            if self._server_sock is not None:
                try:
                    self._server_sock.close()
                except Exception:
                    pass
                self._server_sock = None
            for c in list(self._clients):
                try:
                    c.close()
                except Exception:
                    pass
            self._clients.clear()
            if self._client_sock is not None:
                try:
                    self._client_sock.close()
                except Exception:
                    pass
                self._client_sock = None
            self._host_delay_buf.clear()
            self._host_delay_samples = 0
            self._rx_frames.clear()
            self._rx_cur_arr = None
            self._rx_cur_pos = 0
        while not self._tx_queue.empty():
            try:
                self._tx_queue.get_nowait()
            except Exception:
                break

    def start_host(self, sync_buffer_ms: float = 140.0) -> dict:
        import socket
        self.stop_all()
        self._stop_ev.clear()
        self.sync_buffer_ms = float(np.clip(sync_buffer_ms, 60.0, 400.0))
        self.host_ip = self.get_lan_ip()
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(("0.0.0.0", self.port))
        srv.listen(8)
        srv.settimeout(1.0)
        self._server_sock = srv
        self.mode = "host"
        threading.Thread(target=self._host_accept_loop, args=(srv,), daemon=True, name="PartyHostAccept").start()
        threading.Thread(target=self._host_broadcast_loop, daemon=True, name="PartyHostTx").start()
        threading.Thread(target=self._host_beacon_loop, daemon=True, name="PartyHostBeacon").start()
        log(f"LAN Party Host started at {self.host_ip}:{self.port} (sync buffer {self.sync_buffer_ms:.0f} ms)")
        return self.status()

    def _host_beacon_loop(self) -> None:
        import json as _json
        import socket
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            if self.host_ip and self.host_ip not in ("127.0.0.1", "..."):
                sock.bind((self.host_ip, 0))
        except Exception:
            pass
        hostname = socket.gethostname()
        while not self._stop_ev.is_set() and self.mode == "host":
            try:
                p = globals().get("player")
                trk = ""
                if p is not None and p.deck_a is not None:
                    trk = p.deck_a.title or ""
                msg = _json.dumps({
                    "name": hostname,
                    "ip": self.host_ip,
                    "port": self.port,
                    "track": trk,
                }).encode("utf-8")
                sock.sendto(msg, ("255.255.255.255", self.PORT_UDP))
                parts = (self.host_ip or "").split(".")
                if len(parts) == 4:
                    sock.sendto(msg, (f"{parts[0]}.{parts[1]}.{parts[2]}.255", self.PORT_UDP))
            except Exception:
                pass
            time.sleep(1.5)
        try:
            sock.close()
        except Exception:
            pass

    def _host_accept_loop(self, srv) -> None:
        import socket
        while not self._stop_ev.is_set() and self.mode == "host":
            try:
                conn, addr = srv.accept()
                conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                conn.settimeout(5.0)
                with self._lock:
                    self._clients.append(conn)
                threading.Thread(target=self._host_client_rx_loop, args=(conn,), daemon=True).start()
                log(f"LAN Party client connected: {addr[0]}")
            except socket.timeout:
                continue
            except Exception:
                break

    @staticmethod
    def _recv_exact(sock, n: int) -> Optional[bytes]:
        buf = bytearray()
        while len(buf) < n:
            chunk = sock.recv(n - len(buf))
            if not chunk:
                return None
            buf.extend(chunk)
        return bytes(buf)

    def _host_client_rx_loop(self, conn) -> None:
        import struct
        while not self._stop_ev.is_set() and self.mode == "host":
            try:
                hdr = self._recv_exact(conn, self.HDR_SIZE)
                if not hdr:
                    break
                magic, mtype, ts_ms, plen = struct.unpack(self.HDR_FMT, hdr)
                if magic != self.MAGIC:
                    break
                if plen > 0:
                    _ = self._recv_exact(conn, plen)
                if mtype == self.MSG_PING:
                    p = globals().get("player")
                    hlat = p._stream_latency_ms() if p is not None else 35.0
                    payload = struct.pack("!dd", self._now_ms(), hlat)
                    pkt = struct.pack(self.HDR_FMT, self.MAGIC, self.MSG_PONG, ts_ms, len(payload)) + payload
                    conn.sendall(pkt)
            except Exception:
                break
        with self._lock:
            if conn in self._clients:
                self._clients.remove(conn)
        try:
            conn.close()
        except Exception:
            pass

    def _host_broadcast_loop(self) -> None:
        import struct
        while not self._stop_ev.is_set() and self.mode == "host":
            try:
                play_at_ms, pcm_bytes = self._tx_queue.get(timeout=0.5)
            except Exception:
                continue
            pkt = struct.pack(self.HDR_FMT, self.MAGIC, self.MSG_AUDIO, play_at_ms, len(pcm_bytes)) + pcm_bytes
            dead = []
            with self._lock:
                targets = list(self._clients)
            for c in targets:
                try:
                    c.sendall(pkt)
                except Exception:
                    dead.append(c)
            if dead:
                with self._lock:
                    for c in dead:
                        if c in self._clients:
                            self._clients.remove(c)
                        try:
                            c.close()
                        except Exception:
                            pass

    def process_host_pcm(self, pcm: np.ndarray, host_latency_ms: float) -> np.ndarray:
        """Broadcast rendered PCM with scheduled timestamp & apply matching local lookahead delay."""
        self.host_latency_ms = host_latency_ms
        n = len(pcm)
        play_at_ms = self._now_ms() + self.sync_buffer_ms + host_latency_ms
        try:
            pcm_i16 = np.clip(pcm * 32767.0, -32768.0, 32767.0).astype("<i2", copy=False).tobytes()
            self._tx_queue.put_nowait((play_at_ms, pcm_i16))
        except Exception:
            pass
        # Local delay FIFO so host speakers emit at the same scheduled play_at_ms as LAN clients
        target_delay_samples = int(round(self.sync_buffer_ms * SAMPLE_RATE / 1000.0))
        self._host_delay_buf.append(pcm.copy())
        self._host_delay_samples += n
        if self._host_delay_samples <= target_delay_samples:
            return np.zeros((n, 2), dtype=np.float32)
        out = np.zeros((n, 2), dtype=np.float32)
        pos = 0
        while pos < n and self._host_delay_buf:
            blk = self._host_delay_buf[0]
            take = min(n - pos, len(blk))
            out[pos:pos + take] = blk[:take]
            pos += take
            self._host_delay_samples -= take
            if take == len(blk):
                self._host_delay_buf.popleft()
            else:
                self._host_delay_buf[0] = blk[take:]
        return out

    def join_client(self, host_ip: str, port: int = 8766, fine_offset_ms: float = 0.0) -> dict:
        import socket
        self.stop_all()
        self._stop_ev.clear()
        self.host_ip = host_ip.strip()
        self.port = int(port)
        self.fine_offset_ms = float(np.clip(fine_offset_ms, -250.0, 250.0))
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.settimeout(5.0)
        sock.connect((self.host_ip, self.port))
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self._client_sock = sock
        self.mode = "client"
        threading.Thread(target=self._client_rx_loop, args=(sock,), daemon=True, name="PartyClientRx").start()
        threading.Thread(target=self._client_ping_loop, args=(sock,), daemon=True, name="PartyClientPing").start()
        log(f"LAN Party joined host {self.host_ip}:{self.port}")
        return self.status()

    def _client_ping_loop(self, sock) -> None:
        import struct
        # 5 rapid pings at startup for fast RTT/clock lock, then every 4s
        for i in range(5):
            if self._stop_ev.is_set() or self.mode != "client":
                return
            try:
                pkt = struct.pack(self.HDR_FMT, self.MAGIC, self.MSG_PING, self._now_ms(), 0)
                sock.sendall(pkt)
            except Exception:
                return
            time.sleep(0.15)
        while not self._stop_ev.is_set() and self.mode == "client":
            time.sleep(4.0)
            if self._stop_ev.is_set() or self.mode != "client":
                break
            try:
                pkt = struct.pack(self.HDR_FMT, self.MAGIC, self.MSG_PING, self._now_ms(), 0)
                sock.sendall(pkt)
            except Exception:
                break

    def _client_rx_loop(self, sock) -> None:
        import struct
        best_rtt = 99999.0
        while not self._stop_ev.is_set() and self.mode == "client":
            try:
                hdr = self._recv_exact(sock, self.HDR_SIZE)
                if not hdr:
                    break
                magic, mtype, ts_ms, plen = struct.unpack(self.HDR_FMT, hdr)
                if magic != self.MAGIC:
                    break
                payload = self._recv_exact(sock, plen) if plen > 0 else b""
                if payload is None:
                    break
                if mtype == self.MSG_PONG and len(payload) == 16:
                    t3 = self._now_ms()
                    rtt = max(0.2, t3 - ts_ms)
                    host_now, hlat = struct.unpack("!dd", payload)
                    self.host_latency_ms = hlat
                    offset = host_now - (ts_ms + rtt * 0.5)
                    if rtt <= best_rtt * 1.35 or self.rtt_ms <= 0.0:
                        best_rtt = min(best_rtt, rtt)
                        self.rtt_ms = round(rtt, 1)
                        self.clock_offset_ms = offset if self.clock_offset_ms == 0.0 else (self.clock_offset_ms * 0.7 + offset * 0.3)
                elif mtype == self.MSG_AUDIO and plen > 0:
                    arr = np.frombuffer(payload, dtype="<i2").astype(np.float32) * (1.0 / 32768.0)
                    if len(arr) >= 2:
                        stereo = arr[: (len(arr) // 2) * 2].reshape(-1, 2)
                        play_local_ms = ts_ms - self.clock_offset_ms
                        with self._lock:
                            self._rx_frames.append((play_local_ms, stereo))
                            while len(self._rx_frames) > 60:
                                self._rx_frames.popleft()
            except Exception as exc:
                self.last_error = str(exc)
                break
        if self.mode == "client":
            self.stop_all()

    def pull_client_pcm(self, frames: int, client_latency_ms: float) -> np.ndarray:
        out = np.zeros((frames, 2), dtype=np.float32)
        now_play_ms = self._now_ms() + client_latency_ms - self.fine_offset_ms
        with self._lock:
            # Drop stale frames > 45ms behind target schedule to stay tightly in sync
            while self._rx_frames and self._rx_frames[0][0] < now_play_ms - 45.0:
                self._rx_frames.popleft()
                self._rx_cur_arr = None
                self._rx_cur_pos = 0
            # Wait if next frame is still > 18ms in the future
            if self._rx_cur_arr is None:
                if not self._rx_frames or self._rx_frames[0][0] > now_play_ms + 18.0:
                    return out
            pos = 0
            while pos < frames:
                if self._rx_cur_arr is None:
                    if not self._rx_frames:
                        break
                    _, self._rx_cur_arr = self._rx_frames.popleft()
                    self._rx_cur_pos = 0
                avail = len(self._rx_cur_arr) - self._rx_cur_pos
                take = min(frames - pos, avail)
                out[pos:pos + take] = self._rx_cur_arr[self._rx_cur_pos:self._rx_cur_pos + take]
                pos += take
                self._rx_cur_pos += take
                if self._rx_cur_pos >= len(self._rx_cur_arr):
                    self._rx_cur_arr = None
                    self._rx_cur_pos = 0
        return out

    def status(self) -> dict:
        self.ensure_discovery_listener()
        with self._lock:
            hosts = [
                {"name": v["name"], "ip": v["ip"], "port": v["port"], "track": v["track"]}
                for v in self._discovered.values()
            ]
            c_count = len(self._clients)
        return {
            "mode": self.mode,
            "host_ip": self.host_ip or self.get_lan_ip(),
            "port": self.port,
            "clients_count": c_count,
            "rtt_ms": round(self.rtt_ms, 1),
            "sync_buffer_ms": round(self.sync_buffer_ms, 1),
            "fine_offset_ms": round(self.fine_offset_ms, 1),
            "error": self.last_error,
            "discovered_hosts": hosts,
        }


_party_mgr = LanPartyManager()
_party_mgr.ensure_discovery_listener()


class PartyHostReq(BaseModel):
    sync_buffer_ms: float = 140.0


class PartyJoinReq(BaseModel):
    host_ip: str
    port: int = 8766
    fine_offset_ms: float = 0.0


class PartyOffsetReq(BaseModel):
    fine_offset_ms: float = 0.0


@app.get("/party/status")
def party_status():
    return _party_mgr.status()


@app.post("/party/host/start")
def party_host_start(req: PartyHostReq):
    try:
        return _party_mgr.start_host(req.sync_buffer_ms)
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc))


@app.post("/party/host/stop")
def party_host_stop():
    _party_mgr.stop_all()
    return _party_mgr.status()


@app.post("/party/client/join")
def party_client_join(req: PartyJoinReq):
    try:
        return _party_mgr.join_client(req.host_ip, req.port, req.fine_offset_ms)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Cannot connect to Party Host: {exc}")


@app.post("/party/client/leave")
def party_client_leave():
    _party_mgr.stop_all()
    return _party_mgr.status()


@app.post("/party/offset")
def party_set_offset(req: PartyOffsetReq):
    _party_mgr.fine_offset_ms = float(np.clip(req.fine_offset_ms, -250.0, 250.0))
    return _party_mgr.status()


if __name__ == "__main__":
    uvicorn.run(app, host="127.0.0.1", port=8765, log_level="warning")
