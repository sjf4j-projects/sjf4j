package org.sjf4j.compiler;

import javax.tools.SimpleJavaFileObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** UTF-8 source/resource or binary javac output. */
final class MemoryJavaFile extends SimpleJavaFileObject {
    private final String binaryName;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

    MemoryJavaFile(String path, Kind kind, String binaryName, String content) {
        super(URI.create("mem:///" + path), kind);
        this.binaryName = binaryName;
        if (content != null) {
            byte[] input = content.getBytes(StandardCharsets.UTF_8);
            bytes.write(input, 0, input.length);
        }
    }

    String binaryName() {
        return binaryName;
    }

    byte[] bytes() {
        return bytes.toByteArray();
    }

    @Override
    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
        return new String(bytes(), StandardCharsets.UTF_8);
    }

    @Override
    public InputStream openInputStream() {
        return new ByteArrayInputStream(bytes());
    }

    @Override
    public OutputStream openOutputStream() {
        bytes.reset();
        return bytes;
    }

    @Override
    public Writer openWriter() {
        return new OutputStreamWriter(openOutputStream(), StandardCharsets.UTF_8);
    }
}
