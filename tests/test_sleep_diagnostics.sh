#!/usr/bin/env bash
# Standalone JDK 17+ test of the actual production logger using minimal Android fakes.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d)
trap 'rm -rf -- "$dest"' EXIT
base=app/src/main/java/com/lindepuu/mibridge/sleep
javac -d "$dest" $(find tests/diagnostics_stubs -name '*.java' -print) \
  "$base/SleepDiagnosticBuffer.java" "$base/SleepDiagnostics.java" tests/SleepDiagnosticsTest.java
java -cp "$dest" com.lindepuu.mibridge.sleep.SleepDiagnosticsTest
