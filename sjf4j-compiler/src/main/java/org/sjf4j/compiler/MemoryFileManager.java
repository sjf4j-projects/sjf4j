package org.sjf4j.compiler;

import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Keeps annotation-processing sources, classes and resources off disk. */
final class MemoryFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
    private final Map<String, MemoryJavaFile> inputs = new LinkedHashMap<>();
    private final Map<String, MemoryJavaFile> classes = new LinkedHashMap<>();
    private final Map<String, MemoryJavaFile> sources = new LinkedHashMap<>();
    private final Map<String, MemoryJavaFile> resources = new LinkedHashMap<>();

    MemoryFileManager(StandardJavaFileManager delegate, Map<String, String> inputResources) {
        super(delegate);
        inputResources.forEach((path, text) ->
                inputs.put(path, new MemoryJavaFile(path, JavaFileObject.Kind.OTHER, null, text)));
    }

    @Override
    public boolean hasLocation(Location location) {
        return location == StandardLocation.CLASS_OUTPUT
                || location == StandardLocation.SOURCE_OUTPUT || super.hasLocation(location);
    }

    @Override
    public JavaFileObject getJavaFileForOutput(Location location, String className,
                                               JavaFileObject.Kind kind, FileObject sibling) {
        MemoryJavaFile file = new MemoryJavaFile(className.replace('.', '/') + kind.extension,
                kind, className, null);
        if (kind == JavaFileObject.Kind.CLASS) classes.put(className, file);
        else if (kind == JavaFileObject.Kind.SOURCE) sources.put(className, file);
        else throw new IllegalArgumentException("unsupported output kind: " + kind);
        return file;
    }

    @Override
    public JavaFileObject getJavaFileForInput(Location location, String className,
                                              JavaFileObject.Kind kind) throws IOException {
        MemoryJavaFile file = null;
        if (location == StandardLocation.CLASS_OUTPUT && kind == JavaFileObject.Kind.CLASS) {
            file = classes.get(className);
        } else if (location == StandardLocation.SOURCE_OUTPUT && kind == JavaFileObject.Kind.SOURCE) {
            file = sources.get(className);
        }
        return file == null ? super.getJavaFileForInput(location, className, kind) : file;
    }

    @Override
    public FileObject getFileForInput(Location location, String packageName, String relativeName)
            throws IOException {
        String path = resourcePath(packageName, relativeName);
        MemoryJavaFile file = null;
        if (location == StandardLocation.CLASS_PATH) file = inputs.get(path);
        else if (location == StandardLocation.CLASS_OUTPUT) file = resources.get(path);
        return file == null ? super.getFileForInput(location, packageName, relativeName) : file;
    }

    @Override
    public FileObject getFileForOutput(Location location, String packageName, String relativeName,
                                       FileObject sibling) {
        String path = resourcePath(packageName, relativeName);
        MemoryJavaFile file = new MemoryJavaFile(path, JavaFileObject.Kind.OTHER, null, null);
        resources.put(path, file);
        return file;
    }

    @Override
    public String inferBinaryName(Location location, JavaFileObject file) {
        if (file instanceof MemoryJavaFile) return ((MemoryJavaFile) file).binaryName();
        return super.inferBinaryName(location, file);
    }

    @Override
    public boolean isSameFile(FileObject a, FileObject b) {
        if (a instanceof MemoryJavaFile || b instanceof MemoryJavaFile) {
            return a.toUri().equals(b.toUri());
        }
        return super.isSameFile(a, b);
    }

    /** Exports input and generated Java sources only, without changing the in-memory compilation. */
    void writeSources(Path directory, Map<String, String> inputSources) throws IOException {
        Path root = directory.toAbsolutePath().normalize();
        for (Map.Entry<String, String> entry : inputSources.entrySet()) {
            writeSource(root, entry.getKey(), entry.getValue().getBytes(StandardCharsets.UTF_8));
        }
        for (Map.Entry<String, MemoryJavaFile> entry : sources.entrySet()) {
            writeSource(root, entry.getKey(), entry.getValue().bytes());
        }
    }

    private static void writeSource(Path root, String binaryName, byte[] bytes) throws IOException {
        Path path = root.resolve(binaryName.replace('.', '/') + ".java").normalize();
        if (!path.startsWith(root)) {
            throw new IOException("invalid Java source path: " + binaryName);
        }
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    MemoryClassLoader classLoader(ClassLoader parent) {
        Map<String, byte[]> classBytes = new LinkedHashMap<>();
        Map<String, byte[]> resourceBytes = new LinkedHashMap<>();
        classes.forEach((name, file) -> classBytes.put(name, file.bytes()));
        inputs.forEach((name, file) -> resourceBytes.put(name, file.bytes()));
        resources.forEach((name, file) -> resourceBytes.put(name, file.bytes()));
        return new MemoryClassLoader(parent, classBytes, resourceBytes);
    }

    private static String resourcePath(String packageName, String relativeName) {
        return packageName.isEmpty() ? relativeName
                : packageName.replace('.', '/') + "/" + relativeName;
    }
}
