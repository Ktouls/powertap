#!/usr/bin/env bash
#
# Build PowerTap without Gradle (aapt2 + javac + d8 + zipalign + apksigner).
# Requires: JDK 17+, Android SDK platform + build-tools.
#
# Environment:
#   ANDROID_HOME   SDK path (default: /opt/android-sdk)
#   BUILD_TOOLS    build-tools dir (default: $ANDROID_HOME/build-tools/36.1.0)
#   ANDROID_JAR    android.jar (default: $ANDROID_HOME/platforms/android-36/android.jar)
#   AAPT2          aapt2 command (default: $BUILD_TOOLS/aapt2)
#   KEYSTORE / KS_PASS / KEY_ALIAS / KEY_PASS   signing key (a debug key is generated if KEYSTORE is empty)
#
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.1.0}"
ANDROID_JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
AAPT2="${AAPT2:-$BUILD_TOOLS/aapt2}"
ZIPALIGN="${ZIPALIGN:-$BUILD_TOOLS/zipalign}"
APKSIGNER="${APKSIGNER:-$BUILD_TOOLS/apksigner}"
OUT=build
APK_NAME="${APK_NAME:-PowerTap-v1.4.1.apk}"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/stage/lib/arm64-v8a"

echo "[1/6] aapt2 compile"
$AAPT2 compile --dir app/src/main/res -o "$OUT/res.zip"

echo "[2/6] aapt2 link"
$AAPT2 link -I "$ANDROID_JAR" --manifest app/src/main/AndroidManifest.xml \
    --java "$OUT/gen" -o "$OUT/base.apk" "$OUT/res.zip" \
    --min-sdk-version 23 --target-sdk-version 36

echo "[3/6] javac"
LIBS_CP=$(find app/libs -name '*.jar' 2>/dev/null | tr '\n' ':')
javac -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$BUILD_TOOLS/core-lambda-stubs.jar" -nowarn -encoding UTF-8 \
    -classpath "$LIBS_CP" -d "$OUT/classes" $(find app/src/main/java "$OUT/gen" -name '*.java')

echo "[4/6] d8"
jar cf "$OUT/classes.jar" -C "$OUT/classes" .
LIB_JARS=$(find app/libs -name '*.jar' 2>/dev/null)
"$BUILD_TOOLS/d8" --min-api 23 --lib "$ANDROID_JAR" --output "$OUT" "$OUT/classes.jar" $LIB_JARS

echo "[5/6] package"
cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
cp "$OUT/classes.dex" "$OUT/stage/classes.dex"
cp app/src/main/jniLibs/arm64-v8a/libpowertapd.so "$OUT/stage/lib/arm64-v8a/libpowertapd.so"
(cd "$OUT/stage" && zip -q -r "../app-unsigned.apk" .)
"$ZIPALIGN" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"

echo "[6/6] sign"
if [ -n "${KEYSTORE:-}" ]; then
    KS="$KEYSTORE"
    KS_PASS="${KS_PASS:-android}"
    KEY_ALIAS="${KEY_ALIAS:-jdh}"
    KEY_PASS="${KEY_PASS:-android}"
else
    KS="$OUT/debug.keystore"
    KS_PASS="android"
    KEY_ALIAS="powertap"
    KEY_PASS="android"
    if [ ! -f "$KS" ]; then
        keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KEY_PASS" \
            -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
            -dname "CN=PowerTap Debug" >/dev/null 2>&1
    fi
fi
"$APKSIGNER" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
    --ks-key-alias "$KEY_ALIAS" --v1-signing-enabled true --v2-signing-enabled true \
    --out "$APK_NAME" "$OUT/app-aligned.apk"
"$APKSIGNER" verify --print-certs "$APK_NAME" | head -n 4
ls -la "$APK_NAME"
echo "Built $APK_NAME"
