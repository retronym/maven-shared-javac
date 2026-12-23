package io.github.retronym.sharedjavac.extension;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import javax.inject.Named;
import javax.inject.Singleton;
import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds the shared compiler to every maven-compiler-plugin of a build, and keeps JARs open for as long as the build runs.
 *
 * {@code -Dsharedjavac=off} leaves the build alone. {@code -Dsharedjavac=measure} adds the compiler and shares nothing.
 */
@Named
@Singleton
public class SharedJavacParticipant extends AbstractMavenLifecycleParticipant {
    private static final String GROUP = "io.github.retronym.sharedjavac";
    private static final String ADAPTER = "shared-javac-plexus";
    private static final Logger LOG = LoggerFactory.getLogger(SharedJavacParticipant.class);

    private final Map<MavenSession, AutoCloseable> sessions = new ConcurrentHashMap<>();

    @Override
    public void afterProjectsRead(MavenSession session) {
        String mode = property(session, "sharedjavac", "on");
        if (mode.equals("off")) return;
        if (Double.parseDouble(System.getProperty("java.specification.version")) < 17) {
            LOG.debug("Not sharing class path JARs between compilations: this needs JDK 17");
            return;
        }
        for (MavenProject project : session.getProjects()) {
            Plugin plugin = project.getPlugin("org.apache.maven.plugins:maven-compiler-plugin");
            if (plugin != null && plugin.getVersion() != null) add(plugin);
        }
        if (!mode.equals("measure")) sessions.put(session, Sharing.open(session));
    }

    @Override
    public void afterSessionEnd(MavenSession session) {
        AutoCloseable sharing = sessions.remove(session);
        if (Boolean.getBoolean("sharedjavac.stats")) Sharing.report(LOG);
        if (sharing == null) return;
        try {
            sharing.close();
        } catch (Exception e) {
            LOG.warn("Could not close the shared class path JARs", e);
        }
    }

    private void add(Plugin plugin) {
        String version = plugin.getVersion();
        if (version.startsWith("4.")) {
            // A toolchain is asked for a tool of the name of the compilerId, and `fork` ignores it.
            if (hasSetting(plugin, "compilerId") || hasSetting(plugin, "jdkToolchain") || hasSetting(plugin, "fork")) return;
            Xpp3Dom configuration = (Xpp3Dom) plugin.getConfiguration();
            if (configuration == null) plugin.setConfiguration(configuration = new Xpp3Dom("configuration"));
            setCompilerId(configuration);
            for (PluginExecution execution : plugin.getExecutions())
                if (execution.getConfiguration() != null) setCompilerId((Xpp3Dom) execution.getConfiguration());
        } else if (!isSupported(version)) {
            LOG.debug("Not sharing class path JARs between compilations: this needs maven-compiler-plugin 3.11");
            return;
        }
        if (plugin.getDependencies().stream().anyMatch(d -> ADAPTER.equals(d.getArtifactId()))) return;
        Dependency adapter = new Dependency();
        adapter.setGroupId(GROUP);
        adapter.setArtifactId(ADAPTER);
        adapter.setVersion(ownVersion());
        plugin.addDependency(adapter);
    }

    private static boolean isSupported(String version) {
        String[] parts = version.split("[.-]");
        return parts.length > 1 && parts[0].equals("3") && parts[1].matches("\\d+") && Integer.parseInt(parts[1]) >= 11;
    }

    private static void setCompilerId(Xpp3Dom configuration) {
        Xpp3Dom id = new Xpp3Dom("compilerId");
        id.setValue("shared-javac");
        configuration.addChild(id);
    }

    private static boolean hasSetting(Plugin plugin, String name) {
        if (has(plugin.getConfiguration(), name)) return true;
        return plugin.getExecutions().stream().anyMatch(e -> has(e.getConfiguration(), name));
    }

    private static boolean has(Object configuration, String name) {
        return configuration instanceof Xpp3Dom && ((Xpp3Dom) configuration).getChild(name) != null;
    }

    private static String property(MavenSession session, String name, String otherwise) {
        String value = session.getUserProperties().getProperty(name);
        return value != null ? value : System.getProperty(name, otherwise);
    }

    private static String ownVersion() {
        Properties properties = new Properties();
        try (InputStream in = SharedJavacParticipant.class.getResourceAsStream(
                "/META-INF/maven/" + GROUP + "/shared-javac-extension/pom.properties")) {
            properties.load(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return properties.getProperty("version");
    }
}
