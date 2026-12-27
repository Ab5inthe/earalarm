#!/bin/bash
# EarAlarm manual build script (no Gradle): aapt2 → javac → d8 → package → sign
# Requires: JDK 17, Android build-tools 34, platform android-34 (android.jar).
# Set ANDROID_TOOLCHAIN to the folder containing build-tools-34/, jdk-17/, platforms/
#   e.g. export ANDROID_TOOLCHAIN=/path/to/android-toolchain
set -e
# Locate toolchain: env var wins, else try $HOME/android-toolchain
if [ -z "$ANDROID_TOOLCHAIN" ]; then
  for d in "$HOME/android-toolchain" "$(cygpath -u "$LOCALAPPDATA" 2>/dev/null)/android-toolchain"; do
    if [ -d "$d/build-tools-34" ]; then ANDROID_TOOLCHAIN="$d"; break; fi
  done
fi
TOOL="${ANDROID_TOOLCHAIN:?Set ANDROID_TOOLCHAIN to a dir containing jdk-17/ and build-tools-34/}"
BT="$TOOL/build-tools-34"
PLAT="$TOOL/platforms/android-34/android.jar"
JAVA="$TOOL/jdk-17/bin/java.exe"
JAVAC="$TOOL/jdk-17/bin/javac.exe"
JAR="$TOOL/jdk-17/bin/jar.exe"
PROJ="$(cd "$(dirname "$0")" && pwd)"

cd "$PROJ"
rm -rf build
mkdir -p build/gen build/obj build/dex

echo "[1/6] aapt2 编译资源"
"$BT/aapt2.exe" compile --dir res -o build/res.zip

echo "[2/6] aapt2 link 生成 R.java + base.apk"
"$BT/aapt2.exe" link -o build/base.apk -I "$PLAT" \
  --manifest AndroidManifest.xml --java build/gen \
  --min-sdk-version 27 --target-sdk-version 34 \
  --version-code 1 --version-name 1.0 \
  --auto-add-overlay build/res.zip

echo "[3/6] javac 编译"
find src build/gen -name "*.java" > build/sources.txt
"$JAVAC" -encoding UTF-8 --release 11 -cp "$PLAT" -d build/obj @build/sources.txt

echo "[4/6] d8 转 dex"
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release \
  --lib "$PLAT" --min-api 27 --output build/dex \
  $(find build/obj -name "*.class")

echo "[5/6] dex 塞进 apk + zipalign"
cp build/base.apk build/withdex.apk
"$JAR" -uf build/withdex.apk -C build/dex classes.dex
"$BT/zipalign.exe" -f 4 build/withdex.apk build/aligned.apk

echo "[6/6] 签名"
export JAVA_HOME="C:\\Users\\YourName\\android-toolchain\\jdk-17"
export PATH="$TOOL/jdk-17/bin:$PATH"
if [ ! -f keystore/debug.keystore ]; then
  mkdir -p keystore
  # NOTE: replace the storepass with your own before publishing your own builds!
  "$TOOL/jdk-17/bin/keytool.exe" -genkeypair -keystore keystore/debug.keystore \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass earalarm2026 -keypass earalarm2026 \
    -dname "CN=earalarm"
fi
"$BT/apksigner.bat" sign --ks keystore/debug.keystore \
  --ks-pass pass:earalarm2026 --ks-key-alias debug \
  --out earalarm.apk build/aligned.apk
"$BT/apksigner.bat" verify --print-certs earalarm.apk | head -5

ls -la earalarm.apk
echo "=== Build done: $PROJ/earalarm.apk ==="
