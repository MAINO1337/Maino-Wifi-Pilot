#!/usr/bin/env sh
# Maino WiFi Pilot Gradle bootstrapper.
# The repository intentionally uses Gradle 8.9 without committing the wrapper JAR.
set -eu

APP_HOME="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
GRADLE_VERSION="8.9"
GRADLE_BASE="${GRADLE_USER_HOME:-$HOME/.gradle}/maino-gradle-bootstrap"
GRADLE_HOME="$GRADLE_BASE/gradle-$GRADLE_VERSION"

if [ ! -x "$GRADLE_HOME/bin/gradle" ]; then
  mkdir -p "$GRADLE_BASE"
  ARCHIVE="$GRADLE_BASE/gradle-$GRADLE_VERSION-bin.zip"
  curl --fail --location --retry 3 --retry-delay 2 \
    "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" \
    --output "$ARCHIVE"
  unzip -q -o "$ARCHIVE" -d "$GRADLE_BASE"
  rm -f "$ARCHIVE"
fi

cd "$APP_HOME"
exec "$GRADLE_HOME/bin/gradle" "$@"
