#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
mkdir -p smoke-out
image='system-images;android-35;google_apis;x86_64'
sdkmanager 'emulator' 'platform-tools' "$image" >/dev/null
sudo setfacl -m "u:$USER:rw" /dev/kvm || sudo chown "$USER" /dev/kvm
printf 'no\n' | avdmanager create avd -n meloxTest -k "$image" -d pixel_5
emulator -avd meloxTest -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -memory 3072 -cores 2 >smoke-out/emulator.log 2>&1 &
runner=$!
trap 'kill "$runner" || true' EXIT
adb start-server
for i in {1..120}; do
  kill -0 "$runner" || exit 1
  if [[ $(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; then break; fi
  sleep 2
done
adb shell getprop ro.product.cpu.abilist
adb shell input keyevent 82
adb install --no-streaming apk/*.apk
pkg=com.obihs2501.melox.miuix.dev
capture() {
  adb exec-out screencap -p >"smoke-out/$1.png"
  adb shell uiautomator dump /sdcard/window.xml >/dev/null || true
  adb exec-out cat /sdcard/window.xml >"smoke-out/$1.xml" || true
  adb logcat -d -b crash >smoke-out/crash.log
  if ! adb shell pidof "$pkg" || grep -q "Process: $pkg," smoke-out/crash.log; then
    cat smoke-out/crash.log
    adb logcat -d -s AndroidRuntime:E ActivityTaskManager:W libc:F | tail -120
    exit 1
  fi
}
adb shell am start -W -n "$pkg/com.melox.player.MainActivity"
sleep 10
capture startup
python3 - <<'PY'
import re,subprocess,xml.etree.ElementTree as ET
nodes=list(ET.parse('smoke-out/startup.xml').iter('node'))
buttons=[n for n in nodes if n.get('clickable')=='true' and n.get('enabled')=='true' and n.get('package')=='com.obihs2501.melox.miuix.dev']
assert buttons, 'No interactive content on the welcome screen'
node=max(buttons,key=lambda n:int(re.findall(r'\d+',n.get('bounds'))[1]))
x,y,r,b=map(int,re.findall(r'\d+',node.get('bounds')))
subprocess.run(['adb','shell','input','tap',str((x+r)//2),str((y+b)//2)],check=True)
PY
sleep 6
capture home
adb shell am force-stop "$pkg"
adb shell am start -W -n "$pkg/com.melox.player.MainActivity"
sleep 6
capture restart
