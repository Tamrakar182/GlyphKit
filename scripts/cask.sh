#!/bin/sh
# Writes the Homebrew cask for the Mac window into build/homebrew, for the version in build.gradle.kts.
# Run it once the release has its DMG: the checksum comes from GitHub. It publishes nothing.
set -eu
cd "$(dirname "$0")/.."
version=$(sed -n 's/^ *version = "\(.*\)"$/\1/p' build.gradle.kts)
dmg=glyphkit-$version-mac-arm64.dmg
sum=$(gh release view "v$version" --repo Tamrakar182/GlyphKit --json assets --jq ".assets[] | select(.name == \"$dmg\") | .digest | ltrimstr(\"sha256:\")")
[ -n "$sum" ] || { echo "Release v$version has no $dmg." >&2; exit 1; }
mkdir -p build/homebrew/Casks
sed -e 1d -e "s|@VERSION@|$version|" -e "s|@SHA256@|$sum|" packaging/glyphkit-app.rb > build/homebrew/Casks/glyphkit-app.rb
echo "Copy build/homebrew/Casks/glyphkit-app.rb into Casks/ of https://github.com/Tamrakar182/homebrew-tap"
