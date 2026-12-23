#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p build/check
src=app/src/main/java/ru/autolens/camera
javac -encoding UTF-8 -d build/check "$src/SessionFiles.java" "$src/CameraGeneration.java" "$src/ImageOrientation.java" "$src/Road.java" "$src/SessionIndex.java" "$src/TagLayout.java" tests/*Test.java
for name in RoadTest OcrAssociationTest TagLayoutTest SessionIndexTest SessionFilesTest CameraGenerationTest ImageOrientationTest AssetsTest; do
  java -cp build/check "ru.autolens.camera.$name"
done
