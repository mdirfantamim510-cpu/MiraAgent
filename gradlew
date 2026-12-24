#!/usr/bin/env bash
# Self-contained build script (not the official Gradle wrapper): downloads JDK 17, Gradle and Android SDK once.
set -e
cd "$(dirname "$0")"
TOOLS="$HOME/.mira-build"
SDK="$TOOLS/sdk"
mkdir -p "$TOOLS"

if [ ! -x "$TOOLS/jdk/bin/java" ]; then
  echo "Downloading JDK 17..."
  curl -fL -o "$TOOLS/jdk.tar.gz" "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse"
  mkdir -p "$TOOLS/jdk"
  tar -xzf "$TOOLS/jdk.tar.gz" -C "$TOOLS/jdk" --strip-components=1
fi
export JAVA_HOME="$TOOLS/jdk"

if [ ! -x "$TOOLS/gradle-8.10.2/bin/gradle" ]; then
  echo "Downloading Gradle..."
  curl -fL -o "$TOOLS/gradle.zip" "https://services.gradle.org/distributions/gradle-8.10.2-bin.zip"
  unzip -q -o "$TOOLS/gradle.zip" -d "$TOOLS"
fi

SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKM" ]; then
  echo "Downloading Android tools..."
  curl -fL -o "$TOOLS/cmd.zip" "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
  mkdir -p "$SDK/cmdline-tools"
  rm -rf "$SDK/cmdline-tools/latest" "$SDK/cmdline-tools/cmdline-tools"
  unzip -q -o "$TOOLS/cmd.zip" -d "$SDK/cmdline-tools"
  mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
yes | "$SDKM" --licenses >/dev/null || true
"$SDKM" "platform-tools" "platforms;android-35" "build-tools;34.0.0" >/dev/null

export ANDROID_HOME="$SDK"

# Speaker recognition library and model (downloaded once)
fetch() { [ -s "$1" ] || { mkdir -p "$(dirname "$1")"; curl -fL -o "$1.part" "$2"; mv "$1.part" "$1"; }; }
GH="https://github.com/k2-fsa/sherpa-onnx/releases/download"
for l in ben hin eng; do fetch app/src/main/assets/tessdata/$l.traineddata "https://github.com/tesseract-ocr/tessdata_fast/raw/4.1.0/$l.traineddata"; done
fetch app/libs/sherpa.aar "$GH/v1.13.8/sherpa-onnx-static-link-onnxruntime-1.13.8.aar"
fetch app/src/main/assets/speaker.onnx "$GH/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"
exec "$TOOLS/gradle-8.10.2/bin/gradle" --no-daemon "$@"
