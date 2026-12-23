#!/usr/bin/env bash
# Times builds of the PetClinic with and without sharing, in turn, and prints a line for each.
#   measure.sh <local repository> <new work directory> <mvn or mvnd> <modules> <narrow, typical or wide> <rounds> [Maven options]
# The prototype must be installed in that local repository. JDK: JAVA_HOME. The first round is not printed.
set -eu
repo=$1 work=$2 mvn=$3 modules=$4 width=$5 rounds=$6; shift 6
"$(cd "$(dirname "$0")" && pwd)/scale.sh" "$modules" "$work"
cd "$work"
for ((i = 0; i <= rounds; i++)); do
  if ((i % 2)); then order="on measure"; else order="measure on"; fi
  for mode in $order; do
    case $mvn in *mvnd) stats=("-Dmvnd.daemonStorage=$work/mvnd-$mode" -Dmvnd.jvmArgs=-Dsharedjavac.stats=true) ;; *) stats=(-Dsharedjavac.stats=true) ;; esac
    find . -name target -type d -prune -exec rm -rf {} +
    TIMEFORMAT='%R s, %U s user, %S s sys'
    { time "$mvn" -B -Dstyle.color=never "${stats[@]}" -Dmaven.repo.local="$repo" -Dsharedjavac=$mode -P"$width" "$@" test-compile > log 2>&1; } 2> time || { cat log; exit 1; }
    if ((i)); then echo "$mode: $(cat time); $(grep -o 'sharedjavac: .* compilations.*' log | cut -d' ' -f2-)"; fi
  done
done
case $mvn in *mvnd) for mode in on measure; do "$mvn" "-Dmvnd.daemonStorage=$work/mvnd-$mode" --stop > /dev/null; done ;; esac
