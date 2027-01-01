#!/bin/bash
# Boots Android 1.5 in the classic emulator and runs the instrumentation test.
set -eu
EMU="$RUNNER_TEMP/oldsdk/tools"
IMG="$(dirname "$(find "$ANDROID_HOME/platforms/android-3" -name system.img | head -1)")"
echo "system image: $IMG"
ls -l "$IMG"
ADB="$ANDROID_HOME/platform-tools/adb"
mkdir -p results avd

export ANDROID_SDK_ROOT="$ANDROID_HOME"
export LD_LIBRARY_PATH="$EMU/lib64:$EMU/lib64/qt/lib"
ARGS="-sysdir $IMG -system $IMG/system.img -ramdisk $IMG/ramdisk.img"
if [ -f "$IMG/kernel-qemu" ]; then ARGS="$ARGS -kernel $IMG/kernel-qemu"; fi
cp "$IMG/userdata.img" avd/userdata.img
cp "$IMG/userdata.img" avd/userdata-qemu.img
"$EMU/emulator64-arm" $ARGS -datadir avd -data avd/userdata-qemu.img -initdata avd/userdata.img \
    -skindir "$ANDROID_HOME/platforms/android-3/skins" -skin HVGA -memory 256 \
    -no-window -no-audio -no-boot-anim -gpu off > results/emulator.log 2>&1 &
EMU_PID=$!

booted=
for i in $(seq 1 120); do
    sleep 5
    if ! kill -0 $EMU_PID 2>/dev/null; then echo "emulator exited"; cat results/emulator.log; exit 1; fi
    # Android 1.5 has no sys.boot_completed; wait for the package manager.
    if "$ADB" shell pm path android 2>/dev/null | grep -q package:; then booted=1; break; fi
done
[ -n "$booted" ] || { echo "boot timed out"; cat results/emulator.log; exit 1; }
sleep 60
"$ADB" shell getprop ro.build.version.release
"$ADB" shell input keyevent 82 || true

"$ADB" logcat -c || true
"$ADB" logcat -v time > results/logcat.txt &
"$ADB" install apks/out/legacymail.apk | tee results/install.txt
"$ADB" install apks/build/selftest.apk | tee -a results/install.txt
timeout 900 "$ADB" shell am instrument -w \
    io.github.ahahanoda.legacymail.selftest/.SelfTest | tr -d '\r' | tee results/selftest.txt
for n in account inbox view compose; do
    "$ADB" pull /data/data/io.github.ahahanoda.legacymail/files/$n.png results/$n.png || true
done
sleep 3
echo "--- log excerpts"
grep -E "SelfTest|VerifyError|dalvikvm.*(Could not|Unable|VFY|rejecting)|AndroidRuntime" results/logcat.txt | head -150 || true
kill $EMU_PID || true
grep -q "FAILURES: 0" results/selftest.txt
