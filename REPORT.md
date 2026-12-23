# Report

Sharing works for maven-compiler-plugin 3.x with one file added to a build, and changes no class file or error in what was checked. On Apache Druid, whose compilations read 173 JARs each on average, it saves about a quarter of the time in javac, which is about a tenth of a build that compiles and does little else.

## Measurements

Apache Druid 36.0.0, `mvn -o test-compile` from deleted `target` directories: 144 compilations, 776 distinct JARs, 24,887 leases. Left out were the distribution, the web console and the integration test modules; checkstyle, PMD, forbidden-apis, enforcer and similar checks were skipped. maven-compiler-plugin 3.11.0, Maven 3.10.3, `-Xmx4g`, Temurin. The machine is testbed m5-pro (Apple M5 Pro), and it was in use throughout, with load averages of 4 to 13 before the runs.

Each figure is one build. The runs alternated between `-Dsharedjavac=measure`, which adds a timer and shares nothing, and `-Dsharedjavac=on`. JFR recorded all of them. "In javac" is the wall time of the compilations, summed over threads.

| | not shared | shared |
|---|---|---|
| **JDK 21, one thread**: in javac | 116.8, 97.1, 93.7 s | 78.0, 74.3, 85.1 s |
| whole build | 264, 224, 219 s | 199, 182, 217 s |
| **JDK 25, one thread**: in javac | 96.8, 77.1 s | 72.2, 57.9 s |
| whole build | 256, 197 s | 220, 173 s |
| **JDK 21, `-T6`**: in javac | 164.8, 184.2 s | 106.6, 118.2 s |
| whole build | 125, 142 s | 108, 114 s |

- **Time in javac** falls from a mean of 102 to 79 s on JDK 21 and from 87 to 65 s on JDK 25: 23 and 22 s, or some 160 ms a compilation.
- **The whole build** differs by more than that on one thread (36 and 30 s in the mean). The rest is not due to sharing: time outside javac varied from 108 to 159 s between runs. What sharing accounts for is about 10% of the build.
- **With `-T6`** the build is 22 s shorter in the mean, of 134 s. With two runs a side and this much noise, that is a direction rather than a figure.

The share of the class path in the build, from the JFR samples. This is opening, indexing, listing and closing JARs, reading manifests, finding processors, and leasing:

| | not shared | shared |
|---|---|---|
| JDK 21, one thread | 15% of the build, 34 to 35% of javac | 4.2 to 4.5% of the build |
| JDK 25, one thread | 13 to 14% of the build, 29 to 30% of javac | 3.9% of the build |
| JDK 21, `-T6` | 14% of the build, 30 to 33% of javac | 4.4 to 4.5% of the build |

About 40% of the unshared cost is closing JARs. Most of what is left when sharing is javac listing packages. Allocation in the build falls from 66 to 55.5 GB on JDK 21 and from 59 to 48 GB on JDK 25.

These are figures for a wide class path. The cost grows with the number of JARs times the number of compilations, so a project with twenty dependencies would see little. Running the tests, or the checks skipped here, lowers the share further. `mvnd` was not measured.

## What was checked

- **Unit tests** (14, on JDK 17, 21, 25 and 27) compile with javac alone and with sharing, and compare class files and diagnostics: errors and `-Xlint:all` warnings, multi-release JARs under `--release` and `-source`/`-target`, a manifest's `Class-Path`, processors found on the class path, named, and on a processor path, a module with an automatic module, a broken JAR, a replaced JAR, a file manager reused between releases, 64 compilations on 8 threads, and a JAR whose channel an interrupt closed.
- **The sample** (four modules, one of them modular, one using Lombok from the class path) under `mvn`, `mvn -T4` and `mvnd` 1.0.6: identical class files, the same errors for a broken class and a broken `module-info.java`, and success, failure, success as a JAR in the local repository loses and regains a method under one version. Also identical with plugin 3.11.0 and 3.13.0, and with 3.16.0 under Maven 4.0.0-rc-7.
- **Open handles.** In the `mvnd` process after three builds of the sample, `lsof` shows one handle for each class path JAR, opened by the first build. Lombok has a second one, which it opens itself and leaves open without sharing too.
- **Druid.** The 16,038 class files of the ten JDK 21 builds are identical, and so are the 15,225 of the four JDK 25 builds.

## Not covered

- **maven-compiler-plugin 4.** It compiles as before, without sharing. [PLAN.md](PLAN.md) says why. Plugins older than 3.11 are left alone too.
- **Forked compilation**, including any toolchain, and `forceLegacyJavacApi`.
- **The module path and the processor path** are opened by javac for each compilation. A build of modular projects gains only for what stays on its class path.
- **Processors on the class path.** javac's class loader for them opens the class path JARs again, as it does today.
- **JARs outside the local repository**: reactor JARs, system-scoped JARs, and the extra repositories of `maven.repo.local.tail`.
- **Windows.** An open JAR can stop another process from replacing it, which matters in a daemon. Not tried.
- **The text of a "bad class file" message** would name the path inside the JAR differently, since javac takes the JAR for a directory. Not tested.
- **A build cancelled in `mvnd`** was not tried end to end; the unit test interrupts a read.
- **Memory held in a daemon** between builds, by the directories of the open JARs, was not measured.
