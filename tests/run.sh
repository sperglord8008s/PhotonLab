#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
javac -d "$OUT" app/src/main/java/org/photonlab/camera/FilterMath.java tests/FilterMathTest.java
java -cp "$OUT" FilterMathTest
javac -d "$OUT" app/src/main/java/org/photonlab/camera/Registration.java tests/RegistrationTest.java
java -cp "$OUT" org.photonlab.camera.RegistrationTest
