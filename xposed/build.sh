#!/usr/bin/env bash
# Builds the Copy FEN Xposed module APK without Gradle.
# Needs: javac/java (JDK 8+), aapt, zipalign, apksigner, keytool, curl.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
BUILD="$HERE/build"
OUT="$HERE/CopyFenCheckMate.apk"

ANDROID_JAR="${ANDROID_JAR:-$BUILD/android.jar}"
R8_JAR="${R8_JAR:-$BUILD/r8.jar}"
ANDROID_JAR_URL="https://raw.githubusercontent.com/Sable/android-platforms/master/android-28/android.jar"
R8_JAR_URL="https://maven.google.com/com/android/tools/r8/8.3.37/r8-8.3.37.jar"

mkdir -p "$BUILD/stubs" "$BUILD/classes" "$BUILD/dex"

[ -f "$ANDROID_JAR" ] || curl -sL -o "$ANDROID_JAR" "$ANDROID_JAR_URL"
[ -f "$R8_JAR" ] || curl -sL -o "$R8_JAR" "$R8_JAR_URL"

echo "==> compile Xposed API stubs (compile only, never shipped)"
find "$HERE/stubs" -name '*.java' > "$BUILD/stub-sources.txt"
javac -nowarn -source 8 -target 8 -classpath "$ANDROID_JAR" \
    -d "$BUILD/stubs" @"$BUILD/stub-sources.txt"

echo "==> compile module"
find "$HERE/src" -name '*.java' > "$BUILD/module-sources.txt"
javac -nowarn -source 8 -target 8 -classpath "$ANDROID_JAR:$BUILD/stubs" \
    -d "$BUILD/classes" @"$BUILD/module-sources.txt"

echo "==> dex"
rm -f "$BUILD/module.jar" "$BUILD/stubs.jar" "$BUILD/dex/classes.dex"
jar cf "$BUILD/stubs.jar" -C "$BUILD/stubs" .
jar cf "$BUILD/module.jar" -C "$BUILD/classes" .
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 21 \
    --lib "$ANDROID_JAR" --lib "$BUILD/stubs.jar" \
    --output "$BUILD/dex" "$BUILD/module.jar"

echo "==> package"
rm -f "$BUILD/unsigned.apk"
aapt package -f -M "$HERE/AndroidManifest.xml" -I "$ANDROID_JAR" \
    -A "$HERE/assets" -F "$BUILD/unsigned.apk"
rm -rf "$BUILD/apk"
mkdir -p "$BUILD/apk"
cp "$BUILD/dex/classes.dex" "$BUILD/apk/classes.dex"
for abi in arm64-v8a armeabi-v7a; do
    mkdir -p "$BUILD/apk/lib/$abi"
    cp "$HERE/jniLibs/$abi/libstockfish.so" "$BUILD/apk/lib/$abi/libstockfish.so"
done
( cd "$BUILD/apk" && aapt add ../unsigned.apk classes.dex \
    lib/arm64-v8a/libstockfish.so lib/armeabi-v7a/libstockfish.so >/dev/null )

echo "==> align and sign"
zipalign -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
if [ ! -f "$BUILD/debug.keystore" ]; then
    keytool -genkeypair -keystore "$BUILD/debug.keystore" -storepass android \
        -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
apksigner sign --ks "$BUILD/debug.keystore" --ks-pass pass:android \
    --key-pass pass:android --ks-key-alias androiddebugkey \
    --min-sdk-version 21 --v4-signing-enabled false --out "$OUT" "$BUILD/aligned.apk"
apksigner verify --print-certs "$OUT" | head -n 3

echo "built: $OUT"
