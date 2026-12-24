# maven-shared-javac

A Maven core extension that lets the javac compilations of a build share open class path JARs. Without it every compilation opens each JAR on its class path and reads its directory again. A prototype, for pure Java builds.

- [PLAN.md](PLAN.md): the design, who owns the file systems, and when they are closed
- [REPORT.md](REPORT.md): what was checked, the measurements, and what is not covered

## Use

Install it in a local repository (`mvn install`), and add `.mvn/extensions.xml` to a build, as [sample](sample/.mvn/extensions.xml) does:

```xml
<extensions>
  <extension>
    <groupId>io.github.retronym.sharedjavac</groupId>
    <artifactId>shared-javac-extension</artifactId>
    <version>0.1.0-SNAPSHOT</version>
  </extension>
</extensions>
```

It needs JDK 17 and maven-compiler-plugin 3.11 or a later 3.x, compiling in process. Otherwise it leaves the build as it is.

- `-Dsharedjavac=off`: do nothing.
- `-Dsharedjavac=measure`: add the compiler but share nothing, as a baseline.
- `-Dsharedjavac.stats=true` (a JVM property: in `MAVEN_OPTS`, or `-Dmvnd.jvmArgs` for `mvnd`; plain `mvn` also takes it on the command line): log the time, CPU time and allocation of javac and the number of JARs opened.

## Test

```bash
./test-jdks.sh
```

runs the unit tests on JDK 17, 21, 25 and 27, from `~/.sdkman`.

```bash
./check-sample.sh ~/.m2/repository /tmp/check mvn -T4
```

builds the sample with and without sharing and compares class files, errors, and what happens when a dependency's JAR changes. Give it `mvnd` in place of `mvn` to check the daemon. It empties the work directory it is given, and installs two small artifacts, `sample.changing:lib-on` and `lib-off`, in the repository.

## Measure

```bash
petclinic/measure.sh ~/.m2/repository /tmp/petclinic mvn 5 typical 5
```

builds a PetClinic of five modules with and without sharing in turn. The number of modules and the class path (`narrow`, `typical`, `wide`) can be changed. The work directory must not exist. Security software that inspects file system calls inflates the difference in wall time; the user CPU time is what to compare between machines.

## Licence

[Apache 2.0](LICENSE).
