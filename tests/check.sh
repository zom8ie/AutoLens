#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p build/check
src=app/src/main/java/ru/autolens/camera
javac -encoding UTF-8 -d build/check "$src/Road.java" "$src/SessionIndex.java" "$src/TagLayout.java" "$src/FarFocus.java" tests/*Test.java
for name in RoadTest TagLayoutTest SessionIndexTest FarFocusTest; do
  java -cp build/check "ru.autolens.camera.$name"
done
