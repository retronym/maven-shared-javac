package io.github.retronym.sharedjavac;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import javax.tools.FileObject;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;

/**
 * Leases the JARs of the class path for javac's own file manager, for as long as that is open.
 *
 * javac is given the file manager underneath, and not this one, since it checks less when a file manager is not its own.
 * The class path is held back from that file manager until a compilation or a query needs it: javac opens each JAR it is
 * given in order to read its manifest.
 */
final class SharedFileManager extends ForwardingStandardFileManager {
    private final SharedJars jars;
    private final Map<String, Map<Path, SharedJars.Lease>> leases = new HashMap<>();

    /** A class path that was set here and that javac's file manager does not have yet. */
    private List<Path> pending;

    /** The class path that was last set here, whether or not javac's file manager has it. */
    private List<Path> classPath;

    /** Whether the processor path is the empty one that this class set. javac's file manager can not unset it again. */
    private boolean noProcessors;

    SharedFileManager(StandardJavaFileManager delegate, SharedJars jars) {
        super(delegate);
        this.jars = jars;
    }

    /** The file manager to compile with, or null if javac must be left to read the class path itself. */
    synchronized JavaFileManager prepare(JavacOptions options) throws IOException {
        List<Path> requested = options.classPath != null ? options.classPath : classPath;
        if (requested == null) return null;
        boolean processorPath = options.processorPath
                || !noProcessors && super.hasLocation(StandardLocation.ANNOTATION_PROCESSOR_PATH)
                || super.hasLocation(StandardLocation.ANNOTATION_PROCESSOR_MODULE_PATH);
        ClassPath expanded = new ClassPath(options.release, !processorPath && options.loadsFromClassPath(true));
        for (Path entry : requested) expanded.add(entry);

        boolean loads = !processorPath && options.loadsFromClassPath(expanded.hasProcessors);
        if (loads && options.warnsOfSystemClasses()) return null;

        super.setLocationFromPaths(StandardLocation.CLASS_PATH, expanded.roots);
        pending = null;
        if (loads) return new LoadingFileManager(fileManager, expanded.files, noProcessors);
        if (!processorPath) {
            // Or javac makes a class loader from the class path, which it can not do from these roots.
            super.setLocationFromPaths(StandardLocation.ANNOTATION_PROCESSOR_PATH, List.of());
            noProcessors = true;
        }
        return fileManager;
    }

    /** javac's file manager, with the class path that was set here. */
    synchronized StandardJavaFileManager plain() {
        if (classPath != null) {
            pending = classPath;
            settle();
        }
        return noProcessors ? new LoadingFileManager(fileManager, null, true) : fileManager;
    }

    private synchronized void settle() {
        if (pending == null) return;
        try {
            super.setLocationFromPaths(StandardLocation.CLASS_PATH, pending);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        pending = null;
    }

    private void releaseAll() {
        for (Map<Path, SharedJars.Lease> ofRelease : leases.values()) ofRelease.values().forEach(SharedJars.Lease::close);
        leases.clear();
    }

    /** A class path in two forms: what javac reads classes from, and the files that it stands for. */
    private final class ClassPath {
        final List<Path> roots = new ArrayList<>();
        final List<Path> files = new ArrayList<>();
        boolean hasProcessors;
        private final String release;
        private final Map<Path, SharedJars.Lease> leased;
        private final boolean mayLoad;
        private final Set<Path> seen = new HashSet<>();

        ClassPath(String release, boolean mayLoad) {
            this.release = release;
            this.leased = leases.computeIfAbsent(release, r -> new HashMap<>());
            this.mayLoad = mayLoad;
        }

        /** Adds an entry and, after it, the entries that its manifest lists, as javac does. */
        void add(Path entry) {
            if (!seen.add(entry.toAbsolutePath().normalize())) return;
            files.add(entry);
            SharedJars.Lease lease = leased.get(entry);
            if (lease == null) {
                lease = jars.lease(entry, release);
                if (lease == null) {
                    roots.add(entry);
                    if (mayLoad) addUnshared(entry);
                    return;
                }
                leased.put(entry, lease);
            }
            roots.add(lease.root);
            hasProcessors |= lease.hasProcessors;
            for (Path listed : lease.manifestClassPath) add(listed);
        }

        /** javac expands the manifest of an entry that it has as a file, but whoever loads classes needs the result. */
        private void addUnshared(Path entry) {
            String service = "META-INF/services/javax.annotation.processing.Processor";
            if (Files.isDirectory(entry)) {
                hasProcessors |= Files.exists(entry.resolve(service));
            } else if (Files.exists(entry)) {
                try (JarFile jar = new JarFile(entry.toFile(), false)) {
                    hasProcessors |= jar.getEntry(service) != null;
                    Manifest manifest = jar.getManifest();
                    String listed = manifest == null ? null : manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
                    if (listed != null) for (Path file : SharedJars.resolve(entry.toAbsolutePath(), listed)) add(file);
                } catch (IOException | RuntimeException e) {
                    // javac has the file, and reports what is wrong with it.
                }
            }
        }
    }

    /**
     * Gives javac the class loader that it would have made from the class path, to load plugins and processors with.
     *
     * files is null if the class path of the delegate is one that javac can make the class loader from.
     */
    private static final class LoadingFileManager extends ForwardingStandardFileManager {
        private final List<Path> files;
        private final boolean hideProcessorPath;

        LoadingFileManager(StandardJavaFileManager delegate, List<Path> files, boolean hideProcessorPath) {
            super(delegate);
            this.files = files;
            this.hideProcessorPath = hideProcessorPath;
        }

        @Override
        public boolean hasLocation(Location location) {
            return !(hideProcessorPath && location == StandardLocation.ANNOTATION_PROCESSOR_PATH) && super.hasLocation(location);
        }

        @Override
        public ClassLoader getClassLoader(Location location) {
            if (location != StandardLocation.CLASS_PATH || files == null) return super.getClassLoader(location);
            URL[] urls = new URL[files.size()];
            for (int i = 0; i < urls.length; i++) {
                try {
                    urls[i] = files.get(i).toUri().toURL();
                } catch (MalformedURLException e) {
                    throw new AssertionError(e);
                }
            }
            return new URLClassLoader(urls, fileManager.getClass().getClassLoader()); // closed by javac
        }
    }

    // What sets the class path.

    @Override
    public synchronized void setLocationFromPaths(Location location, Collection<? extends Path> paths) throws IOException {
        if (location == StandardLocation.CLASS_PATH && paths != null) {
            classPath = List.copyOf(paths);
            pending = classPath;
        } else {
            if (location == StandardLocation.CLASS_PATH) classPath = pending = null;
            if (location == StandardLocation.ANNOTATION_PROCESSOR_PATH) noProcessors = false;
            super.setLocationFromPaths(location, paths);
        }
    }

    @Override
    public void setLocation(Location location, Iterable<? extends File> files) throws IOException {
        if (location == StandardLocation.CLASS_PATH && files != null) {
            List<Path> paths = new ArrayList<>();
            for (File file : files) paths.add(file.toPath());
            setLocationFromPaths(location, paths);
        } else {
            if (location == StandardLocation.CLASS_PATH) classPath = pending = null;
            super.setLocation(location, files);
        }
    }

    // What reads it, if someone other than javac asks.

    @Override
    public Iterable<? extends File> getLocation(Location location) {
        if (location != StandardLocation.CLASS_PATH || classPath == null) return super.getLocation(location);
        List<File> files = new ArrayList<>();
        for (Path path : classPath) files.add(path.toFile());
        return files;
    }

    @Override
    public Iterable<? extends Path> getLocationAsPaths(Location location) {
        return location != StandardLocation.CLASS_PATH || classPath == null ? super.getLocationAsPaths(location) : classPath;
    }

    @Override
    public ClassLoader getClassLoader(Location location) {
        settle();
        return super.getClassLoader(location);
    }

    @Override
    public Iterable<JavaFileObject> list(Location location, String packageName, Set<JavaFileObject.Kind> kinds, boolean recurse)
            throws IOException {
        settle();
        return super.list(location, packageName, kinds, recurse);
    }

    @Override
    public String inferBinaryName(Location location, JavaFileObject file) {
        settle();
        return super.inferBinaryName(location, file);
    }

    @Override
    public boolean hasLocation(Location location) {
        settle();
        return super.hasLocation(location);
    }

    @Override
    public JavaFileObject getJavaFileForInput(Location location, String className, JavaFileObject.Kind kind) throws IOException {
        settle();
        return super.getJavaFileForInput(location, className, kind);
    }

    @Override
    public FileObject getFileForInput(Location location, String packageName, String relativeName) throws IOException {
        settle();
        return super.getFileForInput(location, packageName, relativeName);
    }

    @Override
    public boolean contains(Location location, FileObject file) throws IOException {
        settle();
        return super.contains(location, file);
    }

    @Override
    public void close() throws IOException {
        try (Timings.Span span = Timings.span()) {
            try {
                super.close();
            } finally {
                synchronized (this) {
                    releaseAll();
                }
            }
        }
    }
}
