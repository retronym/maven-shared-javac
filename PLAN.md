# Sharing open JARs between javac compilations in a Maven JVM

## Problem

Every javac compilation in a Maven build makes a new file manager, and that file manager opens each JAR on its class path and reads its directory again. A module's main and test compilations read much the same JARs, and so do the modules after it. The cost is per compilation and grows with the width of the class path, not with the amount of source. In Zinc, keeping the JARs open as `ZipFileSystem`s and giving javac their root directories took class path set-up for 191 JARs from 213 ms to 18.6 ms. That is a JMH figure for warm code; what it is worth in a Maven build is one of the questions here.

## How Maven runs javac

| | in process | reused between modules |
|---|---|---|
| maven-compiler-plugin 3.x | `CompilerManager` finds the plexus `Compiler` called `javac`; it calls its injected `InProcessCompiler`, whose only implementation (`JavaxToolsCompiler`) uses `javax.tools` | the plugin's class realm, and `JavacTool` instances (`compilerReuseStrategy`), which hold no class path state. The file manager is new for each compilation |
| maven-compiler-plugin 4.x (Maven 4) | `javax.tools` directly: the system compiler, or the `ServiceLoader` provider whose `name()` is the `compilerId` | nothing beyond the realm |

`fork=true`, or a toolchain, runs a new javac process, which can share nothing. `forceLegacyJavacApi` calls `com.sun.tools.javac.Main` and never makes a `javax.tools` file manager. Both are left as they are.

## Hook

A core extension (`.mvn/extensions.xml`), and nothing else for the user to configure. It has three parts:

- **core** wraps `javax.tools.JavaCompiler` and holds the shared file systems. It has no dependency outside the JDK. The extension exports it, so every plugin realm sees the same classes and the same cache, however often a realm is recreated.
- **plexus** is a plugin dependency that the extension adds to maven-compiler-plugin once the projects are read. It is an `InProcessCompiler` with a higher priority than plexus's own.
- **extension** opens and ends a session on the cache around each Maven session.

This covers maven-compiler-plugin 3.11 and later 3.x. 4.x has a hook too, the `compilerId` service, but Maven 4 gives a plugin written for its new API a realm that does not see what an extension exports. The plugin would get a copy of the cache with no session. Reaching the one cache would take a bridge made of JDK types only, such as a function in the system properties. That is future work, for when 4.x is released.

Alternatives:

- **A plexus `Compiler` with its own `compilerId`.** 3.x also uses `compilerId` as the name of the tool to find in a toolchain, so a build with a toolchain would silently fall back to the `javac` of `JAVA_HOME`. It also needs a POM change.
- **The plugin dependency without an extension.** Nothing then says when a session ends, and each plugin realm has a cache of its own.
- **A patched plugin.** Pins the plugin version of every build that wants it.

## Giving javac the shared JARs

javac gets its own `JavacFileManager`, not a wrapper. The wrapper made by `getStandardFileManager` only records the class path; `getTask` sets the roots of the shared file systems on the real file manager and passes that to javac. This matters because javac leaves out some checks for a file manager that is not its own, such as the warning about `-source` without a system module path.

- **Multi-release JARs.** javac reads a JAR at the version of its *target*: `--release`, else `-target`, else the running JDK. A JAR that is not multi-release has one file system whatever the version; one that is has a file system per version.
- **`Class-Path` in a manifest.** javac follows it for a JAR but not for a directory, so the wrapper expands it. The list is read once per JAR.
- **Annotation processors.** `-processorpath` is untouched: javac opens it as it does today. Without one, javac loads processors from the class path, through a class loader it can not make from the root of a zip file system. If no JAR has a processor, javac is given an empty processor path. If one has, javac gets a class loader over the original files, which is what it would have made. This opens the class path JARs again, so such builds gain less.
- **Module path.** Left to javac. It names an automatic module by its file name, which a file system root has not. The class path of a modular project is still shared.
- **Anything not understood** (an option that is not parsed, a JAR that can not be opened, a wildcard) goes to javac unchanged.

## Ownership and invalidation

The cache in **core** owns the file systems. A file manager leases them until it is closed, and a file system is closed only when nobody leases it.

- **What is shared:** JARs under the local repository. A reactor module's `target/classes` and `target/*.jar`, and system-scoped JARs, go to javac as files, since a later phase may rewrite them.
- **When it is checked:** size, modification time and file key are read for every JAR on every lease. A JAR that differs is opened again, and the old file system is closed when its last lease ends.
- **When it is closed:** at the end of the session. In a daemon (`mvnd`), JARs that the session used stay open for the next one, except SNAPSHOTs. A JAR the last session did not use is closed, so what is open is bounded by one build.
- **After a cancelled build:** `mvnd` interrupts the threads of a build that is cancelled, and an interrupted read closes the channel under a zip file system without the file system knowing. So a JAR kept from an earlier session is read from before it is leased in the next, and opened again if that fails.
- **JDK range:** 17 and up, where reads of a `ZipFileSystem` take no lock. Below that the extension does nothing.

## Steps

- [x] core, with tests that compare it with plain javac
- [x] plexus adapter and extension
- [x] sample build under `mvn`, `mvn -T`, `mvnd`: same class files, same errors, one handle per JAR, rebuild after a JAR changes
- [x] measure on Apache Druid
- [x] report

Future work: maven-compiler-plugin 4; the module path; sharing with the processor path; Windows.
