#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
model=app/src/main/assets/car_classifier.tflite
tmp="${model}.tmp"
trap 'rm -f "$tmp"' EXIT
cat models/car_classifier.part-* > "$tmp"
printf '%s  %s\n' '633d291969ba65155b0be467022c51c6c0c099f9c9ef08b55756e7ef196d4f20' "$tmp" | shasum -a 256 -c -
mv "$tmp" "$model"
