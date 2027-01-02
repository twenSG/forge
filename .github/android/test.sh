#!/bin/bash
# Starts the app on an emulator and uses it with a virtual controller. usage: test.sh <folder with the app> <folder for pictures>
app=$1; shots=$2; here=$(dirname "$0")
package=forge.app.thor
home=/sdcard/Android/obb/$package/Forge
mkdir -p "$shots"
number=0
picture() { number=$((number + 1)); adb exec-out screencap -p > "$shots/$(printf %02d $number)-$1.png"; echo "STEP $1"; }
fail() { picture failed; adb logcat -d | grep "avc: *denied" | grep forge | tail -5; echo "ANDROID TEST FAILED: $1"; adb logcat -d > "$shots/logcat.txt"; grep -E " $(adb shell pidof $package | tr -d '\r' | cut -d' ' -f1) " "$shots/logcat.txt" | cut -c1-230 | tail -60; exit 1; }
# a crash of the drawing thread leaves a black screen, and Android can start the app again: look in the log, not only for the process
alive() {
  adb logcat -d > "$shots/logcat.txt"
  if grep -q "Process: $package" "$shots/logcat.txt"; then
    grep -A45 "FATAL EXCEPTION" "$shots/logcat.txt" | grep AndroidRuntime | cut -c1-230 | head -120
    fail "crash $1"
  fi
  adb shell pidof $package > /dev/null || fail "the app is gone $1"
}

adb root; sleep 3; adb wait-for-device
adb shell wm size 1080x1920; adb shell wm density 400
adb shell settings put system accelerometer_rotation 0
# over the app that is out now: Android refuses a lower version code, as it did in the build of 1 January 2027
if curl -fsSL --retry 3 -o out-now.apk "https://github.com/${GITHUB_REPOSITORY:-twenSG/forge-rival}/releases/download/android/forge-thor.apk"; then
  adb install out-now.apk && { adb install -r "$app/forge-thor.apk" || fail "install over the old version"; adb uninstall $package; }
fi
code=$("$(ls -d "$ANDROID_HOME"/build-tools/* | tail -1)/aapt" dump badging "$app/forge-thor.apk" | grep -oE "versionCode='[0-9]+'" | grep -oE "[0-9]+")
echo "version code $code"; [ "$code" -gt 2027000000 ] || fail "version code $code is lower than that of an old version"
adb install -g "$app/forge-thor.apk" || fail install
adb shell appops set $package MANAGE_EXTERNAL_STORAGE allow

# the data, as if the app had got it from the release
mkdir data && unzip -q "$app/assets.zip" -d data && cp "$app/version.txt" data/
# the app makes its folder at the first start, so that Android gives it the right owner
adb shell am start -W -n $package/forge.app.Launcher; sleep 20; picture first-start
# the download from the release, as on a new device (the first time there is no release yet)
adb shell input tap 100 936; sleep 25; picture downloading
if gh_data=$(adb shell cat $home/version.txt) && [ -z "$gh_data" ]; then
  for i in $(seq 40); do sleep 10; alive "in the download"; [ -n "$(adb shell cat $home/version.txt | tr -d '\r\n')" ] && break; done
  echo "download: $((i * 10 + 25)) seconds, version $(adb shell cat $home/version.txt)"
fi
sleep 40; picture downloaded
adb shell am force-stop $package; adb logcat -c
real=/data/media/0/Android/obb/$package/Forge
adb shell ls -laZ $real
adb push data/. /data/local/tmp/forge/ > /dev/null || fail data
adb shell "cp -r /data/local/tmp/forge/. $real/ && chown -R \$(stat -c %u:%g $real) $real && chmod -R u+rwX,g+rwX $real && restorecon -R $real; ls -laZ $real | head -6"
adb shell "cat $home/version.txt"
adb shell dumpsys package $package | grep versionName

# the controller must be there before the app starts, as on the Thor
mkfifo pad
(adb shell uinput - < pad > uinput.log 2>&1) &
exec 3> pad
python3 "$here/gamepad.py" 1 >&3
pad() { python3 "$here/gamepad.py" "$@" | tail -n +2 >&3; sleep "$wait"; }
sleep 2; cat uinput.log; adb shell dumpsys input | grep -A3 "Thor Test" | head -5

# the second screen, as a window over the first one
adb shell settings put global overlay_display_devices 1240x1080/420

adb logcat -c
adb shell am start -W -n $package/forge.app.Launcher
sleep 20; alive "at the start"
for i in $(seq 20); do sleep 6; alive "while it loads"; done
picture loaded
adb logcat -d | grep ForgeSecondScreen
wait=2
pad DOWN; picture cursor
pad A; sleep 15; picture home; alive "after the start of the classic mode"
pad DOWN; picture home-cursor
pad RIGHT; picture home-right
pad UP; pad A; sleep 3; picture chosen
pad X; sleep 45; picture started; alive "in a match"
pad SELECT; picture help
alive "at the end"
adb logcat -d | grep -E "ForgeSecondScreen|EGL_|eglMakeCurrent" | tail -10
# not the same picture everywhere
[ "$(md5sum "$shots"/*.png | cut -d' ' -f1 | sort -u | wc -l)" -ge 4 ] || fail "nothing happens on the screen"
echo "ANDROID TEST PASSED"
