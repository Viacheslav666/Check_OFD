#!/usr/bin/env bash
# Сборка установщика агента OFD-Agent-Setup-<версия>.exe (Inno Setup 6) и архива ofd-agent-windows.zip.
# На Linux ISCC.exe запускается через wine (нужны wine и xvfb-run); на Windows — запустите ISCC.exe ofd-agent.iss вручную.
#
# Переменные:
#   OUT_DIR   куда положить .exe и .zip (по умолчанию installer/windows/output)
#   ISCC      путь к ISCC.exe (по умолчанию $WINEPREFIX/drive_c/InnoSetup/ISCC.exe)
#   JRE_DIR   готовая папка Temurin JRE 21 для Windows x64 (иначе скачивается с api.adoptium.net с проверкой SHA256)
#   WINSW_EXE готовый WinSW-x64.exe v2.12.0 (иначе скачивается, SHA256 проверяется)
#   SKIP_BUILD=1  не пересобирать jar
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
INST="$ROOT/installer/windows"
OUT_DIR="${OUT_DIR:-$INST/output}"
VERSION="${VERSION:-2.2.0}"
WINSW_URL="https://github.com/winsw/winsw/releases/download/v2.12.0/WinSW-x64.exe"
WINSW_SHA256="05b82d46ad331cc16bdc00de5c6332c1ef818df8ceefcd49c726553209b3a0da"
API="https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jre&os=windows&vendor=eclipse"
export WINEPREFIX="${WINEPREFIX:-$HOME/.wine}" WINEDEBUG="${WINEDEBUG:--all}"
ISCC="${ISCC:-$WINEPREFIX/drive_c/InnoSetup/ISCC.exe}"

cd "$ROOT"
[ "${SKIP_BUILD:-0}" = "1" ] || mvn -B -q -pl agent,agent-ui -am -DskipTests package

PAY="$INST/payload"
rm -rf "$PAY"; mkdir -p "$PAY/ui"
cp agent/target/ofd-agent-*-exec.jar "$PAY/ofd-agent.jar"
cp agent-ui/target/ofd-agent-ui.jar "$INST/ofd-agent.ico" "$PAY/ui/"
cp agent/src/main/winsw/ofd-agent.xml deploy/agent/agent.yml.example deploy/agent/README.txt "$PAY/"
for s in Install-Agent.ps1 Update-Agent.ps1 Set-AgentAllowedIps.ps1 Uninstall-Agent.ps1 AgentCommon.ps1; do
  cp "scripts/windows/$s" "$PAY/"
done

WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
if [ -n "${JRE_DIR:-}" ]; then
  cp -r "$JRE_DIR" "$PAY/jre"
else
  read -r JRE_NAME JRE_LINK JRE_SHA < <(curl -fsSL "$API" | python3 -c '
import json,sys; p=json.load(sys.stdin)[0]["binary"]["package"]; print(p["name"], p["link"], p["checksum"])')
  curl -fsSL -o "$WORK/$JRE_NAME" "$JRE_LINK"
  echo "$JRE_SHA  $WORK/$JRE_NAME" | sha256sum -c -
  unzip -q "$WORK/$JRE_NAME" -d "$WORK/jre-unpack"
  mv "$WORK/jre-unpack"/*/ "$PAY/jre"
fi
if [ -n "${WINSW_EXE:-}" ]; then cp "$WINSW_EXE" "$PAY/WinSW-x64.exe"; else curl -fsSL -o "$PAY/WinSW-x64.exe" "$WINSW_URL"; fi
echo "$WINSW_SHA256  $PAY/WinSW-x64.exe" | sha256sum -c -

mkdir -p "$OUT_DIR"
cd "$INST"
if command -v wine >/dev/null 2>&1 && [ -f "$ISCC" ]; then
  xvfb-run -a wine "$ISCC" "/DAppVersion=$VERSION" ofd-agent.iss | grep -v -E "Compressing|Reading version"
else
  echo "Нет wine или ISCC.exe ($ISCC): установите Inno Setup 6 в wine-префикс" >&2; exit 1
fi
cp "output/OFD-Agent-Setup-$VERSION.exe" "$OUT_DIR/"

# Архив для установки скриптами (тот же состав, что раньше, плюс ui\)
ZIP="$OUT_DIR/ofd-agent-windows.zip"
rm -f "$ZIP"
python3 - "$PAY" "$ZIP" <<'PY'
import os, sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for base, _, files in os.walk(src):
        for f in files:
            full = os.path.join(base, f)
            z.write(full, os.path.relpath(full, src))
PY
ls -la "$OUT_DIR/OFD-Agent-Setup-$VERSION.exe" "$ZIP"
sha256sum "$OUT_DIR/OFD-Agent-Setup-$VERSION.exe" "$ZIP"
