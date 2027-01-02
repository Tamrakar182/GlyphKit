#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(sed -n 's/^versionName=//p' gradle.properties | tr -d '\r')
out=build/windows
binaries=desktopApp/build/compose/binaries/main
zip=$out/glyphkit-$version-windows-x64.zip
rm -rf "$out" "$binaries/msi" "$binaries/app"
mkdir -p "$out"
./gradlew :desktop:test :desktopApp:test :desktopApp:packageMsi :desktopApp:createDistributable
cp "$binaries"/msi/*.msi "$out/glyphkit-$version-windows-x64.msi"
"$(cygpath -u "$SYSTEMROOT")/System32/tar.exe" -a -cf "$zip" -C "$binaries/app" GlyphKit
sum=$(sha256sum "$zip" | cut -d ' ' -f 1)
sed -e "s|@VERSION@|$version|g" -e "s|@SHA256@|$sum|" packaging/glyphkit.json > "$out/glyphkit.json"
ls -l "$out"
