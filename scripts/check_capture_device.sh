#!/usr/bin/env bash
# Disposable emulator only. No device permissions or accessibility services are enabled.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]] || {
    echo "This check requires a GitHub-hosted runner." >&2
    exit 1
}
cd "$(dirname "$0")/.."
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME
ANDROID_AVD_HOME=$(mktemp -d "$RUNNER_TEMP/quib-avd.XXXXXXXX")
emulator_pid=
restore_kvm_owner=
cleanup() {
    local rc=$?
    if [[ -n "$emulator_pid" ]]; then
        kill "$emulator_pid" 2>/dev/null || true
        wait "$emulator_pid" 2>/dev/null || true
    fi
    if [[ -n "$restore_kvm_owner" ]]; then sudo -n chown "$restore_kvm_owner" /dev/kvm; fi
    if (( rc != 0 )); then tail -80 "$ANDROID_AVD_HOME/emulator.log" 2>/dev/null || true; fi
    rm -rf -- "$ANDROID_AVD_HOME"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

app=(dist/*-debug.apk)
[[ ${#app[@]} -eq 1 && -f ${app[0]} ]]
(cd android && ./gradlew --no-daemon :app:assembleDebugAndroidTest)
test_apk=android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
[[ -f "$test_apk" ]]

image='system-images;android-35;google_apis;x86_64'
timeout 600 sdkmanager --install platform-tools emulator "$image" < <(yes)
avdmanager create avd --name quib-check --package "$image" --device pixel_6 <<< no

# Limit KVM access to this hosted runner and restore the initial owner on exit.
[[ -c /dev/kvm ]]
if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
    restore_kvm_owner=$(stat -c %u /dev/kvm)
    sudo -n chown "$(id -u)" /dev/kvm
fi
"$ANDROID_HOME/emulator/emulator" -accel-check
adb start-server
serial=emulator-5554
device=(adb -s "$serial")
if adb devices | grep -q "^$serial[[:space:]]"; then echo "Emulator port in use" >&2; exit 1; fi
"$ANDROID_HOME/emulator/emulator" -avd quib-check -port 5554 \
    -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data -accel on -gpu swiftshader \
    -camera-back none -camera-front none -memory 2048 -cores 2 >"$ANDROID_AVD_HOME/emulator.log" 2>&1 &
emulator_pid=$!
deadline=$((SECONDS+300))
until [[ $(timeout 6 "${device[@]}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; do
    if (( SECONDS > deadline )) || ! kill -0 "$emulator_pid" 2>/dev/null; then
        echo "The test emulator did not boot." >&2
        exit 1
    fi
    sleep 3
done
"${device[@]}" shell input keyevent KEYCODE_WAKEUP
"${device[@]}" shell wm dismiss-keyguard
timeout 90 "${device[@]}" install -t "${app[0]}"
timeout 90 "${device[@]}" install -t "$test_apk"
timeout 180 "${device[@]}" shell am instrument -w \
    com.arbi11.quib27.capture.test/com.arbi11.quib27.CaptureDeviceChecks | tee "$ANDROID_AVD_HOME/result"
if ! grep -Fq CAPTURE_DEVICE_OK "$ANDROID_AVD_HOME/result"; then
    "${device[@]}" logcat -b crash -d -t 80
    exit 1
fi
