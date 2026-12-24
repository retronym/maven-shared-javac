package io.github.retronym.sharedjavac;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.spi.FileSystemProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;
import java.util.concurrent.atomic.AtomicLong;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

/**
 * The open zip file systems of class path JARs, shared by every compilation in the JVM.
 *
 * JARs are shared only while a session is open, and only from the repositories of the open sessions.
 */
public final class SharedJars {
    /** The cache of the JVM: the extension exports this class, so that every plugin realm sees the same one. */
    public static final SharedJars GLOBAL = new SharedJars(System.getProperty("os.name").startsWith("Windows"));

    private static final FileSystemProvider ZIP = FileSystemProvider.installedProviders().stream()
            .filter(p -> p.getScheme().equals("jar"))
            .findFirst()
            .orElse(null);

    private final boolean closeIdleSnapshots;
    private final AtomicLong leases = new AtomicLong();
    private final AtomicLong opened = new AtomicLong();
    private final AtomicLong closed = new AtomicLong();

    // Guarded by the monitor of this object, as are the mutable fields of Jar not said to be otherwise.
    private final Map<Path, Jar> jars = new HashMap<>();
    private final List<Session> sessions = new ArrayList<>();
    private long sessionCount;

    /**
     * @param closeIdleSnapshots whether to close a SNAPSHOT when its last lease ends. For Windows, where an open handle
     *     can stop another process from replacing the JAR.
     */
    SharedJars(boolean closeIdleSnapshots) {
        this.closeIdleSnapshots = closeIdleSnapshots;
    }

    /** One build. Ending it closes the JARs that are not worth keeping for the next. */
    public final class Session implements AutoCloseable {
        private final Path repository;
        private final boolean keep;
        private final long number;

        private Session(Path repository, boolean keep, long number) {
            this.repository = repository;
            this.keep = keep;
            this.number = number;
        }

        @Override
        public void close() {
            try (Timings.Span span = Timings.span()) {
                closeUnused();
            }
        }

        private void closeUnused() {
            synchronized (SharedJars.this) {
                if (!sessions.remove(this) || !sessions.isEmpty()) return;
                for (Jar jar : List.copyOf(jars.values())) {
                    if (!keep || jar.lastSession < number || isSnapshot(jar.path)) retire(jar);
                }
            }
        }
    }

    /**
     * @param repository the local repository, whose JARs may be shared
     * @param keep whether JARs that this session used stay open for the next, as is useful in a daemon
     */
    public synchronized Session openSession(Path repository, boolean keep) {
        Session session = new Session(repository.toAbsolutePath().normalize(), keep, ++sessionCount);
        sessions.add(session);
        return session;
    }

    synchronized boolean isActive() {
        return ZIP != null && !sessions.isEmpty();
    }

    /** The JAR's root directory and what javac would read from its manifest, until the lease is closed. */
    final class Lease implements AutoCloseable {
        final Path root;
        final List<Path> manifestClassPath;
        final boolean hasProcessors;
        private Jar jar;

        private Lease(Jar jar, FileSystem fs) {
            this.jar = jar;
            this.root = fs.getPath("/");
            this.manifestClassPath = jar.manifestClassPath;
            this.hasProcessors = jar.hasProcessors;
        }

        @Override
        public void close() {
            synchronized (SharedJars.this) {
                if (jar != null) release(jar);
                jar = null;
            }
        }
    }

    /**
     * Leases the file system of a JAR as javac views it when compiling for a release.
     *
     * @return null if the file is not one to share, or can not be opened
     */
    Lease lease(Path file, String release) {
        Path path = file.toAbsolutePath().normalize();
        if (!path.toString().endsWith(".jar")) return null;
        Jar jar;
        synchronized (this) {
            if (sessions.stream().noneMatch(s -> path.startsWith(s.repository))) return null;
        }
        Version version;
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attrs.isRegularFile()) return null;
            version = new Version(attrs);
        } catch (IOException e) {
            return null;
        }
        synchronized (this) {
            jar = jars.get(path);
            if (jar != null && (!jar.version.equals(version) || jar.lastSession < sessionCount && !jar.isReadable())) {
                retire(jar);
                jar = null;
            }
            if (jar == null) {
                jar = new Jar(path, version);
                jars.put(path, jar);
            }
            jar.leases++;
            jar.lastSession = sessionCount;
        }
        try {
            // Not under the monitor of the cache, so that compilations do not wait while another opens a JAR.
            Lease lease = new Lease(jar, jar.view(release));
            leases.incrementAndGet();
            return lease;
        } catch (IOException | RuntimeException e) {
            // javac is given the file, and reports what is wrong with it.
            synchronized (this) {
                retire(jar);
                release(jar);
            }
            return null;
        }
    }

    private void release(Jar jar) {
        if (--jar.leases > 0) return;
        if (jars.get(jar.path) != jar) jar.close();
        else if (closeIdleSnapshots && isSnapshot(jar.path)) retire(jar);
    }

    private void retire(Jar jar) {
        jars.remove(jar.path, jar);
        if (jar.leases == 0) jar.close();
    }

    private static boolean isSnapshot(Path jar) {
        Path version = jar.getParent();
        return version != null && version.toString().endsWith("-SNAPSHOT");
    }

    /** Counts since the JVM started, and what is open now. */
    public synchronized String stats() {
        return jars.size() + " JARs open, " + leases + " leases, " + opened + " file systems opened, " + closed + " closed";
    }

    synchronized int size() {
        return jars.size();
    }

    long openedCount() {
        return opened.get();
    }

    long closedCount() {
        return closed.get();
    }

    private static final class Version {
        private final Object modified;
        private final long size;
        private final Object fileKey;

        Version(BasicFileAttributes attrs) {
            modified = attrs.lastModifiedTime();
            size = attrs.size();
            fileKey = attrs.fileKey();
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Version)) return false;
            Version that = (Version) o;
            return modified.equals(that.modified)
                    && size == that.size
                    && java.util.Objects.equals(fileKey, that.fileKey);
        }

        @Override
        public int hashCode() {
            return modified.hashCode();
        }
    }

    private final class Jar {
        final Path path;
        final Version version;
        int leases;
        long lastSession;

        // Guarded by the monitor of the JAR.
        private final Map<String, FileSystem> views = new HashMap<>();
        private boolean multiRelease;
        private List<Path> manifestClassPath = List.of();
        private boolean hasProcessors;

        Jar(Path path, Version version) {
            this.path = path;
            this.version = version;
        }

        synchronized FileSystem view(String release) throws IOException {
            if (!views.isEmpty() && !multiRelease) return views.values().iterator().next();
            FileSystem fs = views.get(release);
            if (fs == null) {
                fs = ZIP.newFileSystem(path, Map.of("releaseVersion", release, "zipinfo-time", "false"));
                opened.incrementAndGet();
                boolean first = views.isEmpty();
                views.put(release, fs);
                if (first) describe(fs);
            }
            return fs;
        }

        private void describe(FileSystem fs) throws IOException {
            hasProcessors = Files.exists(fs.getPath("/META-INF/services/javax.annotation.processing.Processor"));
            Path manifest = fs.getPath("/META-INF/MANIFEST.MF");
            if (!Files.exists(manifest)) return;
            Attributes attrs;
            try (InputStream in = Files.newInputStream(manifest)) {
                attrs = new Manifest(in).getMainAttributes();
            }
            multiRelease = "true".equalsIgnoreCase(attrs.getValue("Multi-Release"));
            String listed = attrs.getValue(Attributes.Name.CLASS_PATH);
            if (listed != null) manifestClassPath = resolve(path, listed);
        }

        /**
         * Whether the file systems still work. Interrupting a thread that reads from one, as cancelling a build does,
         * closes the channel underneath, and nothing but reading shows it.
         */
        synchronized boolean isReadable() {
            for (FileSystem fs : views.values()) {
                try (InputStream in = Files.newInputStream(fs.getPath("/META-INF/MANIFEST.MF"))) {
                    in.read();
                } catch (IOException e) {
                    return false; // or there is no manifest to read, and the JAR is opened again for each session
                }
            }
            return true;
        }

        synchronized void close() {
            for (FileSystem fs : views.values()) {
                closed.incrementAndGet();
                try {
                    fs.close();
                } catch (IOException e) {
                    // It was only read from.
                }
            }
            views.clear();
        }
    }

    /** The files that a manifest's Class-Path names, as javac resolves them: relative URLs, and only those of files. */
    static List<Path> resolve(Path jar, String classPath) {
        List<Path> files = new ArrayList<>();
        URI base = jar.toUri();
        for (StringTokenizer st = new StringTokenizer(classPath); st.hasMoreTokens(); ) {
            URI uri = base.resolve(st.nextToken());
            if ("file".equalsIgnoreCase(uri.getScheme())) files.add(Path.of(uri));
        }
        return List.copyOf(files);
    }
}
