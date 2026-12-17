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
import os
import shutil
import subprocess
import sys
import threading
import time
import warnings

os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")
warnings.filterwarnings("ignore", category=UserWarning)
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Optional
from urllib.parse import parse_qs, urlparse

import httpx
import numpy as np
import sounddevice as sd
import torch
import uvicorn
from fastapi import FastAPI, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel
from scipy.signal import sosfilt, sosfilt_zi

SAMPLE_RATE = 44100
BLOCK_SIZE = 1024
CACHE_DIR = Path(__file__).parent / "cache"
CACHE_DIR.mkdir(parents=True, exist_ok=True)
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
def _cached_file(key: str) -> Optional[Path]:
    for p in glob.glob(str(CACHE_DIR / f"{key}.*")):
        if not p.endswith((".part", ".ytdl", ".tmp")) and os.path.getsize(p) > 8192:
            return Path(p)
    return None


def _download_direct(url: str, dest: Path) -> None:
    """Parallel 2 MB ranged requests (with single-GET 200 fallback) — avoids YouTube's per-connection throttle."""
    q = parse_qs(urlparse(url).query)
    total = int(q["clen"][0]) if "clen" in q else None
    with httpx.Client(timeout=25, follow_redirects=True, headers={"User-Agent": UA}) as c:
        if total is None:
            r = c.get(url, headers={"Range": "bytes=0-0"})
            if r.status_code == 200 and len(r.content) > 8192:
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
            if len(r_full.content) <= 8192:
                raise RuntimeError("unknown content length")
            tmp = dest.with_suffix(".tmp")
            tmp.write_bytes(r_full.content)
            tmp.replace(dest)
            return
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


def _download_ytdlp(video_id: str, source: str, key: str) -> Path:
    target = source if "youtube.com" in source or "youtu.be" in source else (
        f"https://www.youtube.com/watch?v={video_id}" if video_id else f"ytsearch1:{source}"
    )
    target = target.replace("music.youtube.com", "www.youtube.com")
    out_tmpl = str(CACHE_DIR / f"{key}.%(ext)s")
    attempts = [
        ["--extractor-args", "youtube:player_client=android_vr,ios,tv_embedded,web", "--force-ipv4"],
        ["--extractor-args", "youtube:player_client=web_creator,mweb,web"],
    ]
    last_err = ""
    for extra in attempts:
        cmd = [
            sys.executable, "-m", "yt_dlp",
            "-f", "bestaudio/best",
            "--no-playlist", "--quiet", "--no-warnings",
            "--retries", "2",
            "--socket-timeout", "15",
            *extra,
            "--ffmpeg-location", ffmpeg_exe(),
            "-o", out_tmpl,
            target,
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=40, creationflags=NO_WINDOW)
        path = _cached_file(key)
        if res.returncode == 0 and path is not None:
            return path
        last_err = (res.stderr or res.stdout or "unknown error")[-300:]
    raise RuntimeError(f"yt-dlp failed: {last_err}")


def fetch_audio(video_id: str, source: str, force_refresh: bool = False) -> Path:
    key = hashlib.sha256((video_id or source).encode()).hexdigest()[:16]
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
    if source.startswith("http") and "googlevideo.com" in source:
        dest = CACHE_DIR / f"{key}.audio"
        try:
            t0 = time.time()
            _download_direct(source, dest)
            log(f"direct download {dest.stat().st_size / 1e6:.1f} MB in {time.time() - t0:.1f}s")
            return dest
        except Exception as exc:
            log(f"direct download failed ({exc}); falling back to yt-dlp")
            try:
                if dest.exists():
                    dest.unlink()
            except Exception:
                pass
    t0 = time.time()
    path = _download_ytdlp(video_id, source, key)
    log(f"yt-dlp download in {time.time() - t0:.1f}s")
    return path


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
def detect_best_device() -> tuple[object, str]:
    """
    Hardware priority lock:
    1. dGPU / eGPU (NVIDIA CUDA)
    2. Apple Silicon GPU (MPS)
    3. NPU (Intel OpenVINO / DirectML)
    4. iGPU (Windows DirectML)
    5. CPU fallback (e.g., Intel MacBook Pro 2017)
    """
    if torch.cuda.is_available():
        name = torch.cuda.get_device_name(0)
        return "cuda", f"CUDA ({name})"
    if hasattr(torch.backends, "mps") and torch.backends.mps.is_available():
        return "mps", "MPS (Apple Silicon)"
    # Try DirectML (covers AMD/Intel eGPU, iGPU, and DirectML-capable accelerators on Windows)
    try:
        import torch_directml  # type: ignore

        dml = torch_directml.device()
        dml_name = torch_directml.device_name(0) if hasattr(torch_directml, "device_name") else "iGPU/eGPU"
        return dml, f"DirectML ({dml_name})"
    except Exception:
        pass
    # Detect OpenVINO NPU presence for diagnostics (Demucs falls back to CPU unless exported)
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
        from demucs.apply import apply_model

        model = self.model()
        wav = torch.from_numpy(np.ascontiguousarray(mix.T))  # (2, n)
        ref = wav.mean(0)
        mean, std = ref.mean(), ref.std() + 1e-8
        wav = (wav - mean) / std
        is_gpu = str(self.device) != "cpu"
        with self._lock, torch.inference_mode():
            out = apply_model(
                model, wav.unsqueeze(0).to(self.device),
                shifts=0, split=True, overlap=0.25 if is_gpu else 0.1, progress=False,
            )[0]
        out = (out * std + mean).cpu().numpy()
        if str(self.device) == "cuda":
            torch.cuda.empty_cache()
        return {name: np.ascontiguousarray(out[i].T, dtype=np.float32)
                for i, name in enumerate(model.sources)}


def analyze_beats(mix: np.ndarray) -> tuple[float, np.ndarray]:
    import librosa

    mono = mix[::2].mean(axis=1)  # 22050 Hz mono
    tempo, beats = librosa.beat.beat_track(y=mono, sr=SAMPLE_RATE // 2, units="time")
    bpm = float(np.atleast_1d(tempo)[0]) if np.size(tempo) else 0.0
    return bpm, np.asarray(beats, dtype=np.float32)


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

    def _ensure_loaded(self):
        with self._lock:
            if self._model is None:
                from transformers import DetrForObjectDetection, DetrImageProcessor

                log(f"loading CUE-DETR ({self.MODEL_ID}) on {self.device}...")
                proc = DetrImageProcessor.from_pretrained(self.PROCESSOR_ID, revision=self.PROCESSOR_REV)
                mdl = DetrForObjectDetection.from_pretrained(self.MODEL_ID, revision=self.MODEL_REV)
                mdl.to(self.device).eval()
                self._processor = proc
                self._model = mdl
                self.available = True
            return self._processor, self._model

    def detect_cues(self, mix: np.ndarray, sensitivity: float = 0.58, radius: int = 16) -> list[float]:
        import librosa
        from matplotlib import cm
        from PIL import Image
        from scipy.signal import find_peaks

        processor, model = self._ensure_loaded()
        y = np.ascontiguousarray(mix[::2].mean(axis=1), dtype=np.float32)  # 22050 Hz mono
        if len(y) < 22050 * 15:
            return []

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
        batch_size = 32  # keeps VRAM/RAM tiny (8 GB MacBook safe)
        with self._lock, torch.inference_mode():
            for b0 in range(0, len(images), batch_size):
                batch_imgs = images[b0:b0 + batch_size]
                batch_borders = borders[b0:b0 + batch_size]
                enc = processor.preprocess(batch_imgs, do_resize=False, return_tensors="pt")
                pv = enc["pixel_values"].to(self.device)
                outputs = model(pv)
                preds = processor.post_process_object_detection(outputs, 0.0, [(128, self.W_WIN)] * pv.shape[0])
                for p, border in zip(preds, batch_borders):
                    sc = p["scores"].detach().cpu().tolist()
                    bx = p["boxes"].detach().cpu()
                    centers = ((bx[:, 0] + bx[:, 2]) // 2 + border).long().tolist()
                    scores_all.extend(sc)
                    pos_all.extend(centers)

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


def warmup(sep: StemSeparator, cue_detr: CueDetrDetector) -> None:
    """Load Demucs + CUE-DETR + JIT-compile librosa at startup, not on the first song."""
    try:
        sep.model()
        sep.separate(np.zeros((SAMPLE_RATE * 2, 2), dtype=np.float32))
        analyze_beats(np.random.default_rng(0).standard_normal((SAMPLE_RATE * 4, 2)).astype(np.float32) * 0.1)
        cue_detr._ensure_loaded()
        log("warm-up done (Demucs v4 + CUE-DETR ready)")
    except Exception as exc:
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


# --------------------------------------------------------------------------- #
# Player
# --------------------------------------------------------------------------- #
@dataclass
class Track:
    track_id: str
    title: str = ""
    artist: str = ""
    mix: np.ndarray = field(default_factory=lambda: EMPTY)
    stems: Optional[Dict[str, np.ndarray]] = None
    playable: bool = False
    stems_ready: bool = False
    stem_blend: float = 0.0
    evicted: bool = False
    bpm: float = 0.0
    beats: np.ndarray = field(default_factory=lambda: np.zeros(0, dtype=np.float32))
    cues_sec: list[float] = field(default_factory=list)
    cue_source: str = "beat"
    duration_sec: float = 0.0
    intro_cue: int = 0
    outro_cue: int = 0
    error: Optional[str] = None

    @property
    def num_samples(self) -> int:
        return len(self.mix)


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
        self.vocal_volume = 1.0
        self.master_volume = 1.0
        self.spatial_enabled = False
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

        self.output_device_id: Optional[int] = None
        self.stream_samplerate: int = SAMPLE_RATE
        self._resamp_frac: float = 0.0
        self._resamp_prev: Optional[np.ndarray] = None
        self.output_device_name: str = self._resolve_device_name(None)
        self._cleanup_event = threading.Event()
        threading.Thread(target=self._cleanup_worker, daemon=True, name="EngineCleanupWorker").start()
        self.stream, self.output_device_id, self.stream_samplerate, self.output_device_name = (
            self._open_stream_with_fallback(None)
        )

    def _cleanup_worker(self) -> None:
        while True:
            self._cleanup_event.wait()
            self._cleanup_event.clear()
            time.sleep(0.25)
            self._evict_others()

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

    def _try_open_stream(self, device_id: Optional[int], samplerate: int) -> sd.OutputStream:
        s = sd.OutputStream(
            samplerate=samplerate,
            channels=2,
            blocksize=BLOCK_SIZE,
            dtype="float32",
            device=device_id,
            callback=self._callback,
        )
        s.start()
        return s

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
        log(f"Audio output switched to: {resolved_name} (id={actual_id}, {actual_sr} Hz)")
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
    def prepare(self, track_id: str, video_id: str, source: str, title: str, artist: str) -> Track:
        with self.lock:
            t = self.tracks.get(track_id)
            if t is not None and t.error is None:
                return t
            t = Track(track_id=track_id, title=title, artist=artist)
            self.tracks[track_id] = t
        self.io_pool.submit(self._load, t, video_id, source)
        return t

    def _load(self, t: Track, video_id: str, source: str) -> None:
        try:
            t0 = time.time()
            path = fetch_audio(video_id, source)
            try:
                mix = decode(path)
            except Exception:
                # Cached file may be corrupt/truncated; wipe and retry cleanly once via yt-dlp/direct
                path = fetch_audio(video_id, source, force_refresh=True)
                mix = decode(path)
            n = len(mix)
            with self.lock:
                if t.evicted:
                    return
                t.mix = mix
                t.duration_sec = n / SAMPLE_RATE
                t.intro_cue = 0
                t.outro_cue = max(0, n - 24 * SAMPLE_RATE)
                t.playable = True
            log(f"PLAYABLE in {time.time() - t0:.1f}s: {t.title} ({t.duration_sec:.0f}s)")
            self.gpu_pool.submit(self._separate, t)
            self.analysis_pool.submit(self._beats, t)
        except Exception as exc:
            with self.lock:
                t.error = str(exc)[:300]
            log(f"error loading {t.title}: {exc}")

    def _separate(self, t: Track) -> None:
        if t.evicted:
            return
        try:
            t0 = time.time()
            stems = self.sep.separate(t.mix)
            with self.lock:
                if t.evicted:
                    return
                t.stems = stems
                t.stems_ready = True
            log(f"4 STEMS in {time.time() - t0:.1f}s ({self.sep.device_label}): {t.title}")
        except Exception as exc:
            log(f"separation failed for {t.title}: {exc}")

        # Run CUE-DETR phrase boundary detection on the same GPU worker queue
        if not t.evicted:
            try:
                t1 = time.time()
                cues = self.cue_detr.detect_cues(t.mix)
                with self.lock:
                    t.cues_sec = cues
                log(f"CUE-DETR found {len(cues)} phrase cues in {time.time() - t1:.1f}s: {cues}")
            except Exception as exc:
                log(f"CUE-DETR failed for {t.title} (using stem fallback): {exc}")

        self._refine_cues_with_stems(t)

    def _refine_cues_with_stems(self, t: Track) -> None:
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
                if float(np.max(np.abs(drums))) > 1e-3:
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
            dur = t.duration_sec
            intro = float(beats[beats >= 1.0][0]) if np.any(beats >= 1.0) else 0.0
            target = max(0.0, dur - 24.0)
            outro = float(beats[beats >= target][0]) if np.any(beats >= target) else target
            with self.lock:
                t.bpm = bpm
                t.beats = beats
                if t.cue_source == "beat":
                    t.intro_cue = int(min(intro, 8.0) * SAMPLE_RATE)
                    t.outro_cue = int(outro * SAMPLE_RATE)
        except Exception as exc:
            log(f"beat analysis failed for {t.title}: {exc}")

    # ---- control --------------------------------------------------------- #
    def _evict_others(self) -> None:
        evicted: list[Track] = []
        with self.lock:
            keep = {x.track_id for x in (self.deck_a, self.deck_b) if x is not None}
            if self.next_id:
                keep.add(self.next_id)
            for tid in list(self.tracks):
                t = self.tracks[tid]
                if tid not in keep and (t.playable or t.error):
                    t.evicted = True
                    evicted.append(self.tracks.pop(tid))
        # Free large numpy arrays immediately via refcount without GIL-blocking gc.collect()
        for t in evicted:
            t.mix = EMPTY
            t.stems = None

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
        self.pos_b = self._compute_downbeat_aligned_pos_b(a, b, self.pos_a, fallback_cue)
        remaining_a = max(1, a.num_samples - self.pos_a)
        remaining_b = max(1, int(max(1.0, b.num_samples - self.pos_b)))
        self.mix_len = int(min(max(1.5, duration_sec) * SAMPLE_RATE, remaining_a, remaining_b))

    def play(self, track_id: str, next_id: Optional[str]) -> None:
        with self.lock:
            t = self.tracks.get(track_id)
            if t is None or not t.playable:
                raise ValueError("track not playable yet")
            self.deck_a, self.pos_a = t, 0
            self.deck_b, self.next_id = None, next_id
            self.mixing, self.mix_progress = False, 0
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
                self.mixing, self.mix_progress, self.mix_rate_b = False, 0, 1.0
                self.is_playing = True
                self._cleanup_event.set()
                return

            if self.mixing and self.deck_b is not None and self.deck_b.track_id == track_id:
                return

            fallback_cue = t.intro_cue if t.intro_cue < 8 * SAMPLE_RATE else 0
            self._start_mix_locked(a, t, duration_sec, fallback_cue)
            log(f"FORCED MIX ({self.mix_len / SAMPLE_RATE:.1f}s): {a.title} -> {t.title}")
        self._cleanup_event.set()

    def set_next(self, track_id: str) -> None:
        with self.lock:
            if self.mixing or (self.deck_a and self.deck_a.track_id == track_id):
                return
            if self.deck_b and self.deck_b.track_id == track_id:
                return
            self.next_id = track_id
            self.deck_b = None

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
        self.deck_a, self.pos_a = self.deck_b, int(round(self.pos_b)) if self.mixing else 0
        self.deck_b, self.next_id, self.pos_b = None, None, 0.0
        self.mixing, self.mix_progress, self.mix_rate_b = False, 0, 1.0
        if old is not None:
            self._cleanup_event.set()

    def _render_mix_segment(self, a: Track, b: Track, k: int, vg: float) -> np.ndarray:
        t_vec = np.clip((self.mix_progress + np.arange(k, dtype=np.float32)) / max(1, self.mix_len), 0.0, 1.0)[:, None]
        t_mid = float(t_vec[k // 2, 0]) if k > 0 else 1.0

        # Vocals: Deck A clears by 0.34, Deck B enters cleanly at 0.66 (never clash!)
        va = vg * 0.5 * (1.0 + np.cos(np.pi * np.clip(t_vec / 0.34, 0.0, 1.0)))
        vb = vg * 0.5 * (1.0 - np.cos(np.pi * np.clip((t_vec - 0.66) / 0.34, 0.0, 1.0)))

        if self._mix_is_filter_style:
            # DJ_FILTER mode (tempi >13% apart): warm filter sweep + clean handoff at midpoint, zero double-beat mud
            u_swap = np.clip((t_vec - 0.35) / 0.30, 0.0, 1.0)
            drums_a = np.cos(u_swap * (np.pi * 0.5))
            drums_b = np.sin(u_swap * (np.pi * 0.5))
            ba = drums_a
            bb = drums_b
            other_a = np.cos(np.clip(t_vec / 0.68, 0.0, 1.0) * (np.pi * 0.5))
            other_b = np.sin(np.clip((t_vec - 0.32) / 0.68, 0.0, 1.0) * (np.pi * 0.5))
        else:
            # DJ_BLEND mode: Tight DJ Bass+Kick Swap in [0.40..0.58] so two kicks never double-strike!
            u_low = np.clip((t_vec - 0.40) / 0.18, 0.0, 1.0)
            ba = np.cos(u_low * (np.pi * 0.5))
            bb = np.sin(u_low * (np.pi * 0.5))
            u_drm = np.clip((t_vec - 0.36) / 0.24, 0.0, 1.0)
            drums_a = np.cos(u_drm * (np.pi * 0.5))
            drums_b = np.sin(u_drm * (np.pi * 0.5))
            # Melodic / Other warm crossfade across middle 56%
            other_a = np.cos(np.clip((t_vec - 0.18) / 0.58, 0.0, 1.0) * (np.pi * 0.5))
            other_b = np.sin(np.clip((t_vec - 0.24) / 0.58, 0.0, 1.0) * (np.pi * 0.5))

        # Keep Deck B locked to Deck A's BPM through the entire drum swap (0..0.72), ONLY relax after Deck A drums exit!
        cur_rate = self.mix_rate_b + (1.0 - self.mix_rate_b) * min(1.0, max(0.0, (t_mid - 0.72) / 0.24))

        mix_a = self._render(a, self.pos_a, k, va, ba, drums_a, other_a)
        # Apply gentle 1-pole DJ High-Pass sweep on outgoing mix_a during swap/exit to thin out clashing lows cleanly
        if t_mid > 0.32 and k > 0:
            hpf_strength = min(1.0, max(0.0, (t_mid - 0.32) / 0.40))
            alpha_lp = float(np.clip(0.015 + 0.095 * hpf_strength, 0.015, 0.12))
            st = self._mix_hpf_state
            lp_out = np.empty_like(mix_a)
            for idx_s in range(k):
                st = st + alpha_lp * (mix_a[idx_s] - st)
                lp_out[idx_s] = st
            self._mix_hpf_state = st
            mix_a = mix_a - lp_out * (0.85 * hpf_strength)

        if abs(cur_rate - 1.0) > 0.004 and k > 1:
            pos0 = int(self.pos_b)
            src_len = max(2, int(k * cur_rate) + 2)
            idx = np.linspace(0, src_len - 2, k, dtype=np.float32)
            i0 = idx.astype(np.int32)
            frac = (idx - i0)[:, None]
            end_b = min(pos0 + src_len, b.num_samples)
            nb = max(0, end_b - pos0)

            def _resamp(arr: np.ndarray) -> np.ndarray:
                tmp = np.zeros((src_len, 2), dtype=np.float32)
                if nb > 0:
                    tmp[:nb] = arr[pos0:end_b]
                return tmp[i0] * (1.0 - frac) + tmp[i0 + 1] * frac

            sb = b.stems if b.stems_ready else None
            if sb is not None:
                mix_b = (
                    _resamp(sb["vocals"]) * vb
                    + _resamp(sb["bass"]) * bb
                    + _resamp(sb["drums"]) * drums_b
                    + _resamp(sb["other"]) * other_b
                )
            else:
                mix_b = _resamp(b.mix) * np.sin(t_vec * (np.pi * 0.5))
            self.pos_b += k * cur_rate
        else:
            mix_b = self._render(b, int(round(self.pos_b)), k, vb, bb, drums_b, other_b)
            self.pos_b += k

        # Warm incoming low-pass opening during DJ_FILTER entry (first 38% of filter mix)
        if self._mix_is_filter_style and t_mid < 0.42 and k > 0:
            open_frac = min(1.0, max(0.0, t_mid / 0.42))
            alpha_in = float(np.clip(0.06 + 0.75 * open_frac, 0.06, 0.85))
            st_in = self._mix_lpf_state
            for idx_s in range(k):
                st_in = st_in + alpha_in * (mix_b[idx_s] - st_in)
                mix_b[idx_s] = st_in
            self._mix_lpf_state = st_in

        self.pos_a += k
        self.mix_progress += k
        return mix_a + mix_b

    def _render_pcm_locked(self, frames: int) -> Optional[np.ndarray]:
        if frames <= 0:
            return np.zeros((0, 2), dtype=np.float32)
        a = self.deck_a
        if not self.is_playing or a is None or not a.playable:
            return None
        if self.deck_b is None and self.next_id and self.next_id != a.track_id:
            self.deck_b = self.tracks.get(self.next_id)
        b = self.deck_b
        b_ok = b is not None and b.playable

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
            if self.pos_a >= a.num_samples:
                if b_ok:
                    self._promote()
                elif b is None and not self.next_id:
                    self.is_playing = False
                return None  # waiting for the next track to load
            mixed = self._render(a, self.pos_a, frames, vg, 1.0, 1.0, 1.0)
            self.pos_a += frames

        if self.spatial_enabled:
            mid = 0.5 * (mixed[:, 0] + mixed[:, 1])
            side = 0.5 * (mixed[:, 0] - mixed[:, 1]) * 2.5
            mixed[:, 0] = (mid + side) * 0.82
            mixed[:, 1] = (mid - side) * 0.82

        # Vectorized C-speed 10-Band Biquad IIR Filter Cascade (scipy.signal.sosfilt) + Auto Headroom + Soft Limiter
        sos = self._eq_sos
        total_preamp_db = self.eq_preamp + (self._eq_auto_trim_db if sos is not None else 0.0)
        if abs(total_preamp_db) > 0.05:
            mixed = mixed * float(10.0 ** (total_preamp_db / 20.0))

        if sos is not None and self._eq_zi is not None:
            y64, self._eq_zi = sosfilt(sos, mixed.astype(np.float64, copy=False), axis=0, zi=self._eq_zi)
            mixed = y64.astype(np.float32, copy=False)

        mixed *= mv
        peak = float(np.max(np.abs(mixed)))
        if peak > 0.92:
            abs_m = np.abs(mixed)
            mixed = np.where(
                abs_m > 0.92,
                np.sign(mixed) * (0.92 + 0.06 * np.tanh((abs_m - 0.92) / 0.12)),
                mixed,
            ).astype(np.float32, copy=False)
        return np.clip(mixed, -0.98, 0.98)

    def _callback(self, outdata, frames, time_info, status) -> None:
        outdata.fill(0.0)
        with self.lock:
            sr = self.stream_samplerate
            if sr == SAMPLE_RATE:
                pcm = self._render_pcm_locked(frames)
                if pcm is not None:
                    outdata[:len(pcm)] = pcm
                return

            # Smooth continuous sample-rate conversion when hardware WASAPI stream runs at 48000 Hz
            step = SAMPLE_RATE / float(sr)
            self._resamp_frac += frames * step
            src_n = int(self._resamp_frac)
            self._resamp_frac -= src_n
            pcm = self._render_pcm_locked(max(1, src_n))
            if pcm is None:
                return
            if self._resamp_prev is not None:
                src = np.vstack([self._resamp_prev[np.newaxis, :], pcm])
            else:
                src = np.vstack([pcm[:1], pcm])
            self._resamp_prev = pcm[-1].copy()
            x_src = np.arange(len(src), dtype=np.float32)
            x_out = np.linspace(0.0, float(len(src) - 1), frames, endpoint=False, dtype=np.float32)
            outdata[:, 0] = np.interp(x_out, x_src, src[:, 0])
            outdata[:, 1] = np.interp(x_out, x_src, src[:, 1])


# --------------------------------------------------------------------------- #
# HTTP API (the desktop app talks to this)
# --------------------------------------------------------------------------- #
separator = StemSeparator()
cue_detector = CueDetrDetector(separator.device)
player = Player(separator, cue_detector)
threading.Thread(target=warmup, args=(separator, cue_detector), daemon=True).start()
app = FastAPI(title="Zenith PC Audio Engine")


class PrepareReq(BaseModel):
    track_id: str
    source: str
    video_id: str = ""
    title: str = ""
    artist: str = ""


class PlayReq(BaseModel):
    track_id: str
    next_track_id: Optional[str] = None


class SettingsReq(BaseModel):
    automix_enabled: Optional[bool] = None
    automix_mode: Optional[str] = None
    automix_duration_sec: Optional[float] = None
    vocal_volume: Optional[float] = None
    master_volume: Optional[float] = None
    spatial_enabled: Optional[bool] = None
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
        "title": t.title,
        "artist": t.artist,
        "bpm": t.bpm,
        "playable": t.playable,
        "stems_ready": t.stems_ready,
        "cue_source": t.cue_source,
        "intro_cue_sec": round(t.intro_cue / SAMPLE_RATE, 2),
        "outro_cue_sec": round(t.outro_cue / SAMPLE_RATE, 2),
        "cues_sec": t.cues_sec,
        "error": t.error,
    }


class OutputReq(BaseModel):
    device_id: Optional[int] = None


@app.get("/outputs")
def get_outputs():
    return {"active": player.output_device_name, "devices": player.list_outputs()}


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


@app.get("/status")
def status():
    with player.lock:
        a = player.deck_a
        return {
            "device": separator.device_label,
            "output_name": player.output_device_name,
            "cue_engine": "CUE-DETR (disco-eth/cue-detr)" if cue_detector.available else "CUE-DETR (warming up)",
            "is_playing": player.is_playing,
            "mixing": player.mixing,
            "mix_progress": player.mix_progress / max(1, player.mix_len) if player.mixing else 0.0,
            "automix_enabled": player.automix_enabled,
            "vocal_volume": player.vocal_volume,
            "master_volume": player.master_volume,
            "spatial_enabled": player.spatial_enabled,
            "eq_preset": player.eq_preset,
            "eq_gains": player.eq_gains,
            "position_sec": player.pos_a / SAMPLE_RATE if a else 0.0,
            "duration_sec": a.duration_sec if a else 0.0,
            "deck_a": _deck(a),
            "deck_b": _deck(player.deck_b),
            "prepared": {
                k: {"playable": v.playable, "ready": v.stems_ready, "stems_ready": v.stems_ready,
                    "bpm": v.bpm, "duration_sec": v.duration_sec, "error": v.error}
                for k, v in player.tracks.items()
            },
        }


@app.post("/prepare")
def prepare(req: PrepareReq):
    t = player.prepare(req.track_id, req.video_id, req.source, req.title, req.artist)
    return {"track_id": t.track_id, "playable": t.playable}


class TransitionReq(BaseModel):
    track_id: str
    duration_sec: float = 6.0


@app.post("/play")
def play(req: PlayReq):
    try:
        player.play(req.track_id, req.next_track_id)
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
        if req.vocal_volume is not None:
            player.vocal_volume = float(max(0.0, min(1.0, req.vocal_volume)))
        if req.master_volume is not None:
            player.master_volume = float(max(0.0, min(1.0, req.master_volume)))
        if req.spatial_enabled is not None:
            player.spatial_enabled = req.spatial_enabled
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
            player.pos_a = int(max(0.0, min(player.deck_a.duration_sec - 1, req.seek_sec)) * SAMPLE_RATE)
            player.mixing, player.mix_progress = False, 0
        if req.paused is not None:
            player.is_playing = not req.paused
    return {"ok": True}


@app.get("/canvas")
def prepare_canvas(url: str):
    """Decode Apple Music / Spotify looping motion artwork (.m3u8/.mp4) into cached JPEG frames."""
    key = hashlib.sha256(url.encode()).hexdigest()[:16]
    out_dir = CACHE_DIR / f"canvas_{key}"
    existing = sorted(out_dir.glob("frame_*.jpg")) if out_dir.exists() else []
    if len(existing) >= 8:
        return {"key": key, "frames": len(existing), "fps": 15}
    out_dir.mkdir(parents=True, exist_ok=True)
    cmd = [
        ffmpeg_exe(), "-v", "error", "-y",
        "-i", url,
        "-t", "8",
        "-vf", "fps=15,scale=480:480:force_original_aspect_ratio=increase,crop=480:480",
        "-q:v", "5",
        str(out_dir / "frame_%03d.jpg"),
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, timeout=30, creationflags=NO_WINDOW)
    frames = sorted(out_dir.glob("frame_*.jpg"))
    if res.returncode != 0 or len(frames) < 4:
        raise HTTPException(status_code=502, detail=f"canvas decode failed: {res.stderr[-200:]}")
    return {"key": key, "frames": len(frames), "fps": 15}


@app.get("/canvas_frame/{key}/{idx}")
def get_canvas_frame(key: str, idx: int):
    p = CACHE_DIR / f"canvas_{key}" / f"frame_{idx:03d}.jpg"
    if not p.exists():
        raise HTTPException(status_code=404, detail="frame not found")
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
        if torch.cuda.is_available():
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
        "eligible": eligible,
    }
    return eligible, info


def _translate_via_ollama_gemma4(lines: list[TranslateLineReq], target_lang_name: str, song_title: str, song_artist: str, target_lang: str = "th") -> Optional[list[str]]:
    """Whole-song context + ID-locked chunk translation via local Ollama gemma4:e2b (never shifts line indices)."""
    import json as pyjson
    import re as _re
    try:
        tags = httpx.get("http://127.0.0.1:11434/api/tags", timeout=1.5)
        if tags.status_code != 200:
            return None
        models = [m.get("name", "") for m in tags.json().get("models", [])]
        model_name = "gemma4:e2b"
        if not any(m.startswith("gemma4:e2b") for m in models):
            gemma = next((m for m in models if "gemma4:e2b" in m), None)
            if not gemma:
                return None
            model_name = gemma

        non_empty_indices = [i for i, ln in enumerate(lines) if ln.text.strip()]
        if not non_empty_indices:
            return ["" for _ in lines]

        full_ctx = "\n".join(
            f"{i}: {ln.text.strip() if ln.text.strip() else '[instrumental]'}"
            for i, ln in enumerate(lines)
        )

        def _clean(val: object) -> str:
            s = str(val).strip()
            s = _re.sub(r"^\d+\s*[:.)]\s*", "", s)
            return s.replace("\n", " ").strip()

        def _extract_json(raw: str) -> object:
            txt = raw.strip()
            if "```" in txt:
                m = _re.search(r"```(?:json)?\s*([\s\S]*?)```", txt)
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

        default_slang_guide = (
            "- Slang/euphemism rules (NEVER translate literally, NEVER output 'ชาเย็นน้ำผึ้ง' or 'ชูการ์ ฮันนี่ ไอซ์ที' or 'กับดัก'):\n"
            "  * \"sugar honey iced tea\" is ALWAYS a censored clean-radio wordplay for S-H-I-T (\"shit\"): \"the sugar honey iced tea\" = ตัวแม่/ของจริง/โคตรเจ๋ง; \"lookin' like sugar honey iced tea\" = ดูไม่จืดเลย/โคตรแย่/สภาพพังมาก.\n"
            "  * \"cap\" / \"cappin'\" / \"no cap\" = โม้/โกหก vs พูดจริงไม่โม้. \"on the gram\" = ในไอจี. \"broke as hell\" = ถังแตก/จนกรอบสุดๆ.\n"
            "  * \"tea\" / \"spill the tea\" = เม้าท์/แฉ. \"trap\" / \"trapago\" / \"trappin'\" = สายแทร็ป/แก๊งสตรีทสุดตึง. \"stuntin'\" = โชว์พราว/อวดเท่. \"open up the place\" = ปลุกเวทีให้ลุกเป็นไฟ/เปิดฟลอร์. \"hits different\" = ฟีลดีโดนใจสุดๆ."
        )

        # Pass 1: Whole-song slang, backronym, idiom & vibe decoding (thinking enabled, free text so it never clashes with format=json)
        glossary = ""
        try:
            p1_prompt = (
                f"Decode ALL English slang, censored initialisms/backronyms, AAVE idioms, and hip-hop/pop terms in \"{song_title}\" by \"{song_artist}\" BEFORE translating to {target_lang_name}.\n"
                f"{default_slang_guide}\n\n"
                f"For EACH line that contains slang, an idiom, or metaphor, write 1 crisp bullet:\n"
                f"- Line <id> (\"<phrase>\"): <non-literal meaning> -> <natural {target_lang_name} sense>\n\n"
                f"Full Lyrics:\n{full_ctx}"
            )
            r1 = httpx.post(
                "http://127.0.0.1:11434/api/chat",
                json={
                    "model": model_name,
                    "stream": False,
                    "think": True,
                    "options": {"num_ctx": 8192, "temperature": 0.2},
                    "messages": [{"role": "user", "content": p1_prompt}],
                },
                timeout=55.0,
            )
            if r1.status_code == 200:
                glossary = r1.json().get("message", {}).get("content", "").strip()[:2400]
        except Exception as g_exc:
            log(f"Ollama slang glossary pass skipped: {g_exc}")

        translated_map: dict[int, str] = {}
        chunk_size = 14
        glossary_block = f"\n[DECODED SLANG GLOSSARY FOR THIS SONG - FOLLOW STRICTLY]\n{glossary}\n" if glossary else ""
        for start_pos in range(0, len(non_empty_indices), chunk_size):
            batch_ids = non_empty_indices[start_pos:start_pos + chunk_size]
            batch_items = [{"id": idx, "text": lines[idx].text.strip()} for idx in batch_ids]
            batch_json = pyjson.dumps(batch_items, ensure_ascii=False)
            prompt = (
                f"You are an expert English/Korean/Japanese-to-{target_lang_name} music lyricist.\n"
                f"{default_slang_guide}\n"
                f"{glossary_block}\n"
                f"[FULL SONG CONTEXT]\n"
                f"{full_ctx}\n\n"
                f"[TASK]\n"
                f"For EVERY object in the batch (song \"{song_title}\" by \"{song_artist}\"), output EXACTLY ONE JSON object with its exact integer \"id\", "
                f"a tiny \"slang\" field noting any idiom/euphemism decoded (or \"\"), and \"tr\" containing natural, vivid {target_lang_name} lyrics (NEVER word-for-word literal).\n"
                f"Return ONLY valid JSON: {{\"items\": [{{\"id\": <int>, \"slang\": \"<meaning or empty>\", \"tr\": \"<natural {target_lang_name}>\"}}]}}\n\n"
                f"Batch:\n{batch_json}"
            )
            resp = httpx.post(
                "http://127.0.0.1:11434/api/chat",
                json={
                    "model": model_name,
                    "stream": False,
                    "think": False,
                    "format": "json",
                    "options": {"num_ctx": 8192, "temperature": 0.25},
                    "messages": [{"role": "user", "content": prompt}],
                },
                timeout=65.0,
            )
            if resp.status_code != 200:
                continue
            parsed = _extract_json(resp.json().get("message", {}).get("content", ""))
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
                    cleaned = _clean(val) if val is not None else ""
                    if cleaned:
                        translated_map[item_id] = cleaned
            elif isinstance(parsed, dict):
                # Also support keyed JSON {"12": "..."} strictly by exact index match (no unindexed shifting!)
                for idx in batch_ids:
                    raw_val = parsed.get(str(idx)) if str(idx) in parsed else parsed.get(idx)
                    if raw_val is not None:
                        cleaned = _clean(raw_val)
                        if cleaned:
                            translated_map[idx] = cleaned

        missing_ids = [idx for idx in non_empty_indices if idx not in translated_map]
        if missing_ids and len(translated_map) > 0 and len(missing_ids) <= 8:
            # Fill any isolated missing IDs via safe per-line Google fallback so alignment stays 100% locked
            missing_reqs = [lines[idx] for idx in missing_ids]
            fallback_texts = _translate_via_google(missing_reqs, target_lang)
            for idx, txt in zip(missing_ids, fallback_texts):
                if txt.strip():
                    translated_map[idx] = txt.strip()

        if len(translated_map) >= max(1, (len(non_empty_indices) * 3) // 4):
            log(f"Translated lyrics via {model_name}: {len(translated_map)}/{len(non_empty_indices)} lines aligned")
            return [translated_map.get(i, "") if ln.text.strip() else "" for i, ln in enumerate(lines)]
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
                if orig_idx in matched_chunk:
                    out[orig_idx] = matched_chunk[orig_idx]
                    continue
                # Isolated per-line fallback ONLY for any unanchored line
                try:
                    r = cli.get(
                        "https://translate.googleapis.com/translate_a/single",
                        params={"client": "gtx", "sl": "auto", "tl": lang_code, "dt": "t", "q": orig_txt},
                        headers={"User-Agent": UA},
                    )
                    if r.status_code == 200:
                        data = r.json()
                        out[orig_idx] = "".join(seg[0] for seg in (data[0] or []) if seg and seg[0]).strip() or orig_txt
                    else:
                        out[orig_idx] = orig_txt
                except Exception:
                    out[orig_idx] = orig_txt
    return out


@app.post("/translate_lyrics")
def translate_lyrics_endpoint(req: TranslateLyricsReq):
    if not req.lines:
        return {"provider": "none", "lines": []}
    eligible, hw = _hardware_supports_local_llm()
    if eligible and not req.force_google:
        gemma_out = _translate_via_ollama_gemma4(req.lines, req.target_lang_name, req.song_title, req.song_artist, req.target_lang)
        if gemma_out is not None:
            return {
                "provider": "Gemma 4 E2B (Local AI)",
                "hardware": hw,
                "lines": [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, gemma_out)],
            }
    google_out = _translate_via_google(req.lines, req.target_lang)
    return {
        "provider": "Google Translate",
        "hardware": hw,
        "lines": [{"time_ms": ln.time_ms, "text": txt} for ln, txt in zip(req.lines, google_out)],
    }


if __name__ == "__main__":
    uvicorn.run(app, host="127.0.0.1", port=8765, log_level="warning")
