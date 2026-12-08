#!/usr/bin/env bash
# Compile and test the platform-independent core without the Android SDK.
# Needs only a JDK and a Gradle install (for its bundled Kotlin compiler and JUnit).
set -euo pipefail
cd "$(dirname "$0")"
L="${GRADLE_LIB:-/opt/gradle/lib}"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
CP=$(ls "$L"/kotlin-compiler-embeddable-*.jar "$L"/kotlin-stdlib-*.jar "$L"/kotlin-reflect-*.jar "$L"/kotlin-script-runtime-*.jar "$L"/trove4j-*.jar "$L"/annotations-*.jar "$L"/kotlinx-coroutines-core-jvm-*.jar | tr '\n' ':')
LIBS=$(ls "$L"/kotlin-stdlib-[0-9]*.jar "$L"/junit-4*.jar "$L"/hamcrest-core-*.jar "$L"/kotlinx-coroutines-core-jvm-*.jar | tr '\n' ':')
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$LIBS" -d "$OUT" core/src
java -cp "$OUT:$LIBS" org.junit.runner.JUnitCore online.dhiva404.thulirai.core.CoreTest online.dhiva404.thulirai.core.CallTest
