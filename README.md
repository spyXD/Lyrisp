<div align="center">

<br/>

<a href="https://github.com/spyXD/Lyrisp/releases"><img src=".github/assets/banner.svg" alt="Lyrisp Desktop – Smart AutoMix Music Player for Windows &amp; macOS" width="100%" /></a>

<p>
<a href="https://github.com/spyXD/Lyrisp/releases/latest"><img src="https://img.shields.io/badge/release-v0.1-3a414c?style=flat-square&amp;labelColor=0d1117" alt="Release v0.1" /></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-3a414c?style=flat-square&amp;labelColor=0d1117" alt="License GPL-3.0" /></a>
<a href="#download-windows"><img src="https://img.shields.io/badge/Windows-10%20%2F%2011-3a414c?style=flat-square&amp;logo=windows&amp;logoColor=white&amp;labelColor=0d1117" alt="Windows 10/11" /></a>
<a href="#download-macos"><img src="https://img.shields.io/badge/macOS-Apple%20Silicon%20%2F%20Intel-3a414c?style=flat-square&amp;logo=apple&amp;logoColor=white&amp;labelColor=0d1117" alt="macOS Apple Silicon & Intel" /></a>
</p>

<p>
<a href="https://github.com/spyXD/Lyrisp/releases/latest"><img src="https://img.shields.io/badge/Download%20for%20Windows-Standard%20%2F%20Deluxe-e6edf3?style=for-the-badge&amp;logo=windows&amp;logoColor=white&amp;labelColor=161b22" alt="Download for Windows" /></a>
&nbsp;
<a href="https://github.com/spyXD/Lyrisp/releases/latest"><img src="https://img.shields.io/badge/Download%20for%20macOS-Standard%20%2F%20Deluxe-e6edf3?style=for-the-badge&amp;logo=apple&amp;logoColor=white&amp;labelColor=161b22" alt="Download for macOS" /></a>
</p>

<p>
<a href="#screenshots">Screenshots</a> ·
<a href="#features">Features</a> ·
<a href="#standard-vs-deluxe">Standard vs Deluxe</a> ·
<a href="#download">Download</a> ·
<a href="#system-requirements">System Requirements</a> ·
<a href="#privacy--data-transparency">Privacy</a> ·
<a href="#roadmap">Roadmap</a>
</p>

</div>

> [!NOTE]
> **Lyrisp Desktop (v0.1)** is a Liquid Glass music player for **Windows** and **macOS** focused on **beat-matched AutoMix DJ transitions** (with 4-stem AI separation & natural vocal handoff), alongside Apple Music animated album covers, synced word-by-word lyrics with Thai/English translation, a 10-band equalizer, and secure Spotify library import.

---

## Screenshots

<div align="center">
<table>
  <tr>
    <td align="center" width="50%"><img src=".github/assets/screenshots/desktop-home.png" alt="Home &amp; Liquid Glass Sidebar" width="100%" /><br/><sub><b>Home &amp; Liquid Glass Sidebar</b></sub></td>
    <td align="center" width="50%"><img src=".github/assets/screenshots/desktop-search.png" alt="Search &amp; Floating Mini Player" width="100%" /><br/><sub><b>Search &amp; Floating Mini Player</b></sub></td>
  </tr>
  <tr>
    <td align="center" width="50%"><img src=".github/assets/screenshots/desktop-now-playing.png" alt="Now Playing (Animated Cover, Word-by-Word Lyrics &amp; Translation)" width="100%" /><br/><sub><b>Now Playing (Animated Cover, Word-by-Word Lyrics &amp; Translation)</b></sub></td>
    <td align="center" width="50%"><img src=".github/assets/screenshots/desktop-equalizer.png" alt="10-Band Graphic Equalizer &amp; Preamp" width="100%" /><br/><sub><b>10-Band Graphic Equalizer &amp; Preamp</b></sub></td>
  </tr>
  <tr>
    <td align="center" width="50%"><img src=".github/assets/screenshots/desktop-pipeline.png" alt="Audio Pipeline &amp; Live DSP Diagnostics" width="100%" /><br/><sub><b>Audio Pipeline &amp; Live DSP Diagnostics</b></sub></td>
    <td align="center" width="50%"><img src=".github/assets/screenshots/desktop-settings.png" alt="Settings, Edition Engine &amp; Liquid Glass Performance" width="100%" /><br/><sub><b>Settings, Edition Engine &amp; Liquid Glass Performance</b></sub></td>
  </tr>
</table>
</div>

---

## Features

- **Liquid Glass Interface & Animated Cover Art:** Responsive resizable window (`F11` fullscreen + 8-edge resizing), translucent frosted-glass controls, Apple Music animated square covers, dynamic album-color ambient backdrop, **60 FPS default + optional 120 FPS Smooth Mode**, and full **Thai / English** UI switching.
- **Word-by-Word Lyrics, Pronunciation & Translation:** Synced karaoke lyrics with hybrid translation (**Local LLM `Ollama / Gemma 4 E2B`** → **Firebase Approved DB** → **Google Translate**), automatic same-language skip, and fast CPU Romanization or AI Phonetics.
- **AutoMix DJ Engine & 50/50 Smart Playlist:** Smooth beat-matched transitions (`Smart DJ` 4-Stem AI on **CUDA / DirectML** & `Default DJ` DSP) with `1+1` staggered preloading (25s cooldown), Sing Mode / Karaoke Mix Lock, and 50/50 dual-style playlist diversity.
- **10-Band Graphic Equalizer & Surround Sound:** Precision 10-band DSP EQ (`32 Hz – 16 kHz`) with custom presets, keyboard arrow support, speaker clipping protection, and **Surround Sound (`Auto / Headphones / Laptop / 5.1 / 7.1`)**.
- **Spotify Library Sync (Safe OAuth 2.0 PKCE):** Connect read-only directly on Spotify's official authorization page (encrypted local tokens, no passwords entered in-app) or quick-import any public Spotify playlist URL.
- **Live YouTube View Counts & Song Info:** Inspect real-time YouTube view counts, likes, album metadata, and release year directly inside Now Playing and Song Info.
- **Liquid Glass Installer & Hardware Auto-Detect:** Native Acrylic-blur setup wizard on Windows with **HTTP Range Resume + Auto-Retry**, automatic **NVIDIA CUDA / AMD & Intel DirectML / NPU** hardware check, bilingual setup, and safe running-app uninstall guard.

---

## Standard vs Deluxe

Both editions share the exact same **Liquid Glass UI, Lyrics & Translation, 10-Band EQ, Spotify Sync, and optional Local LLM support**. The difference is the **Audio Mix Engine**:

| Feature | **Standard** (รุ่นทั่วไป) | **Deluxe** (รุ่นขั้นสูง) |
| --- | --- | --- |
| **UI, Lyrics, EQ & Spotify Sync** | Full feature set | Full feature set |
| **Stem Separation** | Lightweight DSP frequency filter | **`Demucs v4` (`htdemucs`)** 4-stem AI separation (`vocals`, `drums`, `bass`, `other`) |
| **Intro / Outro Cue Detection** | Fast onset-energy Beat Grid (`70–170 BPM`) | **`CUE-DETR`** neural cue detection + vocal clearance + drum-beat lock |
| **Installer & Storage Footprint** | ~253 MB installer (embedded Python 3.11) · Instant startup | ~253 MB installer (embedded Python 3.11) · Auto-sets up ~3.8 GB AI stack on first launch |
| **Optional Local LLM (Gemma 4)** | Optional (~4.2 GB, prompt during setup) | Optional (~4.2 GB, prompt during setup) |

---

## Download

Get the latest installers from [GitHub Releases (`v0.1`)](https://github.com/spyXD/Lyrisp/releases/latest) or via the landing page at [lyrisp.vercel.app](https://lyrisp.vercel.app).

### <a id="download-windows"></a>Windows (10 / 11 · x64)

| Edition | Installer | Notes |
| --- | --- | --- |
| **Standard** | [`LyrispSetup-Windows.exe`](https://github.com/spyXD/Lyrisp/releases/download/desktop-latest/LyrispSetup-Windows.exe) *(Unified Installer)* | ~323 MB · Embedded Python 3.11 (`pythonw.exe`, zero terminal) · Choose **Standard** or **Deluxe AI** during setup |
| **Deluxe** | [`LyrispSetup-Windows.exe`](https://github.com/spyXD/Lyrisp/releases/download/desktop-latest/LyrispSetup-Windows.exe) *(Tick **Deluxe Audio AI** during setup)* | Same ~323 MB installer · Tick **Deluxe Audio AI** to auto-setup `Demucs v4` + `CUE-DETR` (~3.8 GB via GitHub fast mirror / PyTorch CUDA or DirectML) |

> **Windows SmartScreen / Microsoft Defender Note:** Because `v0.1` installers are not yet code-signed with a commercial certificate, **Microsoft Defender / Windows SmartScreen** may show *"Windows protected your PC"* on first run. Don't worry — click **More info → Run anyway** to start the Liquid Glass installer.  
> *(หมายเหตุ: หาก **Microsoft Defender / SmartScreen** เด้งเตือนตอนเปิดไฟล์ติดตั้ง ไม่ต้องตกใจครับ เนื่องจากเวอร์ชัน `v0.1` ยังไม่ได้ยื่นใบเซ็นรับรอง Code-Signing Certificate ให้ Microsoft รู้จัก — สามารถกด **More info (ข้อมูลเพิ่มเติม) → Run anyway (เรียกใช้ต่อไป)** ได้เลยครับ)*

### <a id="download-macos"></a>macOS (Intel `x86_64` · Rosetta 2 on M1–M4)

| Edition | Installer | Notes |
| --- | --- | --- |
| **Standard** | [`Lyrisp-macOS-Intel-Standard.dmg`](https://github.com/spyXD/Lyrisp/releases/download/desktop-latest/Lyrisp-macOS-Intel-Standard.dmg) | ~355 MB · Lightweight DSP AutoMix · Intel Mac 2017+ (or Apple Silicon via Rosetta 2) |
| **Deluxe** | [`Lyrisp-macOS-Intel-Deluxe.dmg`](https://github.com/spyXD/Lyrisp/releases/download/desktop-latest/Lyrisp-macOS-Intel-Deluxe.dmg) | ~734 MB · Full `Demucs v4` + `CUE-DETR` AI Mix · **Apple Silicon M1+ recommended (via Rosetta 2)**; Intel Mac use **Standard** |

> **macOS First-Launch Tip:** Drag `Lyrisp.app` to **Applications**. If macOS Gatekeeper blocks it, go to **System Settings → Privacy & Security → Open Anyway** (or run `xattr -cr /Applications/Lyrisp.app` in Terminal). You can also build native ARM64 locally via [`build_mac_app.sh`](build_mac_app.sh) and [`README_MAC.md`](README_MAC.md).

---

## System Requirements

### Windows System Requirements (Measured)

| Tier (Windows) | OS &amp; CPU | RAM | GPU / Acceleration | Disk Space (`.exe` / Installed + Cache) |
| --- | --- | --- | --- | --- |
| **Minimum (Standard)** | **Windows 10 / 11 (x64)** · Dual-core 64-bit (Intel Core i3 6th Gen+ / Ryzen 3+) | **4 GB** (8 GB recommended) | Integrated GPU (`OpenGL` — no dedicated VRAM needed) | `~253 MB` `.exe` · `~560 MB` installed (incl. Python 3.11) |
| **Recommended (Deluxe AI)** | **Windows 10 / 11 (x64)** · Intel Core i5 10th Gen+ / Ryzen 5+ | **8 GB** min (auto-frees finished tracks) · **16 GB** recommended | **4 GB+ VRAM** (NVIDIA CUDA recommended · *CPU fallback supported*) | `~253 MB` `.exe` · `~4.4 GB` installed (w/ PyTorch &amp; Demucs AI stack) |
| **Optional Local LLM (`Gemma 4 E2B`)** | **Windows 10 / 11 (x64)** · Same as Recommended | **16 GB+** | **> 4 GB VRAM** (`Ollama` GPU acceleration) | `+4.2 GB` (`Ollama` + `gemma4:e2b`) |

### macOS System Requirements (Measured)

| Tier (macOS) | OS &amp; Chip | RAM | GPU / Acceleration | Disk Space (`.dmg` / `.app` + Cache) |
| --- | --- | --- | --- | --- |
| **Minimum (Standard)** | **macOS 12.0+** · Intel Mac (2017+) or Apple Silicon (M1–M4) | **8 GB** (4 GB min) | Integrated GPU (**Metal** — e.g. Intel Iris Plus 640+ / Apple GPU) | **`~355 MB`** `.dmg` · **`~575 MB`** `.app` (**~1 GB** w/ cache) |
| **Recommended (Deluxe AI / DJ Smart Mix)** | **macOS 12.0+** · **Apple Silicon (M1 or newer)** *(runs via Rosetta 2 for now)* | **8 GB** min (auto-frees finished tracks) · **16 GB** recommended | **Apple Silicon** (via Rosetta 2 now; Native ARM64 `MPS` planned) · *Intel Mac: Standard mode only (CPU limit)* | **`~734 MB`** `.dmg` · **`~1.5 GB`** `.app` (**~2.5 GB** w/ AI models) |
| **Optional Local LLM (`Gemma 4 E2B`)** | **macOS 12.0+** · **Apple Silicon (M1–M4) only** | **16 GB+** Unified Memory (`> 8 GB` required) | Apple Silicon GPU (`Ollama`) | **`+4.2 GB`** (Ollama + `gemma4:e2b`) |

> **Note:** Systems with **< 4 GB VRAM** still translate lyrics accurately via online/standard fallback without installing the Local LLM.

> [!WARNING]
> **macOS Compatibility Note (M1+ vs Intel):**
> - **MacBook ชิป Apple Silicon (M1 ขึ้นไป):** แนะนำสำหรับใช้งานเต็มรูปแบบ (รวมถึง **DJ Smart Mix**) โดยช่วงนี้ให้รันผ่าน **Rosetta 2** ไปก่อน (`softwareupdate --install-rosetta` หรือคลิกขวาที่ `Lyrisp.app` → **Get Info** → ติ๊ก **Open using Rosetta**) จนกว่าจะมี Native ARM64 build
> - **MacBook ชิป Intel:** แนะนำให้ใช้เฉพาะ **โหมดปกติ (Standard)** เท่านั้น **ไม่รองรับโหมด DJ Smart Mix** เนื่องจากข้อจำกัดด้านประสิทธิภาพของ CPU บน Intel Mac ไม่เพียงพอสำหรับการแยกสเตม AI แบบเรียลไทม์ครับ

> [!NOTE]
> **v0.1 Performance Advisory (คำแนะนำการใช้งานเวอร์ชัน 0.1):**
> - **กรุณาอย่าเปิดทุกฟังก์ชันหนักพร้อมกัน** (เช่น **Smart DJ 4-Stem + Local LLM `gemma4:e2b` + AI Phonetics + 120 FPS + Live Blur**) ในเวลาเดียวกัน โดยเฉพาะบนการ์ดจอ **8 GB VRAM** (เช่น RTX 4060 / RTX 5050 Laptop) เนื่องจาก `v0.1` ยังทำงานบน **Python Audio Engine + JVM** การโหลดโมเดล Demucs สลับกับ Local LLM (`4.2 GB`) ต่อเนื่องอาจเกิดจังหวะกระชากหรือ CPU/GPU พีคได้
> - เพื่อความลื่นไหลสูงสุดใน `v0.1` แนะนำให้ใช้ค่าเริ่มต้น **60 FPS** และเลือก **Romanization Engine** หรือ **Google Translate / Cloud API** เมื่อเปิด **Smart DJ** (ซึ่งระบบเต็มประสิทธิภาพแบบ Native จะย้ายไป **Rust Core + Flutter** ใน `v1.0`)

---

## Privacy & Data Transparency

Before installing or using **Lyrisp**, here is a transparent summary of what data is sent online vs. kept strictly on your device:

| Category | What is collected / used | Where it stays |
| --- | --- | --- |
| **Anonymous Device Hash** | Randomly generated local ID hashed with `SHA-256` (no name, email, or account link) | Lyrisp backend |
| **Listening Stats (Replay)** | Play counts, listening duration, top tracks/artists/genres, and listening hours *(only when Online Sync is enabled)* | Lyrisp backend *(can be disabled in Settings)* |
| **AutoMix ML & Feedback** | Track BPM, key difference, crossfade duration, DJ mode, early skips (`<10s`), and Smooth/Clashing votes to train better AutoMix transitions | Lyrisp backend *(can be disabled in Settings)* |
| **Lyrics & User Reports** | AI translation drafts, missing-lyrics reports, and issue/bad-artwork reports you submit *(with app version & OS name)* | Lyrisp backend |
| **Spotify OAuth & Personal AI Keys** | Encrypted at rest with **AES-256-GCM** and owner-only file permissions | **100% Local on your PC (never sent to Lyrisp servers)** |
| **Local LLM (`Ollama / Gemma 4`)** | Runs strictly on `127.0.0.1` | **100% Local on your PC** |

> **We NEVER collect:** your real name, email address, passwords, phone number, GPS location, or personal files. You can turn off Online Telemetry Sync at any time under **Settings → Online Telemetry Sync**.

---

## Roadmap

- **v0.1 (Current):** Desktop Liquid Glass UI, Standard/Deluxe installers, hardened backend & local engine auth, online patch & reporting system, Spotify OAuth PKCE sync, and live YouTube view count display.
- **v1.0 (Planned):** Clean-room rewrite of **Lyrisp** using a **Rust Core** (real-time DSP AutoMix + **ONNX Runtime** AI stems, removing Python/PyTorch overhead) paired with a **Flutter UI** focused on smooth performance, high memory safety, and the lowest possible RAM & CPU usage.
- **Android (Near Future):** Share the same **Rust Core + Flutter UI** stack to ship natively to **Android** alongside Windows and macOS once the AutoMix ML model is trained and validated.

---

## Credits

- **Initial Playback & InnerTube Reference:** [rezapranata089-bit/Zenith](https://github.com/rezapranata089-bit/Zenith) (base music playback logic; the desktop UI, audio engine, backend, security hardening, and upcoming v1.0 Rust + Flutter clean-room rewrite are independently built).
- **Canvas & Lyrics References:** [Boidu](https://github.com/boidushya/artwork.boidu.dev) and [Mochy Music](https://github.com/realidkroo/Mochy-Music) (LiquidFlow inspiration).

