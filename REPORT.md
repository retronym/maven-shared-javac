# Report

Sharing works for maven-compiler-plugin 3.x with one file added to a build, and changes no class file or error in what was checked. It takes a compile-only build of a five-module PetClinic from 2.9 to 2.2 s, and with a warm `mvnd` from 0.87 to 0.44 s. Apache Druid, whose modules have far more source, gains 6%. The saving grows with the number of modules times the width of the class path. It is larger, in time and in proportion, on a machine whose security software checks file system calls.

## How it was measured

The machine is testbed m4: a MacBook Air (Apple M4, 10 cores, 32 GB) without endpoint security software. It was in light use, no benchmark ran beside a build, and macOS recorded no thermal warning during the longest builds, those of Druid. [A section below](#with-endpoint-security-software) compares a machine that has such software.

Runs alternated between `-Dsharedjavac=measure`, which adds a timer and shares nothing, and `-Dsharedjavac=on`, in an order that changed each round, after unrecorded builds that brought the JARs into the page cache. Figures are medians. "Saved" is the median difference within a round. "In javac" covers a compilation and the closing of its file manager, summed over threads, and with sharing also the closing at the end of the session. Temurin 21 and 25, Maven 3.10.3, mvnd 1.0.6, offline.

## PetClinic

[petclinic](petclinic) is modelled on Spring PetClinic: model, vets, owners, visits and app, 700 lines in all, with its dependencies on Spring Boot 3.5. A module's main class path has 68 JARs and its test class path 126. The build is `test-compile`: 10 compilations.

| | build, wall | in javac, wall | in javac, user CPU | allocated in javac |
|---|---|---|---|---|
| JDK 21, `mvn` (12 rounds) | 2.85 → 2.19 s | 1.50 → 0.84 s | 1.21 → 0.75 s | 735 → 236 MB |
| JDK 21, `mvn -T4` (8) | 2.74 → 2.12 s | 1.74 → 0.94 s | 1.39 → 0.84 s | 736 → 238 MB |
| JDK 25, `mvn` (8) | 2.91 → 2.21 s | 1.57 → 0.88 s | 1.26 → 0.79 s | 753 → 267 MB |
| JDK 25, `mvn -T4` (8) | 2.71 → 2.10 s | 1.75 → 0.97 s | 1.40 → 0.87 s | 753 → 268 MB |
| JDK 21, `mvnd -T1`, warm (10) | 0.87 → 0.44 s | 0.59 → 0.17 s | 0.42 → 0.15 s | 712 → 192 MB |
| JDK 21, `mvnd -T4`, warm (10) | 0.74 → 0.38 s | 0.62 → 0.18 s | 0.43 → 0.15 s | 712 → 192 MB |
| JDK 21, `mvn package`, with its tests (4) | 7.66 → 7.12 s | 1.42 → 0.82 s | 1.15 → 0.72 s | 736 → 237 MB |

The build was faster with sharing in every round. `mvnd` gains most in proportion, because a warm JVM leaves little else to do and the JARs are already open.

What a build does with the JARs, which does not depend on the machine (JFR, `mvn`):

| | not shared | shared |
|---|---|---|
| zip file systems opened for the class path | 970 | 126 |
| read from JARs by javac | 160 MB | 8 MB |
| reads, JDK 21 / JDK 25 | 43,810 / 29,610 | 2,046 / 2,046 |
| `toRealPath` calls by javac and zipfs | 2,031 | 217 |

**Open handles**, sampled with `lsof` during `mvn -T4` on 20 modules: at most 628 for 147 JARs, up to five for one JAR, without sharing; 147, one for each, with it. `mvn` with sharing keeps them until the build ends, and `mvnd` until the next.

## Where the benefit starts

Modules like `vets` were added, and the dependencies varied: narrow has 24 JARs on the main class path and 39 on the test one, typical 68 and 126, wide 217 and 292. JDK 21, `mvn test-compile`, one thread; 4 rounds, or 5 for one and two modules.

| modules | class path | build, wall | saved, wall | saved, user CPU in javac | opens avoided |
|---|---|---|---|---|---|
| 1 | typical | 1.75 → 1.62 s | 0.10 s | 0.09 s | 68 |
| 2 | typical | 2.11 → 1.82 s | 0.28 s | 0.20 s | 262 |
| 5 | narrow | 2.41 → 2.08 s | 0.34 s | 0.26 s | 276 |
| 5 | typical | 2.85 → 2.19 s | 0.66 s | 0.46 s | 844 |
| 5 | wide | 4.13 → 3.12 s | 1.0 s | 0.70 s | 2,253 |
| 20 | narrow | 4.30 → 3.52 s | 1.0 s | 0.67 s | 1,221 |
| 20 | typical | 5.87 → 3.74 s | 2.1 s | 1.4 s | 3,754 |
| 20 | wide | 9.16 → 6.29 s | 2.8 s | 2.0 s | 9,888 |
| 60 | narrow | 8.01 → 6.14 s | 1.9 s | 1.3 s | 3,741 |
| 60 | typical | 11.8 → 7.2 s | 4.6 s | 3.2 s | 11,514 |
| 60 | wide | 21.9 → 12.0 s | 9.6 s | 6.7 s | 30,248 |

- **There is no threshold.** One module with tests already gains, since its two compilations read the same JARs. The saving reaches half a second of the build at somewhat under 1,000 avoided opens: a dozen modules with some 30 JARs each, or five with 70.
- **As a rule,** with twenty modules or more each avoided open saves 0.2 to 0.55 ms of CPU time in user mode and 0.3 to 0.85 ms of the build, least with the widest class path. Smaller builds save more for each, since the code is still cold. The avoided opens are the sum of the class path lengths of all compilations, less the number of distinct JARs.
- **These modules are small**, about 150 lines, so the class path is most of their compilation. Larger modules save the same time out of a longer build.

## I/O or parsing?

Mostly parsing. One class path of 126 JARs opened by itself, JARs in the page cache, warm JVM, JDK 21 ([OpenCost.java](petclinic/OpenCost.java)):

| | wall | user CPU |
|---|---|---|
| resolve the files' real paths | 1.0 ms | 0.2 ms |
| open and close the files | 1.1 ms | 0.1 ms |
| the same, and read their directories, 7.1 MB | 1.7 ms | 0.2 ms |
| open the zip file systems, reading the directories included | 15 ms | 12 ms |
| list every package | 13 ms | 13 ms |
| close the zip file systems | 1.3 ms | 0.3 ms |

- **Of the 0.66 s** that PetClinic saves in javac, 0.46 s is CPU time in user mode, 0.18 s system time, and next to nothing waiting. At the prices above, the real paths and opened files that sharing avoids come to about 0.02 s; what else is in the system time was not looked into.
- **Reading is almost nothing** once the page cache is warm. A cold cache, a slow disk or a network drive would add to the saving; that was not measured.

## With endpoint security software

The same builds on testbed m5-pro (Apple M5 Pro, 18 cores), in ordinary use, with endpoint security software running. The machines differ in more than that, so compare the savings, not the times.

| | m4, without | m5-pro, with |
|---|---|---|
| `stat`, a path of 4 components | 0.7 µs | 1.0 µs |
| `open` and `close` | 6 µs | 32 µs, 14 of them waiting |
| `getattrlist`, which `realpath` makes for each component | 0.9 µs | 31 µs, 18 of them waiting |
| closing the zip file systems of 126 JARs | 1.3 ms | 40 ms |
| PetClinic, `mvn` | 2.85 → 2.19 s (23%) | 3.73 → 2.55 s (32%) |
| PetClinic, `mvnd -T1`, warm | 0.87 → 0.44 s (48%) | 2.28 → 1.06 s (54%) |
| PetClinic, 60 modules | 11.8 → 7.2 s (39%) | 25.2 → 10.0 s (60%) |
| Druid | 80 → 75 s (6%) | 167 → 144 s (14%) |

- **Resolving real paths** makes most of the difference. `ZipFileSystem.close` resolves the JAR's path in order to take itself off a list, and javac resolves it once more when it opens the JAR. Sharing avoids 1,814 such calls in a PetClinic build, about 0.6 s on m5-pro and 0.02 s on m4.
- **The waiting** is time in which the caller does not run, as when another process has to allow the call. The software was not turned off to compare, so that it is the cause is an inference, though its own CPU time follows the opens: 1.3 s during a PetClinic build without sharing, 0.7 s with.

## Apache Druid

The second data point: a large project whose modules have much more source. Version 36.0.0, `test-compile`, 144 compilations, 776 distinct JARs, 24,887 leases. Left out were the distribution, the web console and the integration test modules; checkstyle, PMD, forbidden-apis, enforcer and similar checks were skipped. JDK 21, one thread, `-Xmx4g`, 4 builds each after an unrecorded one, in the order measure, on, on, measure, measure, on, on, measure.

| | not shared | shared |
|---|---|---|
| build, wall | 79.6, 79.0, 83.0, 78.2 s | 75.5, 76.3, 74.6, 75.2 s |
| in javac, wall | 48.5, 47.7, 50.5, 47.4 s | 42.9, 43.7, 42.5, 42.7 s |
| in javac, user CPU | 40.4, 39.5, 41.6, 39.2 s | 36.6, 37.3, 36.2, 36.5 s |
| allocated in javac | 42.5 to 42.9 GB | 33.1 to 33.3 GB |

In the mean the build is 4.6 s faster, or 6%, and javac 5.6 s, or 12%. Each build with sharing was faster than every one without.

## What was checked

- **Unit tests** (15, on JDK 17, 21, 25 and 27) compile with javac alone and with sharing, and compare class files and diagnostics: errors and `-Xlint:all` warnings, multi-release JARs under `--release` and `-source`/`-target`, a manifest's `Class-Path`, processors found on the class path, named, and on a processor path, a module with an automatic module, a broken JAR, a replaced JAR, a file manager reused between releases, 64 compilations on 8 threads, and a JAR whose channel an interrupt closed.
- **The sample** (four modules, one of them modular, one using Lombok from the class path) under `mvn`, `mvn -T4` and `mvnd` 1.0.6: identical class files, the same errors for a broken class and a broken `module-info.java`, and success, failure, success as a JAR in the local repository loses and regains a method under one version. Also identical with plugin 3.11.0 and 3.13.0, and with 3.16.0 under Maven 4.0.0-rc-7.
- **Open handles.** In the `mvnd` process after three builds of the sample, `lsof` shows one handle for each class path JAR, opened by the first build. Lombok has a second one, which it opens itself and leaves open without sharing too.
- **PetClinic** with 20 modules and the wide class path: the 136 class files are identical.
- **Druid.** The 16,038 class files of the ten JDK 21 builds are identical, and so are the 15,225 of the four JDK 25 builds.

## Not covered

- **maven-compiler-plugin 4.** It compiles as before, without sharing. [PLAN.md](PLAN.md) says why. Plugins older than 3.11 are left alone too.
- **Forked compilation**, including any toolchain, and `forceLegacyJavacApi`.
- **The module path and the processor path** are opened by javac for each compilation. A build of modular projects gains only for what stays on its class path.
- **Processors on the class path.** javac's class loader for them opens the class path JARs again, as it does today.
- **JARs outside the local repository**: reactor JARs, system-scoped JARs, and the extra repositories of `maven.repo.local.tail`.
- **Windows.** Not tried. An open JAR can stop another process from replacing it. A SNAPSHOT is therefore closed there when no compilation uses it, which is tested only with the setting forced on, on macOS. Release JARs stay open for the build, and in `mvnd` for the next.
- **The text of a "bad class file" message** would name the path inside the JAR differently, since javac takes the JAR for a directory. Not tested.
- **A build cancelled in `mvnd`** was not tried end to end; the unit test interrupts a read.
- **Memory held in a daemon** between builds, by the directories of the open JARs, was not measured.
