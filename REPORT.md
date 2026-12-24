# Report

Sharing works for maven-compiler-plugin 3.x with one file added to a build, and changes no class file or error in what was checked. It takes a compile-only build of a five-module PetClinic from 3.7 to 2.6 s on this machine. **More than half of that is probably the machine's security software.** The part that does not depend on it is 0.37 s of CPU time, about 10% of the build. The saving grows with the number of modules times the width of the class path.

## Read this before any number

The machine is testbed m5-pro (Apple M5 Pro, 18 cores), in use throughout, with endpoint security software running. It inspects file system calls as they happen:

| call, on one path of 4 components | wall | of which waiting |
|---|---|---|
| `stat` | 1.0 µs | 0 |
| `open` and `close` | 32 µs | 14 µs |
| `getattrlist`, which `realpath` makes for each component | 31 µs | 18 µs |

The waiting is time in which the caller does not run, as when another process has to allow the call. That this software causes it was not established, and it was not turned off to compare. Its own CPU time does follow the opens, though: 1.3 s during a PetClinic build without sharing, 0.7 s with.

So **every wall time, and every system time, is inflated here, and so is the saving**. Three figures are not, or hardly: CPU time in user mode, allocation, and the counts of opens and bytes. Tables give user time next to wall time for that reason. "In javac" covers a compilation and the closing of its file manager, summed over threads, and with sharing also the closing at the end of the session.

Runs alternated between `-Dsharedjavac=measure`, which adds a timer and shares nothing, and `-Dsharedjavac=on`, in an order that changed each round, after unrecorded builds that brought the JARs into the page cache. Figures are medians. Temurin 21 and 25, Maven 3.10.3, mvnd 1.0.6, offline.

## PetClinic

[petclinic](petclinic) is modelled on Spring PetClinic: model, vets, owners, visits and app, 700 lines in all, with its dependencies on Spring Boot 3.5. A module's main class path has 68 JARs and its test class path 126. The build is `test-compile`: 10 compilations.

*Wall times inflated by endpoint security; the last two columns are not.*

| | build, wall | in javac, wall | in javac, user CPU | allocated in javac |
|---|---|---|---|---|
| JDK 21, `mvn` (12 rounds) | 3.73 → 2.55 s | 1.9 → 0.73 s | 0.92 → 0.55 s | 757 → 235 MB |
| JDK 21, `mvn -T4` (8) | 3.42 → 2.42 s | 2.2 → 0.83 s | 0.98 → 0.62 s | 757 → 237 MB |
| JDK 25, `mvn` (8) | 3.67 → 2.59 s | 1.9 → 0.77 s | 0.94 → 0.58 s | 774 → 266 MB |
| JDK 25, `mvn -T4` (8) | 3.41 → 2.50 s | 2.2 → 0.88 s | 1.00 → 0.66 s | 775 → 268 MB |
| JDK 21, `mvnd -T1`, warm (10) | 2.28 → 1.06 s | 1.5 → 0.23 s | 0.53 → 0.18 s | 739 → 193 MB |
| JDK 21, `mvnd -T4`, warm (10) | 1.98 → 0.90 s | 1.7 → 0.25 s | 0.53 → 0.18 s | 739 → 193 MB |
| JDK 21, `mvn package`, with its tests (4) | 9.48 → 8.14 s | 2.2 → 0.81 s | 0.97 → 0.59 s | 758 → 237 MB |

The build was faster with sharing in every round but one, of `mvnd -T4`. `mvnd` gains most in proportion, because a warm JVM leaves little else to do and the JARs are already open.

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

*Wall times inflated by endpoint security; user CPU is not.*

| modules | class path | build, wall | saved, wall | saved, user CPU in javac | opens avoided |
|---|---|---|---|---|---|
| 1 | typical | 2.14 → 1.91 s | 0.2 s | 0.09 s | 68 |
| 2 | typical | 2.73 → 2.16 s | 0.6 s | 0.17 s | 262 |
| 5 | narrow | 2.80 → 2.29 s | 0.5 s | 0.16 s | 276 |
| 5 | typical | 3.73 → 2.55 s | 1.2 s | 0.37 s | 844 |
| 5 | wide | 6.79 → 4.00 s | 2.8 s | 0.70 s | 2,253 |
| 20 | narrow | 5.64 → 4.05 s | 1.5 s | 0.54 s | 1,221 |
| 20 | typical | 9.70 → 4.82 s | 4.9 s | 1.4 s | 3,754 |
| 20 | wide | 20.6 → 8.9 s | 12 s | 2.8 s | 9,888 |
| 60 | narrow | 12.7 → 7.9 s | 4.9 s | 1.6 s | 3,741 |
| 60 | typical | 25.2 → 10.0 s | 15 s | 4.1 s | 11,514 |
| 60 | wide | 59.9 → 23.2 s | 37 s | 8.4 s | 30,248 |

- **There is no threshold.** One module with tests already gains, since its two compilations read the same JARs. It starts to matter, at half a second of CPU time, around 1,200 avoided opens: twenty modules with some 30 JARs each, or three with 250.
- **As a rule,** each avoided open saves 0.3 to 0.4 ms of CPU time in user mode, and 1.2 to 1.4 ms of wall time on this machine (more in the smallest builds, where the code is still cold). The avoided opens are the sum of the class path lengths of all compilations, less the number of distinct JARs.
- **These modules are small**, about 150 lines, so the class path is most of their compilation. Larger modules save the same time out of a longer build.

## I/O or parsing?

One class path of 126 JARs opened by itself, JARs in the page cache, warm JVM, JDK 21 ([OpenCost.java](petclinic/OpenCost.java); JDK 25 is the same within 5%):

| | wall, inflated by endpoint security | user CPU |
|---|---|---|
| open and close the files | 5.4 ms | 0.2 ms |
| read their directories, 7.1 MB | 1.3 ms | 0.4 ms |
| parse the directories and build the zip file systems | 20 ms | 17 ms |
| list every package | 20 ms | 19 ms |
| close the zip file systems | 40 ms | 1 ms |

- **Reading is almost nothing** once the page cache is warm. The 160 MB of a PetClinic build took 62 ms in all. A cold cache, a slow disk or a network drive would add to the saving; that was not measured.
- **Closing is one call.** `ZipFileSystem.close` resolves the JAR's real path in order to take itself off a list, and resolving 126 real paths alone takes the same 40 ms. javac resolves each JAR once more when it opens it. At 0.3 ms a call, the 1,814 calls that sharing avoids are about 0.6 s of the 1.2 s that PetClinic saves in javac.
- **So of the 1.2 s**, about 0.37 s is parsing and other work in user mode, 0.6 s is resolving real paths, under 0.1 s is opening files, and the rest is other system time.
- **On a machine without such software**, if resolving a path costs about what a `stat` of each component does, PetClinic would save about 0.4 to 0.5 s in javac, a third to a half of what it saves here. That is an estimate, and the first thing to check on another machine.
- **Path depth matters** to the cost of a real path. The local repository used here is three directories deeper than `~/.m2/repository`, which adds perhaps a third to that part.

## Apache Druid

The second data point: a large project whose modules have much more source. Version 36.0.0, `test-compile`, 144 compilations, 776 distinct JARs, 24,887 leases. Left out were the distribution, the web console and the integration test modules; checkstyle, PMD, forbidden-apis, enforcer and similar checks were skipped. JDK 21, one thread, `-Xmx4g`, in the order measure, on, on, measure, measure, on.

*Wall times inflated by endpoint security; user CPU and allocation are not.*

| | not shared | shared |
|---|---|---|
| build, wall | 184, 159, 157 s | 149, 149, 134 s |
| in javac, wall | 88.3, 75.7, 75.4 s | 55.5, 55.6, 50.5 s |
| in javac, user CPU | 43.9, 40.7, 41.3 s | 38.2, 38.0, 36.2 s |
| allocated in javac | 43.5 to 43.8 GB | 33.3 to 33.6 GB |

- **On this machine** javac takes 26 s less in the mean, and the build 23 s, or 14%.
- **User CPU** falls by 4.5 s. With the estimate above, a machine without such software would save some 5 to 9 s, or 3 to 6% of the build.
- **Earlier runs**, with JFR on and a load average of 4 to 13, were noisier (wall times inflated as above): on JDK 25 the build took 256 and 197 s without sharing against 220 and 173 s, and on JDK 21 with `-T6` 125 and 142 s against 108 and 114 s. In their samples the class path was 13 to 15% of the build's CPU time without sharing, system time included, and 4 to 4.5% with it.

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
- **A machine without endpoint security.** Until one is measured, take the user CPU time as the saving to expect.
- **Memory held in a daemon** between builds, by the directories of the open JARs, was not measured.
