#!/usr/bin/env bash
# Starts an emulator in the cloud build. Stops at once, with the reason, if the emulator closes.
set -euo pipefail
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules > /dev/null
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
SDK="$ANDROID_HOME/cmdline-tools/latest/bin"
ADB="$ANDROID_HOME/platform-tools/adb"
IMG="system-images;android-$1;google_apis;x86_64"
mkdir -p "$ANDROID_AVD_HOME" # The tools and the emulator otherwise look in different folders.
(yes 2> /dev/null || true) | "$SDK/sdkmanager" emulator platform-tools "$IMG" > /dev/null
echo no | "$SDK/avdmanager" create avd -n phone -k "$IMG" -d pixel_5 > /dev/null
# swiftshader_indirect makes the emulator itself crash on Android 14 and newer when the vault is created.
nohup bash -c '"$@"; echo "Emulator quit with code $?"' _ "$ANDROID_HOME/emulator/emulator" -avd phone -no-window -no-audio -no-boot-anim -no-snapshot -memory 4096 -cores 4 -gpu swangle_indirect > emulator.log 2>&1 &
pid=$!
stop() { echo "::error::$1 $(grep -iE 'error|fatal|panic|unknown' emulator.log | head -4 | tr '\n' ' ')"; tail -40 emulator.log; exit 1; }
for _ in $(seq 120); do
  kill -0 $pid 2> /dev/null || stop "The emulator closed."
  [ "$("$ADB" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && { echo "Ready after ${SECONDS}s"; echo "$ANDROID_HOME/platform-tools" >> "$GITHUB_PATH"; exit 0; }
  sleep 2
done
stop "The emulator didn't start within 4 minutes."
