#!/usr/bin/env bash
# Builds the sample with and without sharing, and compares.
#   check-sample.sh <local repository> <work directory> <mvn or mvnd> [Maven options]
# The prototype must be installed in that local repository. JDK: JAVA_HOME.
set -u
repo=$1 work=$2 mvn=$3; shift 3
here=$(cd "$(dirname "$0")" && pwd)
case $mvn in *mvnd) daemon=("-Dmvnd.daemonStorage=$work/mvnd" -Dmvnd.jvmArgs=-Dsharedjavac.stats=true) ;; *) daemon=(-Dsharedjavac.stats=true) ;; esac
status=0
run() { # directory, log, Maven arguments
  (cd "$1" && log=$2 && shift 2 && "$mvn" -B -Dstyle.color=never "${daemon[@]}" -Dmaven.repo.local="$repo" "$@" > "$log" 2>&1)
}
classes() { (cd "$1" && find . -name '*.class' | sort | xargs sha256sum); }
errors() { grep -E 'ERROR.*\.java|^  (symbol|location)|WARNING.*\.java' "$1" | sed "s|$2||g" | sort -u; }
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1"; status=1; diff <(echo "$2") <(echo "$3") | head -20; fi; }

rm -rf "$work"; mkdir -p "$work"
for mode in off on; do
  s=$work/$mode; cp -R "$here/sample" "$s"; find "$s" -name target -prune -exec rm -rf {} +
  run "$s" first "$@" -Dsharedjavac=$mode package
  classes "$s" > "$work/$mode.classes"
  # An error in main code and one in a test, seen together.
  sed -i.orig 's/return ImmutableList/return ImmutableSet/' "$s/impl/src/main/java/sample/Impl.java"
  sed -i.orig 's/requires org.slf4j;/requires org.slf5j;/' "$s/modular/src/main/java/module-info.java"
  run "$s" broken "$@" -Dsharedjavac=$mode -fae test-compile
  errors "$s/broken" "$s" > "$work/$mode.errors"
  mv "$s/impl/src/main/java/sample/Impl.java.orig" "$s/impl/src/main/java/sample/Impl.java"
  mv "$s/modular/src/main/java/module-info.java.orig" "$s/modular/src/main/java/module-info.java"

  # A JAR of the local repository that changes under one version, which a daemon would otherwise keep open.
  d=$work/dep-$mode; mkdir -p "$d/lib/src/main/java/lib" "$d/use/src/main/java/use"; cp -R "$here/sample/.mvn" "$d/use/"
  head='<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion><groupId>sample.changing</groupId><version>1.0</version>'
  props='<properties><maven.compiler.release>17</maven.compiler.release><project.build.sourceEncoding>UTF-8</project.build.sourceEncoding></properties><build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><version>3.16.0</version></plugin></plugins></build>'
  echo "$head<artifactId>lib-$mode</artifactId>$props</project>" > "$d/lib/pom.xml"
  echo "$head<artifactId>use</artifactId>$props<dependencies><dependency><groupId>sample.changing</groupId><artifactId>lib-$mode</artifactId><version>1.0</version></dependency></dependencies></project>" > "$d/use/pom.xml"
  echo 'package use; class Use { int x = lib.Lib.a(); }' > "$d/use/src/main/java/use/Use.java"
  for method in a b a; do
    echo "package lib; public class Lib { public static int $method() { return 1; } }" > "$d/lib/src/main/java/lib/Lib.java"
    run "$d/lib" log "$@" -Dsharedjavac=$mode install
    run "$d/use" log-$method "$@" -Dsharedjavac=$mode compile
    { grep -o 'BUILD [A-Z]*' "$d/use/log-$method"; errors "$d/use/log-$method" "$d"; } >> "$work/$mode.changes"
  done
done
check "class files" "$(cat "$work/off.classes")" "$(cat "$work/on.classes")"
check "errors" "$(cat "$work/off.errors")" "$(cat "$work/on.errors")"
check "changed JAR" "$(sed s/lib-off/lib/ "$work/off.changes")" "$(sed s/lib-on/lib/ "$work/on.changes")"
check "changed JAR gives success, failure, success" "SUCCESS FAILURE SUCCESS" "$(grep -o 'BUILD [A-Z]*' "$work/on.changes" | cut -d' ' -f2 | xargs)"
[ -s "$work/on.classes" ] && [ -s "$work/on.errors" ] || { echo "FAIL nothing was compiled"; status=1; }
grep -h 'sharedjavac: ' "$work/on/first"
case $mvn in *mvnd) "$mvn" "${daemon[@]}" --stop > /dev/null ;; esac
exit $status
