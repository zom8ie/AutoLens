#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p build/check
javac -encoding UTF-8 -d build/check app/src/main/java/ru/autolens/camera/Road.java tests/RoadTest.java
java -cp build/check ru.autolens.camera.RoadTest
