#!/bin/sh
# Fetches the sherpa-onnx AAR into app/libs. The static-link build carries its own ONNX Runtime inside
# libsherpa-onnx-jni.so, so it does not clash with libonnxruntime.so from onnxruntime-android.
set -eu
VERSION=2.0.4
SHA256=0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087
NAME=sherpa-onnx-static-link-onnxruntime-$VERSION.aar
DIR="$(cd "$(dirname "$0")/../.." && pwd)/app/libs"
mkdir -p "$DIR"
if [ -f "$DIR/$NAME" ] && echo "$SHA256  $DIR/$NAME" | shasum -a 256 -c - >/dev/null 2>&1; then
    echo "$NAME is already in place"
    exit 0
fi
curl -fL --retry 3 -o "$DIR/$NAME.part" "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/$NAME"
echo "$SHA256  $DIR/$NAME.part" | shasum -a 256 -c -
mv "$DIR/$NAME.part" "$DIR/$NAME"
echo "Fetched $NAME"
