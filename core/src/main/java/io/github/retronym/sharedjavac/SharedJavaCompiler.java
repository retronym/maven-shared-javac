package io.github.retronym.sharedjavac;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Set;
import javax.annotation.processing.Processor;
import javax.lang.model.SourceVersion;
import javax.tools.DiagnosticListener;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;

/** The compiler of the JDK, reading class path JARs through the file systems of {@link SharedJars}. */
public class SharedJavaCompiler implements JavaCompiler {
    private final JavaCompiler javac;
    private final SharedJars jars;

    public SharedJavaCompiler(JavaCompiler javac) {
        this(javac, SharedJars.GLOBAL);
    }

    SharedJavaCompiler(JavaCompiler javac, SharedJars jars) {
        this.javac = javac;
        this.jars = jars;
    }

    @Override
    public StandardJavaFileManager getStandardFileManager(
            DiagnosticListener<? super JavaFileObject> listener, Locale locale, Charset charset) {
        StandardJavaFileManager standard = javac.getStandardFileManager(listener, locale, charset);
        return jars.isActive() ? new SharedFileManager(standard, jars) : standard;
    }

    @Override
    public CompilationTask getTask(
            Writer out,
            JavaFileManager fileManager,
            DiagnosticListener<? super JavaFileObject> listener,
            Iterable<String> options,
            Iterable<String> classes,
            Iterable<? extends JavaFileObject> units) {
        long start = System.nanoTime();
        CompilationTask task = newTask(out, fileManager, listener, options, classes, units);
        return Timings.ENABLED ? new TimedTask(task, start) : task;
    }

    private CompilationTask newTask(
            Writer out,
            JavaFileManager fileManager,
            DiagnosticListener<? super JavaFileObject> listener,
            Iterable<String> options,
            Iterable<String> classes,
            Iterable<? extends JavaFileObject> units) {
        if (!(fileManager instanceof SharedFileManager))
            return javac.getTask(out, fileManager, listener, options, classes, units);
        SharedFileManager shared = (SharedFileManager) fileManager;
        try {
            JavacOptions parsed = JavacOptions.parse(options);
            JavaFileManager prepared = parsed == null ? null : shared.prepare(parsed);
            return prepared == null
                    ? javac.getTask(out, shared.plain(), listener, options, classes, units)
                    : javac.getTask(out, prepared, listener, parsed.others, classes, units);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class TimedTask implements CompilationTask {
        private final CompilationTask task;
        private final long start;

        TimedTask(CompilationTask task, long start) {
            this.task = task;
            this.start = start;
        }

        @Override
        public void addModules(Iterable<String> moduleNames) {
            task.addModules(moduleNames);
        }

        @Override
        public void setProcessors(Iterable<? extends Processor> processors) {
            task.setProcessors(processors);
        }

        @Override
        public void setLocale(Locale locale) {
            task.setLocale(locale);
        }

        @Override
        public Boolean call() {
            try {
                return task.call();
            } finally {
                Timings.add(System.nanoTime() - start);
            }
        }
    }

    @Override
    public int isSupportedOption(String option) {
        return javac.isSupportedOption(option);
    }

    @Override
    public int run(InputStream in, OutputStream out, OutputStream err, String... arguments) {
        return javac.run(in, out, err, arguments);
    }

    @Override
    public Set<SourceVersion> getSourceVersions() {
        return javac.getSourceVersions();
    }
}
