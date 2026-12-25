#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Offline release APK builder for SonoraOboe ("releases/beta 1.0.apk").
# Uses Android SDK 35 build-tools (aapt2, d8, zipalign, apksigner) + Kotlin 1.9.22 + JDK 21 keytool.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="$ROOT_DIR/build/apk"
RELEASE_DIR="$ROOT_DIR/releases"
APK_NAME="beta 1.0.apk"
OUTPUT_APK="$RELEASE_DIR/$APK_NAME"

BUILD_TOOLS="/opt/android-sdk/build-tools/35.0.0"
AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"
ANDROID_JAR="/opt/android-sdk/platforms/android-35/android.jar"

GRADLE_LIBS="/usr/share/gradle/lib"
KOTLIN_STDLIB="$GRADLE_LIBS/kotlin-stdlib-1.9.22.jar"
KOTLIN_REFLECT="$GRADLE_LIBS/kotlin-reflect-1.9.22.jar"
KOTLIN_COMPILER_CP="$GRADLE_LIBS/*"

KEYSTORE="$BUILD_DIR/sonora-beta-release.jks"
KEY_ALIAS="sonora_beta"
KEY_PASS="sonorabeta10"

echo "=== SonoraOboe Release APK Builder (beta 1.0) ==="
mkdir -p "$RELEASE_DIR" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"
rm -rf "$BUILD_DIR/gen"/* "$BUILD_DIR/classes"/* "$BUILD_DIR/dex"/* \
       "$BUILD_DIR/res.zip" "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

echo "[1/7] Compiling Android resources with aapt2..."
"$AAPT2" compile --dir "$ROOT_DIR/app/src/main/res" -o "$BUILD_DIR/res.zip"

echo "[2/7] Linking APK resources & manifest (versionName='beta 1.0')..."
"$AAPT2" link \
  -o "$BUILD_DIR/unaligned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT_DIR/app/src/main/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 29 \
  --target-sdk-version 35 \
  --version-code 1 \
  --version-name "beta 1.0" \
  "$BUILD_DIR/res.zip"

echo "[3/7] Compiling R.java and Kotlin sources (SDK 35, JVM 17)..."
find "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/r_sources.txt"
javac --release 17 -d "$BUILD_DIR/classes" @"$BUILD_DIR/r_sources.txt"

find "$ROOT_DIR/app/src/main/kotlin" -name "*.kt" | sort > "$BUILD_DIR/kt_sources.txt"
java -cp "$KOTLIN_COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -jvm-target 17 \
  -cp "$ANDROID_JAR:$BUILD_DIR/classes:$KOTLIN_STDLIB:$KOTLIN_REFLECT" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/kt_sources.txt"

echo "[4/7] Converting bytecode + kotlin-stdlib to DEX with d8 (--release)..."
mapfile -t CLASS_FILES < <(find "$BUILD_DIR/classes" -name "*.class" | sort)
"$D8" --release \
  --min-api 29 \
  --lib "$ANDROID_JAR" \
  --output "$BUILD_DIR/dex" \
  "${CLASS_FILES[@]}" \
  "$KOTLIN_STDLIB"

echo "[5/7] Injecting DEX files into APK..."
zip -q -j "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/dex"/classes*.dex

echo "[6/7] Aligning APK with zipalign..."
"$ZIPALIGN" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

echo "[7/7] Signing release test APK (v1/v2/v3)..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -noprompt \
    -keystore "$KEYSTORE" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 3650 \
    -storepass "$KEY_PASS" \
    -keypass "$KEY_PASS" \
    -dname "CN=SonoraOboe Beta, OU=OpenSource MIT, O=SonoraOboe, L=Santiago, C=CL"
fi

"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEY_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$OUTPUT_APK" \
  "$BUILD_DIR/aligned.apk"

echo ""
echo "=== Verifying signed APK ==="
"$APKSIGNER" verify --verbose --print-certs "$OUTPUT_APK"
echo ""
BADGING="$("$AAPT2" dump badging "$OUTPUT_APK")"
printf '%s\n' "$BADGING" | sed -n '1,15p'
echo ""
(cd "$RELEASE_DIR" && sha256sum "$APK_NAME" > "$APK_NAME.sha256")
ls -lh "$OUTPUT_APK" "$OUTPUT_APK.sha256"
cat "$OUTPUT_APK.sha256"
echo "=== Release APK ready: $OUTPUT_APK ==="
