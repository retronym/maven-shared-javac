package io.github.retronym.sharedjavac.extension;

import io.github.retronym.sharedjavac.SharedJars;
import io.github.retronym.sharedjavac.Timings;
import java.nio.file.Paths;
import org.apache.maven.execution.MavenSession;
import org.slf4j.Logger;

/** What needs the classes of the core module, which are for JDK 17, kept apart so that the extension loads on older ones. */
final class Sharing {
    private Sharing() {}

    static AutoCloseable open(MavenSession session) {
        boolean daemon = System.getProperty("mvnd.id") != null;
        return SharedJars.GLOBAL.openSession(Paths.get(session.getLocalRepository().getBasedir()), daemon);
    }

    static void report(Logger log) {
        log.info("sharedjavac: {}; {}", Timings.take(), SharedJars.GLOBAL.stats());
    }
}
