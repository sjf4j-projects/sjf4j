package org.sjf4j.compiler;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Map;

/** One compilation owns its generated classes and schema resources. */
final class MemoryClassLoader extends ClassLoader {
    private final Map<String, byte[]> classes;
    private final Map<String, byte[]> resources;

    MemoryClassLoader(ClassLoader parent, Map<String, byte[]> classes, Map<String, byte[]> resources) {
        super(parent);
        this.classes = classes;
        this.resources = resources;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] bytes = classes.remove(name);
        if (bytes == null) throw new ClassNotFoundException(name);
        return defineClass(name, bytes, 0, bytes.length);
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        byte[] bytes = resources.get(name);
        return bytes == null ? super.getResourceAsStream(name) : new ByteArrayInputStream(bytes);
    }
}
