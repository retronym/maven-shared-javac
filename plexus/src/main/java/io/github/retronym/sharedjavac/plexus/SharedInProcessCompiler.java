package io.github.retronym.sharedjavac.plexus;

import io.github.retronym.sharedjavac.SharedJavaCompiler;
import javax.inject.Named;
import javax.tools.JavaCompiler;
import org.codehaus.plexus.compiler.javac.JavaxToolsCompiler;
import org.eclipse.sisu.Priority;

/** Takes the place of plexus's own in-process compiler, which is what maven-compiler-plugin 3.x compiles with. */
@Named
@Priority(1000)
public class SharedInProcessCompiler extends JavaxToolsCompiler {
    @Override
    protected JavaCompiler newJavaCompiler() {
        JavaCompiler javac = super.newJavaCompiler();
        return javac == null ? null : new SharedJavaCompiler(javac);
    }
}
