# Sharing open JARs between javac compilations in a Maven JVM

## Problem

Every javac compilation in a Maven build makes a new file manager, and that file manager opens each JAR on its class path and reads its directory again. A module's main and test compilations read much the same JARs, and so do the modules after it. The cost is per compilation and grows with the width of the class path, not with the amount of source. In Zinc, keeping the JARs open as `ZipFileSystem`s and giving javac their root directories took class path set-up for 191 JARs from 213 ms to 18.6 ms. That is a JMH figure for warm code, on a machine whose security software makes opening and closing files slow; what it is worth in a Maven build is one of the questions here.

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
- **When a JAR is written:** nothing is closed first. On macOS and Linux Maven's resolver renames a new JAR over the old one, so an open file system reads the old contents until its last lease ends. A tool that overwrites the JAR in place can break a compilation that is reading it, with or without sharing. On Windows the resolver overwrites in place, and an open handle can stop another process from replacing the JAR, so there a SNAPSHOT is closed as soon as nobody leases it. Release JARs stay open there too.
- **After a cancelled build:** `mvnd` interrupts the threads of a build that is cancelled, and an interrupted read closes the channel under a zip file system without the file system knowing. So a JAR kept from an earlier session is read from before it is leased in the next, and opened again if that fails.
- **JDK range:** 17 and up, where reads of a `ZipFileSystem` take no lock. Below that the extension does nothing.

## Prior art

Nobody was found doing this for Maven. The nearest work is Eclipse's javac integration and `retronym/jarcache`; the other build tools open the JARs again for every compilation. "Read" means the source, issue or post was read, not that it was run; "only found" means known from search results.

**The same idea**

- **[retronym/jarcache](https://github.com/retronym/jarcache)** and its [compiler-dev thread](https://mail.openjdk.org/pipermail/compiler-dev/2025-March/029529.html) (README and thread read). An agent rewrites javac's `FSInfo`, so that zip file systems for JARs matching a pattern are never closed and manifests are read once. With `zipinfo-time=false` it took a Windows build from 750 to 350 s. It works with any build tool, but needs an agent, trusts the pattern to name immutable JARs, and never lets go. `zipinfo-time=false` went into JDK 25 as [JDK-8352642](https://bugs.openjdk.org/browse/JDK-8352642). In the [review](https://git.openjdk.org/jdk/pull/24176#discussion_r2054089055), a javac maintainer said that replacing `jarFsProvider` is not the way, being an implementation detail, and that a custom `JavaFileManager` is. That is the approach here.
- **Eclipse JDT on javac**, [`ZipFileSystemProviderWithCache`](https://github.com/eclipse-jdtls/eclipse.jdt.javac/blob/main/org.eclipse.jdt.core.javac/src/org/eclipse/jdt/internal/javac/ZipFileSystemProviderWithCache.java) and `CachingJarsJavaFileManager` (read). A caching provider behind `FSInfo`, with a file manager whose `close` leaves the JARs open. Everything is closed once no file manager is left, which it learns from a `Cleaner`. Its authors [report good results](https://mail.openjdk.org/pipermail/compiler-dev/2025-March/029724.html), and expect more from keeping symbols, not only file systems. Not reusable here: it needs `--add-exports` for javac and `java.base` internals and depends on Eclipse. It keys on the path alone, though a multi-release JAR reads differently by release. It met [the interrupted channel](https://mail.openjdk.org/pipermail/compiler-dev/2024-December/029054.html) first, and makes channels uninterruptible by reflection. Here a kept JAR is read from before use instead.

**javac**

- **`CacheFSInfo`** (read) keeps canonical paths, file attributes and manifest class paths, for one context or one `Context` factory. No file systems, no invalidation, internal.
- **`JavacTaskPool`** (read) keeps whole compiler contexts per option list, for jshell. It saves far more than opening JARs, but only for the same class path, so two modules would rarely share. Internal.
- **Reusing one file manager** is what the public API offers, and [JDK-8150641](https://bugs.openjdk.org/browse/JDK-8150641) (read) made it fast again in JDK 9 for repeated compilations with one class path. Setting another class path does not close the JARs already open, but the manager is not thread-safe, never looks at a JAR again, and holds one multi-release version.
- **Open issues:** [JDK-8289279](https://bugs.openjdk.org/browse/JDK-8289279) (read) proposes a cache of file systems, because javac opens each JAR twice, for its manifest and for its contents. [JDK-8281316](https://bugs.openjdk.org/browse/JDK-8281316) (read) is a slowdown with many JARs since JDK 8, reported on Windows. Fixed: [JDK-8171294](https://bugs.openjdk.org/browse/JDK-8171294) (read), also about long class paths.
- **sjavac**, a javac server with incremental compilation, was removed in steps, the last being [JDK-8297041](https://bugs.openjdk.org/browse/JDK-8297041) in 2022. [JDK-8276597](https://bugs.openjdk.org/browse/JDK-8276597), a server option for javac itself, was not taken up. (Both only found.)

**Maven**

- **maven-compiler-plugin and plexus-compiler** (source read; JIRA and GitHub issues searched). Nothing on reusing a file manager or keeping JARs open. What was cached is the compiler's class loader, PLXCOMP-202, only found, by way of [WICKET-4523](https://issues.apache.org/jira/browse/WICKET-4523). [MCOMPILER-450](https://issues.apache.org/jira/browse/MCOMPILER-450) (read) is a `ClosedFileSystemException` under `-T 4`, never explained: what a file system closed under another thread looks like to a user, and the reason leases are counted.
- **[mvnd](https://github.com/apache/maven-mvnd)** (README read, issues searched) keeps the JVM, the JIT's code and plugin class loaders between builds. It leaves javac alone, so it adds a longer life for the cache rather than an alternative to it.
- **takari-lifecycle** (read). Its javac compiler makes a [file manager per compilation](https://github.com/takari/takari-lifecycle/blob/master/takari-lifecycle-plugin/src/main/java/io/takari/maven/plugins/compile/javac/CompilerJavac.java). Its JDT compiler shares class path entries through a static [`ClasspathEntryCache`](https://github.com/takari/takari-lifecycle/blob/master/takari-lifecycle-plugin/src/main/java/io/takari/maven/plugins/compile/jdt/ClasspathEntryCache.java), which by default never looks at a file again and, in the mode added for IDEs, compares size and time. Using it means changing compiler and lifecycle.

**Other build tools**

- **Gradle** (read) keeps a compiler daemon, and makes a new [file manager per compilation](https://github.com/gradle/gradle/blob/master/platforms/jvm/java-compiler-worker/src/main/java/org/gradle/api/internal/tasks/compile/JdkJavaCompiler.java). Issues searched: nothing on keeping JARs open for javac.
- **Bazel** (`BlazeJavacMain` read) runs javac in a persistent worker with a new [context and file manager per action](https://github.com/bazelbuild/bazel/blob/master/src/java_tools/buildjar/java/com/google/devtools/build/buildjar/javac/BlazeJavacMain.java), registering `CacheFSInfo`. It attacks the size of the input instead: header JARs, made by [turbine](https://github.com/google/turbine), and class paths reduced to what is needed (neither checked in the source).
- **Buck** ([`Jsr199JavacInvocation`](https://github.com/facebook/buck/blob/main/src/com/facebook/buck/jvm/java/Jsr199JavacInvocation.java) read): a new file manager per invocation. Like Bazel it compiles against smaller ABI JARs (not checked in the source). **Buck2**: no such code found.
- **IntelliJ's JPS** ([`JpsJavacFileManager`](https://github.com/JetBrains/intellij-community/blob/master/build/jvm-rules/jps-builders-6/src/org/jetbrains/jps/javac/JpsJavacFileManager.java) read) forwards to javac's own file manager for each compilation. It caches directory listings of output, not JARs.

**What it teaches**

- The idea is known to work, and javac's maintainers point to a file manager as the place for it.
- Everyone who kept JARs open had to decide when to let go. Never (jarcache), when nobody is left (Eclipse) and "assume unchanged" (takari) each suit one kind of host; a Maven session gives a clear end, so it is used.
- Keeping symbols would save more, and is a change to javac.
- Smaller class paths, as in Bazel and Buck, help every compiler and need nothing kept open, but Maven has no place to declare them.

## Steps

- [x] core, with tests that compare it with plain javac
- [x] plexus adapter and extension
- [x] sample build under `mvn`, `mvn -T`, `mvnd`: same class files, same errors, one handle per JAR, rebuild after a JAR changes
- [x] survey prior art
- [x] measure on a PetClinic, by module count and class path width, and on Apache Druid
- [x] report

Future work: a measurement on a machine without endpoint security; maven-compiler-plugin 4; the module path; sharing with the processor path; Windows.
