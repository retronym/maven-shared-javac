package io.github.retronym.sharedjavac;

import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** What the options of a compilation say about how javac reads its class path. */
final class JavacOptions {
    private static final int JDK = Runtime.version().feature();

    /** The options without the class path. */
    final List<String> others = new ArrayList<>();

    /** Null if the options have no class path. */
    List<Path> classPath;

    /** The version at which javac reads multi-release JARs: that of its target. */
    String release = Integer.toString(JDK);

    boolean processorPath;

    /** Whether javac loads plugins or processors by name. */
    private boolean named;

    private boolean processingOff;
    private boolean processingRequested;
    private boolean releaseOption;
    private boolean oldSource;

    /** @return null if there is something here that only javac can be trusted to interpret */
    static JavacOptions parse(Iterable<String> options) {
        JavacOptions result = new JavacOptions();
        if (options == null) return result;
        try {
            for (Iterator<String> it = options.iterator(); it.hasNext(); ) if (!result.add(it.next(), it)) return null;
            return result;
        } catch (NumberFormatException | InvalidPathException e) {
            return null;
        }
    }

    private boolean add(String option, Iterator<String> rest) {
        String name = option;
        String value = null;
        int eq = option.indexOf('=');
        if (option.startsWith("--") && eq > 0) {
            name = option.substring(0, eq);
            value = option.substring(eq + 1);
        }
        switch (name) {
            case "-classpath":
            case "-cp":
            case "--class-path":
            case "-source":
            case "--source":
            case "-target":
            case "--target":
            case "--release":
            case "-processor":
            case "-processorpath":
            case "--processor-path":
            case "--processor-module-path":
                if (value == null) {
                    if (!rest.hasNext()) return false;
                    value = rest.next();
                    others.add(option);
                    others.add(value);
                } else {
                    others.add(option);
                }
                return addKnown(name, value, eq > 0 && option.startsWith("--") ? 1 : 2);
            default:
                others.add(option);
                if (name.startsWith("@") || name.equals("--multi-release")) return false;
                if (name.startsWith("-Xplugin")) named = true;
                else if (name.equals("-proc:none")) processingOff = true;
                else if (name.equals("-proc:only") || name.equals("-proc:full")) processingRequested = true;
                else if (name.startsWith("-A") || name.equals("-Xprint")) processingRequested = true;
                return true;
        }
    }

    private boolean addKnown(String name, String value, int length) {
        switch (name) {
            case "-classpath":
            case "-cp":
            case "--class-path":
                for (int i = 0; i < length; i++) others.remove(others.size() - 1);
                classPath = new ArrayList<>();
                for (String entry : value.split(File.pathSeparator, -1)) {
                    if (entry.contains("*")) return false;
                    // To javac an empty entry is the current directory. Plexus ends every class path with one.
                    classPath.add(Path.of(entry.isEmpty() ? "." : entry));
                }
                return true;
            case "-source":
            case "--source":
                oldSource = feature(value) < JDK;
                return true;
            case "--release":
                releaseOption = true;
                release = Integer.toString(feature(value));
                return true;
            case "-target":
            case "--target":
                if (!releaseOption) release = Integer.toString(feature(value));
                return true;
            case "-processor":
                named = true;
                return true;
            default:
                processorPath = true;
                return true;
        }
    }

    private static int feature(String version) {
        return Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
    }

    /** Whether javac would load a class from the class path: a plugin, or a processor. */
    boolean loadsFromClassPath(boolean hasProcessors) {
        // Since JDK 23 javac does not run the processors it finds unless asked to.
        boolean discovers = !processingOff && (JDK < 23 || processingRequested);
        return named || discovers && hasProcessors;
    }

    /** Whether javac warns that it compiles for an old release against the API of the running JDK. It does so only with
     *  its own file manager. */
    boolean warnsOfSystemClasses() {
        return oldSource && !releaseOption;
    }
}
