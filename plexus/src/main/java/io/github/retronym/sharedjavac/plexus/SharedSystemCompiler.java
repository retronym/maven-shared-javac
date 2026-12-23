package io.github.retronym.sharedjavac.plexus;

import io.github.retronym.sharedjavac.SharedJavaCompiler;
import javax.tools.ToolProvider;

/** The compiler that maven-compiler-plugin 4.x looks up as a service when its {@code compilerId} is this name. */
public class SharedSystemCompiler extends SharedJavaCompiler {
    public static final String NAME = "shared-javac";

    public SharedSystemCompiler() {
        super(ToolProvider.getSystemJavaCompiler());
    }

    @Override
    public String name() {
        return NAME;
    }
}
