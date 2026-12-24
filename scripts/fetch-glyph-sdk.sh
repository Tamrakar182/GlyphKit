#!/bin/sh
# Downloads Nothing's Glyph SDK, which has no stated licence and so is not kept in this repository.
set -eu
cd "$(dirname "$0")/../androidApp"
mkdir -p libs
curl -sSfL -o libs/glyph-matrix-sdk-2.0.aar \
  https://raw.githubusercontent.com/Nothing-Developer-Programme/Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar
echo "Saved androidApp/libs/glyph-matrix-sdk-2.0.aar"
