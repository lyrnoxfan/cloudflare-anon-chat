#!/usr/bin/env bash
# Disposable hardware-accelerated AOSP + Chromium against local Worker only.
set -euo pipefail
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
export ANDROID_SERIAL=emulator-5554
export ANDROID_AVD_HOME="$RUNNER_TEMP/live-cross-avd"
export QA_EVIDENCE="$PWD/android/evidence/live-cross"
mkdir -p "$ANDROID_AVD_HOME" "$QA_EVIDENCE"
emulator_pid=''; worker_pid=''
cleanup() {
 adb logcat -d > "$QA_EVIDENCE/logcat-full.txt" 2>&1 || true
 for p in "$emulator_pid" "$worker_pid"; do [[ -z "$p" ]] || kill "$p" 2>/dev/null || true; done
 for p in "$emulator_pid" "$worker_pid"; do [[ -z "$p" ]] || wait "$p" 2>/dev/null || true; done
}
trap cleanup EXIT
# Fail, rather than use the previously unstable software-only route.
test -c /dev/kvm
sudo chmod a+rw /dev/kvm
emulator -accel-check | tee "$QA_EVIDENCE/acceleration.txt"
"$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd --force --name live-cross --package 'system-images;android-29;default;x86_64' --device pixel_2 <<< no
emulator -avd live-cross -port 5554 -no-window -no-audio -no-snapshot -no-boot-anim -accel on -gpu swiftshader_indirect -memory 2048 -cores 2 > "$QA_EVIDENCE/emulator.log" 2>&1 &
emulator_pid=$!
booted=false
for i in $(seq 1 120); do
 if [[ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then booted=true; break; fi
 kill -0 "$emulator_pid" 2>/dev/null || { cat "$QA_EVIDENCE/emulator.log"; exit 1; }; sleep 2
done
[[ "$booted" == true ]]
adb shell input keyevent 82
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global "$setting" 0; done
adb shell wm size 720x1440
adb shell wm density 320
adb shell settings put system system_locales en-US
adb install android/app/build/outputs/apk/qa/app-qa.apk | tee "$QA_EVIDENCE/install.txt"
adb reverse tcp:8000 tcp:8000
node node_modules/wrangler/bin/wrangler.js d1 migrations apply chat --local --config android/qa-fixture/wrangler.local.json --persist-to "$RUNNER_TEMP/live-cross-worker" > "$QA_EVIDENCE/migrations.log" 2>&1
node node_modules/wrangler/bin/wrangler.js dev --local --ip 127.0.0.1 --port 8000 --config android/qa-fixture/wrangler.local.json --persist-to "$RUNNER_TEMP/live-cross-worker" --var "APP_SECRET:$(openssl rand -hex 32)" > "$QA_EVIDENCE/worker.log" 2>&1 &
worker_pid=$!
up=false
for i in $(seq 1 60); do
 if curl -fsS http://127.0.0.1:8000/ >/dev/null; then up=true; break; fi
 kill -0 "$worker_pid"; sleep 1
done
[[ "$up" == true ]]
git rev-parse HEAD > "$QA_EVIDENCE/source-commit.txt"
git rev-parse HEAD:android/app/src > "$QA_EVIDENCE/android-source-tree.txt"
sha256sum android/app/build/outputs/apk/qa/app-qa.apk > "$QA_EVIDENCE/apk-sha256.txt"
node android/qa-fixture/live-cross.mjs 2>&1 | tee "$QA_EVIDENCE/cross.txt"
