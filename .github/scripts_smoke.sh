#!/bin/bash
# Abre o app num emulador e imprime o que aconteceu. Uso: dentro do android-emulator-runner.
P=com.example.questvr
adb root; sleep 3
adb shell dumpsys SurfaceFlinger | grep -m1 "GLES:"
adb install -r app/build/outputs/apk/debug/*.apk
fail=0
open_screen() {
  adb logcat -c
  adb shell am force-stop $P
  adb shell am start -W -n $P/.$1 $2
  sleep 25
  if adb shell pidof $P >/dev/null; then echo "== $1: continua aberto"; else echo "== $1: FECHOU"; fail=1; fi
  adb shell dumpsys activity activities | grep -E "ResumedActivity" | grep -q "$1" || { echo "== $1: NÃO está na tela"; fail=1; }
  if adb logcat -d | grep -qE "UnsatisfiedLinkError.*(alvr|questvr)|NoClassDefFoundError: com\.example"; then echo "== $1: biblioteca não carregou"; fail=1; fi
  adb logcat -d | grep -E "chromium|ALVR|QuestVR|AndroidRuntime|FATAL|Fatal signal|panic|DEBUG  *:|questvr|libEGL" | tail -120
  if [ "$1" = GameActivity ]; then sleep 30; fi
  n=$1${2: -5}; n=${n// /}; adb exec-out screencap -p > /tmp/$n.png
  python3 - $n <<'PY'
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
open_screen GameActivity "--es jogo mundo"
open_screen GameActivity "--es jogo game"
# Sair e voltar (o Android recria a tela) e abrir de novo no mesmo processo.
adb shell input keyevent HOME; sleep 3
adb shell am start -n $P/.SteamVrActivity; sleep 8
adb shell input keyevent BACK; sleep 5
adb shell am start -n $P/.SteamVrActivity; sleep 8
if adb shell pidof $P >/dev/null; then echo "== voltar/reabrir: ok"; else echo "== voltar/reabrir: FECHOU"; fail=1; fi
if adb logcat -d | grep -qE "FATAL EXCEPTION|Fatal signal"; then fail=1; fi
adb logcat -d | grep -E "chromium|ALVR|QuestVR|E AndroidRuntime|FATAL|Fatal signal|panic" | tail -60
exit $fail
