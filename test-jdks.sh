#!/usr/bin/env bash
# Runs the tests of the core module on each installed JDK at once. Any arguments go to Maven.
cd "$(dirname "$0")" || exit 1
logs=$(mktemp -d)
BUILD_JDK=$(ls -d ~/.sdkman/candidates/java/21.* | head -1)
JAVA_HOME=$BUILD_JDK mvn -q -B "$@" -pl core test-compile || exit 1
pids=()
for v in 17 21 25 27; do
  jdk=$(ls -d ~/.sdkman/candidates/java/$v.*-tem | head -1)
  JAVA_HOME=$BUILD_JDK mvn -q -B "$@" -pl core surefire:test -Djvm="$jdk/bin/java" \
    -Dsurefire.reportNameSuffix="jdk$v" -DtempDir="surefire$v" > "$logs/$v" 2>&1 &
  pids+=("$v:$!")
done
status=0
for p in "${pids[@]}"; do
  if wait "${p#*:}"; then echo "JDK ${p%%:*} passed"; else status=1; echo "JDK ${p%%:*} FAILED"; head -40 "$logs/${p%%:*}"; fi
done
exit $status
