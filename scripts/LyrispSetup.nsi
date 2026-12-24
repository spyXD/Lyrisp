; Lyrisp Desktop Liquid Glass Installer Wrapper (NSIS + WPF Acrylic UI)
; Build with:
;   makensis /DAPP_NAME="Lyrisp" /DEDITION="Standard" /DPAYLOAD_ZIP="payload-std.zip" /DOUT_FILE="LyrispSetup-Standard.exe" /DICON_PATH="desktopOriginal\src\main\resources\lyrisp-icon.ico" scripts\LyrispSetup.nsi

Unicode true

!ifndef APP_NAME
  !define APP_NAME "Lyrisp"
!endif
!ifndef EDITION
  !define EDITION "Unified"
!endif
!ifndef OUT_FILE
  !define OUT_FILE "LyrispSetup.exe"
!endif

Name "${APP_NAME}"
OutFile "${OUT_FILE}"
RequestExecutionLevel user
SilentInstall silent
; payload.zip is already compressed — avoid /SOLID lzma so the installer UI launches in <1s instead of unpacking 338MB first
SetCompress off

!ifdef ICON_PATH
  Icon "${ICON_PATH}"
!endif

VIProductVersion "0.1.0.0"
VIAddVersionKey "ProductName" "${APP_NAME}"
VIAddVersionKey "CompanyName" "Lyrisp Audio"
VIAddVersionKey "FileDescription" "${APP_NAME} ${EDITION} Liquid Glass Installer"
VIAddVersionKey "FileVersion" "0.1.0.0"
VIAddVersionKey "ProductVersion" "0.1"
VIAddVersionKey "LegalCopyright" "Copyright (c) 2026 Lyrisp Audio"

Section "Main"
  InitPluginsDir
  SetOutPath "$PLUGINSDIR"
  File "LyrispInstallerUI.exe"
!ifdef PAYLOAD_ZIP
  File "/oname=payload.zip" "${PAYLOAD_ZIP}"
  ExecWait '"$PLUGINSDIR\LyrispInstallerUI.exe" "${EDITION}" "$PLUGINSDIR\payload.zip"'
!else
  SetOutPath "$PLUGINSDIR\payload"
  File /r "${SRC_DIR}\*.*"
  ExecWait '"$PLUGINSDIR\LyrispInstallerUI.exe" "${EDITION}" "$PLUGINSDIR\payload"'
!endif
SectionEnd
