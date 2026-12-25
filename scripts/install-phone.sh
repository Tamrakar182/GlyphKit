#!/bin/sh
# Builds the phone app and installs it on the phone that is plugged in.
#   scripts/install-phone.sh [serial]    the serial, from adb devices, if several are
set -eu
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
adb=$(command -v adb || echo "$sdk/platform-tools/adb")
[ -x "$adb" ] || { echo "adb wasn't found. Install the Android platform tools or set ANDROID_HOME." >&2; exit 1; }

phone=${1:-}
if [ -z "$phone" ]; then
    # The Phone (2a) calls itself A142. The Plus version adds a letter.
    for each in $("$adb" devices | sed -n 's/	device$//p'); do
        case $("$adb" -s "$each" shell getprop ro.product.model </dev/null | tr -d '\r') in A142*) phone=$each; break ;; esac
    done
fi
[ -n "$phone" ] || { echo "No Nothing Phone (2a) found. Plug it in, turn on USB debugging and accept the question on its screen. For another phone, add its serial from adb devices." >&2; exit 1; }

[ -f androidApp/libs/glyph-matrix-sdk-2.0.aar ] || scripts/fetch-glyph-sdk.sh
./gradlew --quiet :androidApp:assembleDebug
"$adb" -s "$phone" install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
"$adb" -s "$phone" shell am start -n com.glyphkit.android/.MainActivity >/dev/null
echo "GlyphKit is on the phone. Continue with: glyphkit setup"
