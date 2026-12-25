#!/usr/bin/env bash
set -euo pipefail
apk="${RUNNER_TEMP:?}/astra-airplane-journey/journey.apk"
test -r "$apk"
# Do not ever dismiss Android system dialogs on a physical/user device.
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
# This test uses a fresh disposable starter package only.
cleanup(){ adb shell cmd connectivity airplane-mode disable >/dev/null || true; adb shell svc wifi enable >/dev/null || true; adb uninstall dev.astra.starter >/dev/null || true; }
trap cleanup EXIT
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
test "$(adb shell settings get global wifi_on | tr -d '\r')" = 0
adb install --no-streaming "$apk"
# A cold launch may otherwise be covered by keyguard/status bar or a prior sample's window.
# Only the disposable CI emulator is affected. The actual visible source label is still mandatory.
CI_DIR="$(cd "$(dirname "$0")" && pwd)"
python3 "$CI_DIR/test_airplane_journey_ui.py"
ui_dump="$RUNNER_TEMP/astra-airplane-journey.xml"
remote_dump=/sdcard/astra-airplane-journey.xml

launch_starter(){
    adb shell am start -S -W -n dev.astra.starter/.MainActivity | tee "$1" &&
        grep -F 'Status: ok' "$1"
}

dump_ui(){
    # Never classify a previous dump after a timed-out or failed UIAutomator invocation.
    adb shell rm -f "$remote_dump" &&
        rm -f "$ui_dump.new" &&
        timeout 10s adb shell uiautomator dump "$remote_dump" >/dev/null &&
        adb shell cat "$remote_dump" > "$ui_dump.new" &&
        mv "$ui_dump.new" "$ui_dump"
}

classify_ui(){ python3 "$CI_DIR/airplane_journey_ui.py" "$ui_dump"; }

app_faults_absent(){
    # Recovery may restart the disposable starter, so never hide an actual
    # AstraCode/starter process ANR or crash observed in this emulator.
    local log="$RUNNER_TEMP/astra-airplane-app-faults.log"
    adb logcat -b events -d -s am_anr:I am_crash:I > "$log" &&
        [[ "$(python3 "$CI_DIR/airplane_journey_ui.py" --app-faults "$log")" == clear ]]
}

adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard >/dev/null || true
adb shell cmd statusbar collapse >/dev/null || true
launch_starter "$RUNNER_TEMP/astra-airplane-launch.log"

attempt=0
attempt_limit=18
overlay_recovered=0
while ((attempt < attempt_limit)); do
    attempt=$((attempt+1))
    if dump_ui; then
        state="$(classify_ui)"
        case "$state" in
            verified)
                if ((overlay_recovered)) && ! app_faults_absent; then
                    echo "App/starter ANR or crash observed (or diagnostics unavailable); refusing recovered smoke success"
                    break
                fi
                adb shell pidof dev.astra.starter
                test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
                test "$(adb shell settings get global wifi_on | tr -d '\r')" = 0
                adb shell rm -f "$remote_dump"
                echo "Offline fresh app compiled, tested, signed, installed and displayed edited Kotlin label"
                exit 0
                ;;
            other-anr)
                echo "An app/system error dialog other than an exact supported unrelated system ANR is visible; refusing recovery"
                break
                ;;
            launcher-anr\ *|system-ui-anr\ *)
                if ((overlay_recovered)); then
                    echo "System overlay recurred after the one permitted recovery; failing smoke"
                    break
                fi
                # UI may change between dumps. Check the exact same system dialog
                # and reviewed button coordinates again immediately before injecting a tap.
                cp "$ui_dump" "$RUNNER_TEMP/astra-airplane-system-overlay-anr.xml"
                if ! app_faults_absent; then
                    echo "App/starter ANR or crash observed (or diagnostics unavailable); refusing system overlay recovery"
                    break
                fi
                if [[ "$state" == system-ui-anr\ * ]] &&
                   [[ "$(python3 "$CI_DIR/airplane_journey_ui.py" --system-ui-anr "$RUNNER_TEMP/astra-airplane-app-faults.log")" != confirmed ]]; then
                    echo "System UI title lacks matching latest com.android.systemui ANR event; refusing recovery"
                    break
                fi
                if ! dump_ui; then sleep 1; continue; fi
                current="$(classify_ui)"
                if [[ "$current" == other-anr ]]; then
                    echo "A different app/system error dialog appeared; refusing recovery"
                    break
                fi
                if [[ "$current" != "$state" ]]; then sleep 1; continue; fi
                read -r kind x y <<< "$current"
                overlay_recovered=1
                if [[ "$kind" == system-ui-anr ]]; then
                    echo "Dismissing verified unrelated System UI ANR through its Android system Wait button ($x,$y); no system process killed"
                else
                    echo "Closing verified unrelated Pixel Launcher ANR through its Android system Close app button ($x,$y)"
                fi
                if ! adb shell input tap "$x" "$y"; then
                    echo "Could not dismiss the verified system error dialog"
                    break
                fi

                # Confirm the system dialog actually disappeared. Do not repeatedly
                # tap, and do not dismiss any newly visible app/starter error.
                closed=0
                for close_try in 1 2 3; do
                    sleep 1
                    if dump_ui; then
                        closed_state="$(classify_ui)"
                        if [[ "$closed_state" == other-anr ]]; then
                            echo "Another app/system error appeared after system overlay recovery"
                            break
                        fi
                        if [[ "$closed_state" == verified || "$closed_state" == pending ]]; then
                            closed=1
                            break
                        fi
                    fi
                done
                if ((!closed)); then
                    echo "System error did not disappear after the single verified dialog action"
                    break
                fi

                # Relaunch the same installed and signed starter, never another
                # APK/version. The normal edited-label/live-process checks still apply.
                if ! app_faults_absent; then
                    echo "App/starter ANR or crash observed after system overlay recovery; refusing relaunch"
                    break
                fi
                if ! launch_starter "$RUNNER_TEMP/astra-airplane-relaunch.log"; then
                    echo "Starter relaunch failed after unrelated system overlay recovery"
                    break
                fi
                # A late overlay may consume the original polling window. Allow at
                # most eight fresh observations after this one specific recovery.
                if ((attempt_limit < attempt+8)); then attempt_limit=$((attempt+8)); fi
                ;;
        esac
    fi
    sleep 1
done
echo "Edited label not observed on the disposable starter UI"
adb shell dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' || true
adb shell pidof dev.astra.starter || true
cat "$ui_dump" 2>/dev/null || true
if [[ -f "$RUNNER_TEMP/astra-airplane-system-overlay-anr.xml" ]]; then
    echo "Previously observed system overlay ANR evidence:"
    cat "$RUNNER_TEMP/astra-airplane-system-overlay-anr.xml" || true
fi
if [[ -f "$RUNNER_TEMP/astra-airplane-app-faults.log" ]]; then
    echo "App ANR/crash event evidence:"
    cat "$RUNNER_TEMP/astra-airplane-app-faults.log" || true
fi
adb logcat -d -t 100 || true
exit 1
