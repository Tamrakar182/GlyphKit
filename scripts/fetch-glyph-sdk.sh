#!/bin/sh
# Downloads Nothing's Glyph SDK, which has no stated licence and so is not kept in this repository.
set -eu
cd "$(dirname "$0")/../androidApp"
mkdir -p libs
curl -sSfL -o libs/download.tmp \
  https://raw.githubusercontent.com/Nothing-Developer-Programme/Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar
# It goes into signed releases, so a file that has changed is refused until someone has looked at it.
sum=$( (sha256sum libs/download.tmp 2>/dev/null || shasum -a 256 libs/download.tmp) | cut -d ' ' -f 1)
if [ "$sum" != 329393019db5f0f987c6245855d13fa273d06756c68829ca0f6ae686ba336da1 ]; then
    rm libs/download.tmp
    echo "Nothing's SDK isn't the file this project was made with (SHA-256 $sum)." >&2
    exit 1
fi
mv libs/download.tmp libs/glyph-matrix-sdk-2.0.aar
echo "Saved androidApp/libs/glyph-matrix-sdk-2.0.aar"
