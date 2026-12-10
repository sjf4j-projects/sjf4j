package org.sjf4j.compiler;

import org.sjf4j.processor.CodegenProcessor;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Invokes the production processor and javac in the same compilation task. */
public final class JavaSourceCompiler {
    private JavaSourceCompiler() {}

    /** Reports whether the current JVM exposes the system Java compiler. */
    public static boolean isAvailable() {
        try {
            return ToolProvider.getSystemJavaCompiler() != null;
        } catch (LinkageError e) {
            return false;
        }
    }

    /**
     * Compiles trusted Java source with the SJF4J annotation processor and loads
     * the requested type. Resource keys are classpath-relative paths.
     * This is not a sandbox for untrusted Java source.
     */
    public static Class<?> compile(String className, String source, Map<String, String> resources) {
        if (!isAvailable()) throw new CompilationException("JDK compiler is unavailable");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        ClassLoader parent = JavaSourceCompiler.class.getClassLoader();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (MemoryFileManager files = new MemoryFileManager(
                compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8),
                resources)) {
            JavaFileObject input = new MemoryJavaFile(className.replace('.', '/') + ".java",
                    JavaFileObject.Kind.SOURCE, className, source);
            JavaCompiler.CompilationTask task = compiler.getTask(null, files, diagnostics,
                    Arrays.asList("-classpath", classpath(parent), "-encoding", "UTF-8"), null,
                    Collections.singletonList(input));
            task.setProcessors(Collections.singletonList(new CodegenProcessor()));
            if (!Boolean.TRUE.equals(task.call())) {
                StringBuilder message = new StringBuilder("Java compilation failed:");
                for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
                    if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                        message.append('\n').append(diagnostic.getMessage(Locale.ROOT));
                    }
                }
                throw new CompilationException(message.toString());
            }
            return Class.forName(className, true, files.classLoader(parent));
        } catch (CompilationException e) {
            throw e;
        } catch (IOException | ClassNotFoundException | RuntimeException | LinkageError e) {
            throw new CompilationException("cannot compile or load " + className, e);
        }
    }

    // Gradle and other launchers can use a URLClassLoader instead of putting
    // application dependencies directly on java.class.path.
    private static String classpath(ClassLoader loader) throws IOException {
        Set<String> entries = new LinkedHashSet<>();
        for (ClassLoader current = loader; current != null; current = current.getParent()) {
            if (current instanceof URLClassLoader) {
                for (URL url : ((URLClassLoader) current).getURLs()) {
                    if (!"file".equals(url.getProtocol())) continue;
                    try {
                        entries.add(new File(url.toURI()).getPath());
                    } catch (URISyntaxException e) {
                        throw new IOException("invalid classpath URL: " + url, e);
                    }
                }
            }
        }
        String system = System.getProperty("java.class.path", "");
        if (!system.isEmpty()) entries.addAll(Arrays.asList(system.split(
                java.util.regex.Pattern.quote(File.pathSeparator), -1)));
        return String.join(File.pathSeparator, entries);
    }
}
