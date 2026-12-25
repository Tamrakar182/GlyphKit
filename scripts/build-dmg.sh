#!/usr/bin/env bash
# Tests the Mac window and builds its DMG into build/mac, named after the version and the processor.
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(sed -n 's/^ *version = "\(.*\)"$/\1/p' build.gradle.kts)
JAVA_HOME=$(scripts/mac-jdk.sh); export JAVA_HOME
rm -rf build/mac desktopApp/build/compose/binaries/main/dmg
./gradlew :desktopApp:test :desktopApp:packageDmg
mkdir -p build/mac
cp desktopApp/build/compose/binaries/main/dmg/*.dmg "build/mac/glyphkit-$version-mac-$(uname -m).dmg"
