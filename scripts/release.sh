#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
repo=Tamrakar182/GlyphKit

version=$(sed -n 's/^versionName=//p' gradle.properties)
[ -n "$version" ] || { echo "gradle.properties has no versionName." >&2; exit 1; }

./gradlew --quiet :desktop:test :desktop:distTar
rm -rf build/release
mkdir -p build/release
archive=build/release/glyphkit-$version.tar.gz
cp "desktop/build/distributions/glyphkit-$version.tar.gz" "$archive"
tar tvzf "$archive" | grep -q "^-rwx.*bin/glyphkit-hook$" || { echo "glyphkit-hook isn't executable in $archive." >&2; exit 1; }
sum=$( (sha256sum "$archive" 2>/dev/null || shasum -a 256 "$archive") | cut -d ' ' -f 1)
sed -e "s|@URL@|https://github.com/$repo/releases/download/v$version/glyphkit-$version.tar.gz|" -e "s|@SHA256@|$sum|" packaging/glyphkit.rb > build/release/glyphkit.rb
echo "Built $archive and build/release/glyphkit.rb"
