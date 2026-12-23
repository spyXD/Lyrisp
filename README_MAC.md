# Lyrisp Music Player — macOS Guide & Source Package

> [!NOTE]
> **สำหรับผู้ที่ติดตั้งจากไฟล์ `.dmg` (เปิดใช้งานครั้งแรก):**
> * หากขึ้นแจ้งเตือน Gatekeeper ให้ไปที่ **การตั้งค่าระบบ (System Settings) → ความเป็นส่วนตัวและความปลอดภัย (Privacy & Security) → เปิดต่อไป (Open Anyway)** หรือรัน `xattr -cr /Applications/Lyrisp.app`
> * **เปิดแอปแช่ไว้สักครู่ (ประมาณ 2–5 นาที)** ในการเปิดครั้งแรก เพื่อให้ระบบติดตั้ง Audio Engine (`.venv`, PyTorch, AutoMix) ในเบื้องหลังให้เสร็จก่อน — เมื่อพร้อมใช้งาน สถานะมุมซ้ายล่างจะเปลี่ยนจากจุดแดง `Offline` เป็น **จุดสีเขียว** และเล่นเพลงได้ทันที *(เป็นเฉพาะการเปิดครั้งแรกเท่านั้น)*

## วิธีที่ 1: Build เป็นไฟล์ `.dmg` และ `.app` บน MacBook (M1/M2/M3/M4 หรือ Intel)
1. ติดตั้ง **JDK 17 หรือ 21**, **Python 3.10+**, และ **Homebrew** (`brew install ffmpeg portaudio`)
2. ตั้งค่า Audio Engine (ครั้งแรกครั้งเดียว):
   ```bash
   cd pc-audio-engine
   chmod +x run_mac.sh
   ./run_mac.sh
   ```
   *(รอติดตั้งไลบรารีใน `.venv` เสร็จ แล้วกด `Ctrl+C` เพื่อเตรียม Build UI ต่อ — หากต้องการแปลเนื้อเพลงด้วย Local AI ให้ลง Ollama + `ollama pull gemma4:e2b`)*
3. Build ตัวโปรแกรม `.dmg` และ `.app`:
   ```bash
   chmod +x build_mac_app.sh
   ./build_mac_app.sh
   ```
   - ตัวติดตั้ง **`.dmg`** จะอยู่ที่ `desktopOriginal/build/compose/binaries/main/dmg/`
   - ตัวแอป **`.app`** จะอยู่ที่ `desktopOriginal/build/compose/binaries/main/app/Lyrisp.app`

## วิธีที่ 2: เปิดทดสอบรันจาก Source บน Mac ทันที (ไม่ต้องรอลาก `.dmg`)
```bash
chmod +x run_lyrisp_mac.sh
./run_lyrisp_mac.sh
```

## วิธีที่ 3: Build `.dmg` บน Cloud โดยไม่ต้องเปิด Mac
Push โค้ดนี้ขึ้น GitHub แล้วสั่งรัน Workflow `.github/workflows/build-macos-dmg.yml` (`macos-latest`) จากแท็บ Actions เพื่อดาวน์โหลด `.dmg` ได้เลย
