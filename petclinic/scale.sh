#!/usr/bin/env bash
# Copies the PetClinic to a new directory, with more modules like vets.
#   scale.sh <modules in all, at least 5> <new directory>
set -eu
here=$(cd "$(dirname "$0")" && pwd) n=$1 to=$2
mkdir "$to"
(cd "$here" && tar cf - --exclude target .mvn pom.xml model vets owners visits app) | tar xf - -C "$to"
cd "$to"
for ((i = 6; i <= n; i++)); do
  cp -R vets "vets$i"
  mv "vets$i/src/main/java/petclinic/vets" "vets$i/src/main/java/petclinic/vets$i"
  mv "vets$i/src/test/java/petclinic/vets" "vets$i/src/test/java/petclinic/vets$i"
  find "vets$i" -type f -exec sed -i.bak "s/petclinic\.vets/petclinic.vets$i/; s/>vets</>vets$i</" {} +
  find "vets$i" -name '*.bak' -delete
  sed -i.bak "s|    <module>app</module>|    <module>vets$i</module>\n&|" pom.xml
done
rm -f pom.xml.bak
