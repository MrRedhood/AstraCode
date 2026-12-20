#!/usr/bin/env bash
set -euo pipefail
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class 'com.astracode.app.AiChatScreenUiTest#developerJdkCompilesAndRuns' com.astracode.test/androidx.test.runner.AndroidJUnitRunner | tee jdk.log
grep -F 'OK (1 test)' jdk.log
