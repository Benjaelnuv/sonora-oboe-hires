#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Offline build and verification script for SonoraOboe (no internet or NDK required).
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${BUILD_DIR:-$ROOT_DIR/build/offline}"
AAPT2="/opt/android-sdk/build-tools/35.0.0/aapt2"
ANDROID_JAR="/opt/android-sdk/platforms/android-35/android.jar"
GRADLE_LIBS="/usr/share/gradle/lib"
KOTLIN_STDLIB="$GRADLE_LIBS/kotlin-stdlib-1.9.22.jar"
KOTLIN_REFLECT="$GRADLE_LIBS/kotlin-reflect-1.9.22.jar"
JUNIT_JAR="$GRADLE_LIBS/junit-4.13.2.jar"
HAMCREST_JAR="$GRADLE_LIBS/hamcrest-core-1.3.jar"
KOTLIN_COMPILER_CP="$GRADLE_LIBS/*"

echo "=== SonoraOboe Offline Verification ==="
echo "Root:  $ROOT_DIR"
echo "Build: $BUILD_DIR"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/res_compiled" "$BUILD_DIR/gen" "$BUILD_DIR/r_classes" \
         "$BUILD_DIR/main_classes" "$BUILD_DIR/core_classes" "$BUILD_DIR/test_classes" \
         "$BUILD_DIR/runner_classes"

# Step 1: aapt2 compile & link resources + AndroidManifest.xml
echo ""
echo "[1/4] Validating Android resources & Manifest with aapt2..."
if [ -d "$ROOT_DIR/app/src/main/res" ]; then
  "$AAPT2" compile --dir "$ROOT_DIR/app/src/main/res" -o "$BUILD_DIR/res_compiled/resources.zip"
  "$AAPT2" link \
    -o "$BUILD_DIR/base.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$ROOT_DIR/app/src/main/AndroidManifest.xml" \
    --java "$BUILD_DIR/gen" \
    --min-sdk-version 29 \
    --target-sdk-version 35 \
    "$BUILD_DIR/res_compiled/resources.zip"
  find "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/r_sources.txt"
  javac -d "$BUILD_DIR/r_classes" @"$BUILD_DIR/r_sources.txt"
  echo "  -> aapt2 compile/link & R.java compilation PASSED"
else
  echo "  -> ERROR: app/src/main/res missing" >&2
  exit 1
fi

# Step 2: Compile Kotlin core (pure JVM) and full Android main sources against android-35
echo ""
echo "[2/4] Compiling Kotlin core (pure JVM) and Android sources (SDK 35)..."
find "$ROOT_DIR/app/src/main/kotlin/org/hiresplayer/core" -name "*.kt" | sort > "$BUILD_DIR/core_sources.txt"
CORE_COUNT=$(wc -l < "$BUILD_DIR/core_sources.txt")
if [ "$CORE_COUNT" -eq 0 ]; then
  echo "  -> ERROR: No Kotlin core sources found" >&2
  exit 1
fi
# Verify zero android.* imports in core
if grep -rn "^import android\." "$ROOT_DIR/app/src/main/kotlin/org/hiresplayer/core"; then
  echo "  -> ERROR: Forbidden android.* import found in pure core package!" >&2
  exit 1
fi

java -cp "$KOTLIN_COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -jvm-target 17 \
  -cp "$KOTLIN_STDLIB:$KOTLIN_REFLECT" \
  -d "$BUILD_DIR/core_classes" \
  @"$BUILD_DIR/core_sources.txt"
echo "  -> Pure core compiled ($CORE_COUNT files, 0 android.* imports)"

find "$ROOT_DIR/app/src/main/kotlin" -name "*.kt" | sort > "$BUILD_DIR/main_sources.txt"
MAIN_COUNT=$(wc -l < "$BUILD_DIR/main_sources.txt")
java -cp "$KOTLIN_COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -jvm-target 17 \
  -cp "$ANDROID_JAR:$BUILD_DIR/r_classes:$KOTLIN_STDLIB:$KOTLIN_REFLECT" \
  -d "$BUILD_DIR/main_classes" \
  @"$BUILD_DIR/main_sources.txt"
echo "  -> Full Android + Core Kotlin compiled ($MAIN_COUNT files)"

# Step 3: Compile & run JUnit 4 tests
echo ""
echo "[3/4] Compiling and running Kotlin JUnit 4 test suites..."
find "$ROOT_DIR/app/src/test/kotlin" -name "*.kt" | sort > "$BUILD_DIR/test_sources.txt"
TEST_FILE_COUNT=$(wc -l < "$BUILD_DIR/test_sources.txt")
if [ "$TEST_FILE_COUNT" -gt 0 ]; then
  java -cp "$KOTLIN_COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -jvm-target 17 \
    -cp "$BUILD_DIR/core_classes:$KOTLIN_STDLIB:$KOTLIN_REFLECT:$JUNIT_JAR:$HAMCREST_JAR" \
    -d "$BUILD_DIR/test_classes" \
    @"$BUILD_DIR/test_sources.txt"

  cat > "$BUILD_DIR/JUnitBatchRunner.java" <<'EOF'
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;
import java.util.*;

public class JUnitBatchRunner {
    public static void main(String[] args) throws Exception {
        int totalRun = 0;
        int totalFail = 0;
        int totalIgnore = 0;
        for (String clsName : args) {
            Class<?> cls = Class.forName(clsName);
            Result res = JUnitCore.runClasses(cls);
            totalRun += res.getRunCount();
            totalFail += res.getFailureCount();
            totalIgnore += res.getIgnoreCount();
            String status = res.wasSuccessful() ? "PASS" : "FAIL";
            System.out.printf("  [%s] %s -> run=%d, failed=%d, ignored=%d, time=%dms%n",
                    status, clsName, res.getRunCount(), res.getFailureCount(), res.getIgnoreCount(), res.getRunTime());
            for (Failure f : res.getFailures()) {
                System.out.println("    FAILURE: " + f.getTestHeader() + " -> " + f.getMessage());
                if (f.getException() != null) {
                    StackTraceElement[] st = f.getException().getStackTrace();
                    for (int i = 0; i < Math.min(6, st.length); i++) {
                        System.out.println("      at " + st[i]);
                    }
                }
            }
        }
        System.out.printf("TOTAL JUnit4: run=%d, passed=%d, failed=%d, ignored=%d%n",
                totalRun, (totalRun - totalFail), totalFail, totalIgnore);
        if (totalFail > 0 || totalRun == 0) {
            System.exit(1);
        }
    }
}
EOF
  javac -cp "$JUNIT_JAR:$HAMCREST_JAR" -d "$BUILD_DIR/runner_classes" "$BUILD_DIR/JUnitBatchRunner.java"

  mapfile -t TEST_CLASSES < <(
    find "$ROOT_DIR/app/src/test/kotlin" -name "*Test.kt" | sort | while read -r f; do
      rel="${f#$ROOT_DIR/app/src/test/kotlin/}"
      echo "${rel%.kt}" | tr '/' '.'
    done
  )
  echo "  Discovered ${#TEST_CLASSES[@]} JUnit test classes"
  java -cp "$BUILD_DIR/runner_classes:$BUILD_DIR/test_classes:$BUILD_DIR/core_classes:$KOTLIN_STDLIB:$KOTLIN_REFLECT:$JUNIT_JAR:$HAMCREST_JAR" \
    -Dsonora.project.root="$ROOT_DIR" \
    JUnitBatchRunner "${TEST_CLASSES[@]}"
else
  echo "  -> No test files found yet."
fi

# Step 4: Build & run C++17 native Oboe tests via CMake/CTest
echo ""
echo "[4/4] Building and running C++17 native Google Oboe test suite..."
NATIVE_BUILD="$ROOT_DIR/build/native-tests"
rm -rf "$NATIVE_BUILD"
cmake -S "$ROOT_DIR/tests/native" -B "$NATIVE_BUILD" -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build "$NATIVE_BUILD" -j"$(nproc)"
ctest --test-dir "$NATIVE_BUILD" --output-on-failure

echo ""
echo "=== ALL OFFLINE CHECKS PASSED ==="
