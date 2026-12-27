#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
version=$(sed -n 's/^versionName=//p' gradle.properties)
dmg=glyphkit-$version-mac-arm64.dmg
sum=$(gh release view "v$version" --repo Tamrakar182/GlyphKit --json assets --jq ".assets[] | select(.name == \"$dmg\") | .digest | ltrimstr(\"sha256:\")")
[ -n "$sum" ] || { echo "Release v$version has no $dmg." >&2; exit 1; }
mkdir -p build/homebrew/Casks
sed -e "s|@VERSION@|$version|" -e "s|@SHA256@|$sum|" packaging/glyphkit-app.rb > build/homebrew/Casks/glyphkit-app.rb
ruby -c build/homebrew/Casks/glyphkit-app.rb > /dev/null
echo "Wrote build/homebrew. scripts/update-tap.sh publishes it."
