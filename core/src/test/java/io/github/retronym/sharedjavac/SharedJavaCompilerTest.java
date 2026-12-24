package io.github.retronym.sharedjavac;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compiles with javac alone and with shared JARs, and expects the same class files and diagnostics. */
class SharedJavaCompilerTest {
    private static final JavaCompiler JAVAC = ToolProvider.getSystemJavaCompiler();
    private static final String JDK = Integer.toString(Runtime.version().feature());

    @TempDir
    Path tmp;

    private Path repo;
    private final SharedJars jars = new SharedJars(false);
    private SharedJars.Session session;
    private int count;

    record Result(boolean success, List<String> diagnostics, Map<String, String> files) {}

    @BeforeEach
    void open() throws IOException {
        repo = Files.createDirectories(tmp.resolve("repo"));
        session = jars.openSession(repo, false);
    }

    @AfterEach
    void close() {
        session.close();
        assertEquals(0, jars.size());
        assertEquals(jars.openedCount(), jars.closedCount());
    }

    // Compiling

    private Path source(String name, String code) throws IOException {
        Path file = tmp.resolve("src" + ++count).resolve(name + ".java");
        Files.createDirectories(file.getParent());
        return Files.writeString(file, code);
    }

    private Result compile(JavaCompiler compiler, List<Path> sources, String... options) throws IOException {
        Path out = Files.createDirectories(tmp.resolve("out" + ++count));
        List<String> args = new ArrayList<>(List.of("-d", out.toString()));
        args.addAll(List.of(options));
        DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
        boolean success;
        try (StandardJavaFileManager files = compiler.getStandardFileManager(collector, null, null)) {
            success = compiler.getTask(null, files, collector, args, null, files.getJavaFileObjectsFromPaths(sources))
                    .call();
        }
        return new Result(success, describe(collector), contents(out));
    }

    private static List<String> describe(DiagnosticCollector<JavaFileObject> collector) {
        List<String> result = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : collector.getDiagnostics())
            result.add(d.getKind() + " " + d.getCode() + " " + d.getLineNumber() + ":" + d.getColumnNumber() + " "
                    + (d.getSource() == null ? "" : d.getSource().toUri()) + " " + d.getMessage(Locale.ENGLISH));
        return result;
    }

    private static Map<String, String> contents(Path dir) throws IOException {
        Map<String, String> result = new TreeMap<>();
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Files::isRegularFile).toList())
                result.put(dir.relativize(file).toString(), HexFormat.of().formatHex(Files.readAllBytes(file)));
        }
        return result;
    }

    private Result both(List<Path> sources, String... options) throws IOException {
        Result expected = compile(JAVAC, sources, options);
        assertEquals(expected, compile(new SharedJavaCompiler(JAVAC, jars), sources, options));
        return expected;
    }

    private static String path(Path... entries) {
        return String.join(File.pathSeparator, Stream.of(entries).map(Path::toString).toList());
    }

    // Making JARs

    private Map<String, byte[]> classes(String name, String code, String... options) throws IOException {
        Result result = compile(JAVAC, List.of(source(name, code)), options);
        assertTrue(result.success(), result.diagnostics().toString());
        Map<String, byte[]> classes = new TreeMap<>();
        result.files().forEach((file, hex) -> classes.put(file, HexFormat.of().parseHex(hex)));
        return classes;
    }

    private Path jar(String name, Map<String, String> attributes, Map<String, byte[]> entries) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.forEach((k, v) -> manifest.getMainAttributes().putValue(k, v));
        Path file = repo.resolve(name);
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(tmp, "jar", null);
        try (OutputStream out = Files.newOutputStream(temp);
                JarOutputStream jar = new JarOutputStream(out, manifest)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue());
            }
        }
        return Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private Path lib(String name, String method) throws IOException {
        return jar(name, Map.of(), classes("Lib", "package lib; public class Lib { public static int " + method + "() { return 1; } }"));
    }

    // The tests

    @Test
    void opensAJarOnce() throws IOException {
        Path lib = lib("lib.jar", "a");
        Path use = source("Use", "class Use { int x = lib.Lib.a(); }");
        assertTrue(both(List.of(use), "-classpath", lib.toString()).success());
        assertTrue(both(List.of(use), "--class-path=" + lib, "--release", "17").success());
        assertTrue(both(List.of(use), "-classpath", lib + File.pathSeparator).success());
        assertEquals(1, jars.openedCount());
        assertEquals(0, jars.closedCount());
    }

    @Test
    void reportsTheSameErrorsAndWarnings() throws IOException {
        Path lib = lib("lib.jar", "a");
        Path bad = source("Bad", "class Bad { int x = lib.Lib.b(); String s = lib.Lib.a(); lib.Missing m; java.util.List l; }");
        String cp = path(lib, repo.resolve("missing.jar"), tmp.resolve("missing"));
        assertFalse(both(List.of(bad), "-classpath", cp, "-Xlint:all").success());
        // The warning about system modules, which javac gives only with its own file manager.
        Path good = source("Good", "class Good { int x = lib.Lib.a(); }");
        Result old = both(List.of(good), "-classpath", cp, "-Xlint:all", "-source", "11", "-target", "11");
        assertTrue(old.diagnostics().toString().contains("compiler.warn.source.no.system.modules.path"), old.toString());
        assertTrue(jars.openedCount() > 0);
    }

    @Test
    void readsMultiReleaseJarsForTheTarget() throws IOException {
        Map<String, byte[]> entries = new TreeMap<>(classes("Lib", "package lib; public class Lib { public static int old() { return 1; } }", "--release", "8"));
        classes("Lib", "package lib; public class Lib { public static int young() { return 1; } }", "--release", "17")
                .forEach((k, v) -> entries.put("META-INF/versions/17/" + k, v));
        Path lib = jar("mr.jar", Map.of("Multi-Release", "true"), entries);
        Path useOld = source("Use", "class Use { int x = lib.Lib.old(); }");
        Path useYoung = source("Use", "class Use { int x = lib.Lib.young(); }");
        String cp = lib.toString();
        assertTrue(both(List.of(useOld), "-cp", cp, "--release", "11").success());
        assertFalse(both(List.of(useYoung), "-cp", cp, "--release", "11").success());
        assertTrue(both(List.of(useYoung), "-cp", cp, "--release", "17").success());
        assertTrue(both(List.of(useYoung), "-cp", cp).success());
        assertTrue(both(List.of(useOld), "-cp", cp, "-source", "11", "-target", "11").success());
        assertFalse(both(List.of(useOld), "-cp", cp, "-source", "11").success());
        // A file system for 11, one for 17, and one for the running JDK if that is another.
        assertEquals(JDK.equals("17") ? 2 : 3, jars.openedCount());
    }

    @Test
    void followsTheClassPathOfAManifest() throws IOException {
        lib("dir/a b.jar", "a");
        Path main = jar("dir/main.jar", Map.of("Class-Path", "a%20b.jar missing.jar http://example.org/x.jar"), Map.of());
        assertTrue(both(List.of(source("Use", "class Use { int x = lib.Lib.a(); }")), "-cp", main.toString()).success());
        assertEquals(2, jars.openedCount());
    }

    private Path processorJar(boolean service) throws IOException {
        Path helper = jar("helper.jar", Map.of(), classes("Helper", "package proc; public class Helper { public static String name() { return \"Made\"; } }"));
        Map<String, byte[]> entries = new TreeMap<>(classes("Proc", """
                package proc;
                import java.util.Set;
                import javax.annotation.processing.*;
                import javax.lang.model.element.TypeElement;
                @SupportedAnnotationTypes("*")
                public class Proc extends AbstractProcessor {
                    private boolean done;
                    @Override public javax.lang.model.SourceVersion getSupportedSourceVersion() { return javax.lang.model.SourceVersion.latest(); }
                    @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
                        if (done) return false;
                        done = true;
                        try (java.io.Writer w = processingEnv.getFiler().createSourceFile(Helper.name()).openWriter()) {
                            w.write("class " + Helper.name() + " {}");
                        } catch (java.io.IOException e) { throw new RuntimeException(e); }
                        return false;
                    }
                }
                """, "-proc:none", "-cp", helper.toString()));
        if (service) entries.put("META-INF/services/javax.annotation.processing.Processor", "proc.Proc\n".getBytes());
        return jar("processor.jar", Map.of(), entries);
    }

    @Test
    void runsProcessorsFromTheClassPath() throws IOException {
        Path processor = processorJar(true);
        String cp = path(lib("lib.jar", "a"), processor, repo.resolve("helper.jar"));
        List<Path> use = List.of(source("Use", "class Use { int x = lib.Lib.a(); }"));
        Result implicit = both(use, "-cp", cp);
        assertEquals(Integer.parseInt(JDK) < 23, implicit.files().containsKey("Made.class"));
        both(use, "-cp", cp, "-source", "11", "-target", "11", "-Xlint:options");
        assertFalse(both(use, "-cp", cp, "-proc:none").files().containsKey("Made.class"));
        assertTrue(both(use, "-cp", cp, "-proc:none").success());
        assertTrue(both(use, "-cp", cp, "-processor", "proc.Proc").files().containsKey("Made.class"));
        assertFalse(both(use, "-cp", repo.resolve("lib.jar").toString(), "-processor", "proc.Proc").success());
        assertFalse(both(use, "-cp", cp, "-Xplugin:Missing").success());
        assertEquals(3, jars.openedCount());
    }

    @Test
    void runsProcessorsFromTheProcessorPath() throws IOException {
        Path processor = processorJar(true);
        String lib = lib("lib.jar", "a").toString();
        Result result = both(List.of(source("Use", "class Use { int x = lib.Lib.a(); }")),
                "-cp", lib, "-processorpath", path(processor, repo.resolve("helper.jar")));
        assertTrue(result.files().containsKey("Made.class"));
        assertEquals(1, jars.openedCount());
    }

    @Test
    void compilesAModule() throws IOException {
        Path lib = lib("some-lib.jar", "a"); // an automatic module, whose name is that of the file
        Path other = jar("other.jar", Map.of(), classes("Other", "package other; public class Other {}"));
        List<Path> sources = List.of(source("module-info", "module m { requires some.lib; }"), source("Use", "package m; class Use { int x = lib.Lib.a(); }"));
        assertTrue(both(sources, "--module-path", lib.toString(), "-cp", other.toString()).success());
        assertEquals(1, jars.openedCount());
    }

    @Test
    void leavesABrokenJarToJavac() throws IOException {
        Path broken = Files.writeString(repo.resolve("broken.jar"), "not a zip file");
        both(List.of(source("Use", "class Use { int x = lib.Lib.a(); }")), "-Xlint:all", "-cp", path(broken, lib("lib.jar", "a")));
        assertEquals(1, jars.openedCount());
    }

    @Test
    void doesNotShareJarsOutsideTheRepository() throws IOException {
        Path outside = Files.move(lib("lib.jar", "a"), tmp.resolve("lib.jar"));
        assertTrue(both(List.of(source("Use", "class Use { int x = lib.Lib.a(); }")), "-cp", outside.toString()).success());
        assertEquals(0, jars.openedCount());
    }

    @Test
    void seesAReplacedJar() throws IOException {
        Path lib = lib("lib.jar", "a");
        List<Path> useA = List.of(source("Use", "class Use { int x = lib.Lib.a(); }"));
        List<Path> useB = List.of(source("Use", "class Use { int x = lib.Lib.b(); }"));
        assertTrue(both(useA, "-cp", lib.toString()).success());
        SharedJars.Lease old = jars.lease(lib, JDK);
        lib("lib.jar", "b");
        assertFalse(both(useA, "-cp", lib.toString()).success());
        assertTrue(both(useB, "-cp", lib.toString()).success());
        // Whoever leases the replaced JAR can still read it.
        assertTrue(Files.exists(old.root.resolve("lib/Lib.class")));
        assertEquals(0, jars.closedCount());
        old.close();
        old.close();
        assertEquals(1, jars.closedCount());
        assertEquals(2, jars.openedCount());
    }

    @Test
    void keepsWhatTheLastSessionUsed() throws IOException {
        SharedJars daemon = new SharedJars(false);
        Path a = lib("a/1/a.jar", "a"), b = lib("b/1/b.jar", "a"), c = lib("c/1-SNAPSHOT/c.jar", "a");
        SharedJars.Session first = daemon.openSession(repo, true);
        for (Path jar : List.of(a, b, c)) daemon.lease(jar, JDK).close();
        first.close();
        assertEquals(2, daemon.size());
        assertEquals(null, daemon.lease(a, JDK));
        SharedJars.Session second = daemon.openSession(repo, true);
        daemon.lease(a, JDK).close();
        second.close();
        assertEquals(1, daemon.size());
        assertEquals(3, daemon.openedCount());
        daemon.openSession(repo, false).close();
        assertEquals(0, daemon.size());
    }

    @Test
    void closesIdleSnapshotsIfAsked() throws IOException {
        SharedJars windows = new SharedJars(true);
        Path release = lib("a/1/a.jar", "a"), snapshot = lib("b/1-SNAPSHOT/b.jar", "a");
        try (SharedJars.Session build = windows.openSession(repo, false)) {
            windows.lease(release, JDK).close();
            SharedJars.Lease one = windows.lease(snapshot, JDK), two = windows.lease(snapshot, JDK);
            assertEquals(2, windows.openedCount());
            one.close();
            assertTrue(Files.exists(two.root.resolve("lib/Lib.class")));
            assertEquals(0, windows.closedCount());
            two.close();
            assertEquals(1, windows.closedCount());
            assertEquals(1, windows.size());
            windows.lease(snapshot, JDK).close();
            assertEquals(3, windows.openedCount());
        }
        assertEquals(windows.openedCount(), windows.closedCount());
    }

    @Test
    void recoversFromACancelledBuild() throws IOException {
        SharedJars daemon = new SharedJars(false);
        Path lib = lib("lib.jar", "a");
        SharedJars.Session cancelled = daemon.openSession(repo, true);
        SharedJars.Lease lease = daemon.lease(lib, JDK);
        Thread.currentThread().interrupt();
        assertThrows(IOException.class, () -> Files.readAllBytes(lease.root.resolve("lib/Lib.class")));
        assertTrue(Thread.interrupted());
        assertThrows(IOException.class, () -> Files.readAllBytes(lease.root.resolve("lib/Lib.class")));
        lease.close();
        cancelled.close();
        SharedJars.Session next = daemon.openSession(repo, true);
        SharedJars.Lease again = daemon.lease(lib, JDK);
        assertTrue(Files.readAllBytes(again.root.resolve("lib/Lib.class")).length > 0);
        assertEquals(2, daemon.openedCount());
        again.close();
        next.close();
        daemon.openSession(repo, false).close();
    }

    /** As maven-compiler-plugin 4 does for a project with sources for several releases. */
    @Test
    void reusesAFileManager() throws IOException {
        Path processor = processorJar(true);
        List<Path> lib = List.of(lib("lib.jar", "a"));
        List<Path> withProcessor = List.of(lib.get(0), processor, repo.resolve("helper.jar"));
        Path use = source("Use", "class Use { int x = lib.Lib.a(); }");
        List<List<Object>> results = new ArrayList<>();
        for (JavaCompiler compiler : List.of(JAVAC, new SharedJavaCompiler(JAVAC, jars))) {
            List<Object> result = new ArrayList<>();
            results.add(result);
            DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
            try (StandardJavaFileManager files = compiler.getStandardFileManager(collector, null, null)) {
                for (List<Path> cp : List.of(lib, withProcessor, lib)) {
                    for (String release : List.of("11", "17")) {
                        Path out = Files.createDirectories(tmp.resolve("out" + ++count));
                        files.setLocationFromPaths(StandardLocation.CLASS_PATH, cp);
                        files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(out));
                        // Since JDK 23 javac does not run processors that it was not asked to run.
                        List<String> options = List.of("--release", release, Integer.parseInt(JDK) < 23 ? "-Xlint:none" : "-proc:full");
                        result.add(compiler.getTask(null, files, collector, options, null, files.getJavaFileObjects(use)).call());
                        result.add(contents(out));
                        List<Path> location = new ArrayList<>();
                        files.getLocationAsPaths(StandardLocation.CLASS_PATH).forEach(location::add);
                        result.add(location);
                        result.add(files.list(StandardLocation.CLASS_PATH, "lib", java.util.Set.of(JavaFileObject.Kind.CLASS), false).iterator().hasNext());
                    }
                }
            }
            result.add(describe(collector));
        }
        assertEquals(results.get(0), results.get(1));
        assertTrue(results.get(0).toString().contains("Made.class"));
    }

    @Test
    void sharesBetweenThreads() throws Exception {
        Path lib = lib("lib.jar", "a");
        List<Path> use = List.of(source("Use", "class Use { int x = lib.Lib.a(); }"));
        Result expected = compile(JAVAC, use, "-cp", lib.toString());
        SharedJavaCompiler shared = new SharedJavaCompiler(JAVAC, jars);
        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            List<Future<Result>> results = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                results.add(threads.submit(() -> {
                    Path out = Files.createTempDirectory(tmp, "out");
                    try (StandardJavaFileManager files = shared.getStandardFileManager(null, null, null)) {
                        boolean ok = shared.getTask(null, files, null, List.of("-d", out.toString(), "-cp", lib.toString()), null,
                                files.getJavaFileObjectsFromPaths(use)).call();
                        return new Result(ok, List.of(), contents(out));
                    }
                }));
            }
            for (Future<Result> result : results) assertEquals(expected, result.get());
        } finally {
            threads.shutdown();
        }
        assertEquals(1, jars.openedCount());
    }
}
