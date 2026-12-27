#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
repo=Tamrakar182/GlyphKit
version=$(sed -n 's/^ *version = "\(.*\)"$/\1/p' build.gradle.kts)
tag=v$version
fail() { echo "$1" >&2; exit 1; }

[[ $(uname -sm) == "Darwin arm64" ]] || fail "This needs a Mac with Apple silicon."
[[ -z $(git status --porcelain) ]] || fail "There are uncommitted changes, which $tag doesn't have."
published=$(gh api "repos/$repo/commits/$tag" --jq .sha) || fail "Can't find $tag on GitHub. Push the tag first."
[[ $(git rev-parse HEAD) == "$published" ]] || fail "This isn't the code of $tag. Run: git switch --detach $tag"
files=$(gh release view "$tag" --repo "$repo" --json assets --jq '.assets[].name') || fail "There is no release $tag yet. Wait for the Release workflow."
! grep -q '\.dmg$' <<< "$files" || fail "Release $tag already has its Mac files. If only Homebrew is behind, run scripts/update-tap.sh"

JAVA_HOME=$(scripts/mac-jdk.sh); export JAVA_HOME
scripts/build-dmg.sh
dmg=build/mac/glyphkit-$version-mac-arm64.dmg
gh release upload "$tag" "$dmg" --repo "$repo"
scripts/update-tap.sh
echo "Done: https://github.com/$repo/releases/tag/$tag"
