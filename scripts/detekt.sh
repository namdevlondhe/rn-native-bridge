#!/usr/bin/env bash
# Static analysis for the Kotlin sources, with the detekt CLI. The library's build.gradle stays free of extra
# plugins, because every app that installs the library builds it.
set -euo pipefail
VERSION=1.23.8
SHA256=2ce2ff952e150baf28a29cda70a363b0340b3e81a55f43e51ec5edffc3d066c1  # of the release jar, recorded when this script was written
cd "$(dirname "$0")/.."
JAR="${DETEKT_JAR:-$HOME/.cache/detekt/detekt-cli-$VERSION-all.jar}"
if [ ! -f "$JAR" ]; then
  mkdir -p "$(dirname "$JAR")"
  curl -fsSL -o "$JAR.tmp" "https://github.com/detekt/detekt/releases/download/v$VERSION/detekt-cli-$VERSION-all.jar"
  echo "$SHA256  $JAR.tmp" | sha256sum -c - >/dev/null
  mv "$JAR.tmp" "$JAR"
fi
java -jar "$JAR" \
  --input android/src/main/java,android/src/test/java,example/android/app/src/main/java \
  --config config/detekt/detekt.yml \
  --build-upon-default-config \
  --jvm-target 17
