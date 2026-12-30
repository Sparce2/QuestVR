#!/bin/bash
# Abre o app num emulador e imprime o que aconteceu. Uso: dentro do android-emulator-runner.
P=com.example.questvr
adb root; sleep 3
adb install -r app/build/outputs/apk/debug/*.apk
fail=0
open_screen() {
  adb logcat -c
  adb shell am force-stop $P
  adb shell am start -W -n $P/.$1
  sleep 25
  if adb shell pidof $P >/dev/null; then echo "== $1: continua aberto"; else echo "== $1: FECHOU"; fail=1; fi
  adb logcat -d | grep -E "ALVR|QuestVR|AndroidRuntime|FATAL|Fatal signal|panic|DEBUG  *:|questvr|libEGL" | tail -120
  adb exec-out screencap -p > /tmp/$1.png
  python3 - $1 <<'PY'
import sys, io, base64
from PIL import Image
im = Image.open(f"/tmp/{sys.argv[1]}.png").convert("RGB")
print("== brilho por canal (min, max):", im.getextrema())
im.thumbnail((360, 360)); b = io.BytesIO(); im.save(b, "JPEG", quality=45)
print("IMG", sys.argv[1], base64.b64encode(b.getvalue()).decode())
PY
}
open_screen MainActivity
open_screen SteamVrActivity
# Sair e voltar (o Android recria a tela) e abrir de novo no mesmo processo.
adb shell input keyevent HOME; sleep 3
adb shell am start -n $P/.SteamVrActivity; sleep 8
adb shell input keyevent BACK; sleep 5
adb shell am start -n $P/.SteamVrActivity; sleep 8
if adb shell pidof $P >/dev/null; then echo "== voltar/reabrir: ok"; else echo "== voltar/reabrir: FECHOU"; fail=1; fi
adb logcat -d | grep -E "AndroidRuntime|FATAL|Fatal signal|panic" | tail -40
exit $fail
