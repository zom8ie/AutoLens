#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p build/check
javac -encoding UTF-8 -d build/check app/src/main/java/ru/autolens/camera/SessionFiles.java app/src/main/java/ru/autolens/camera/Road.java app/src/main/java/ru/autolens/camera/SessionIndex.java tests/SessionIndexTest.java
java -cp build/check ru.autolens.camera.SessionIndexTest
