package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputNavigatorProcessorTest {
    @TempDir
    Path dir;

    @Test
    void allInputTypesReachStreamingCompiler() throws Exception {
        String messages = compile("SIMPLE",
                "@GetByPath(\"$.users[0].name\") String text(@Input String json);\n" +
                "@GetByPath(\"$.users[0]\") Object bytes(@Input byte[] json);\n" +
                "@GetByPath(\"$.name\") String reader(java.io.Reader json);\n" +
                "@GetByPath(\"$.name\") String stream(java.io.InputStream json);\n" +
                "@GetByPath(\"$.name\") String stringReader(java.io.StringReader json);\n" +
                "@GetByPath(\"$.name\") String byteStream(java.io.ByteArrayInputStream json);\n" +
                "@GetByPath(\"$.name\") String annotatedReader(@Input java.io.Reader json);\n" +
                "@GetByPath(\"$.name\") String annotatedStream(@Input java.io.InputStream json);\n" +
                "@GetByPath(\"$.name\") String node(java.util.Map<String, String> root);", false);
        String boundary = "Streaming input path emission is not supported yet";
        assertEquals(8, messages.split(boundary, -1).length - 1, messages);
        assertFalse(Files.exists(dir.resolve("testcase/Paths_Impl.class")));
    }

    @Test
    void rejectsInvalidInputSignaturesAndSelectors() throws Exception {
        String messages = compile("SIMPLE",
                "@GetByPath(\"$.name\") String wrong(@Input int json);\n" +
                "@GetByPath(\"$.name\") String extra(@Input String json, int index);\n" +
                "@GetByPath(\"$.name\") String twice(@Input String a, @Input String b);\n" +
                "@GetByPath(\"$.name\") void missingReturn(@Input String json);\n" +
                "@PutByPath(\"$.name\") String put(@Input String json, String value);\n" +
                "@PutByPath(\"$.name\") String putReader(java.io.Reader json, String value);\n" +
                "@GetByPath(\"$.name\") String extraStream(java.io.InputStream json, int index);\n" +
                "@FindByPath(\"$.users[*]\") java.util.List<String> find(@Input String json);\n" +
                "@GetByPath(\"$.users[-1]\") String negative(@Input String json);\n" +
                "@GetByPath(\"$.users[*]\") String wildcard(@Input String json);\n" +
                "@GetByPath(\"/users/0\") String pointer(@Input String json);", false);
        for (String expected : Arrays.asList(
                "@Input must be String, byte[], InputStream, or Reader",
                "Streaming input method must have exactly one input parameter",
                "Streaming input method must return the path value",
                "Streaming input is read-only",
                "Streaming input @FindByPath is not supported yet",
                "Streaming input does not support negative array indexes",
                "Streaming input supports only Name and nonnegative Index paths",
                "Streaming input requires a non-root JSONPath")) {
            assertTrue(messages.contains(expected), messages);
        }
    }

    @Test
    void rejectsNonJsonBackendForInputOnly() throws Exception {
        String messages = compile("SNAKE",
                "@GetByPath(\"$.name\") String get(java.io.Reader json);", false);
        assertTrue(messages.contains("Backend SNAKE does not support format JSON"), messages);
    }

    @Test
    void nodeOnlyDoesNotResolveBackend() throws Exception {
        compile("SNAKE",
                "@GetByPath(\"$.name\") String get(java.util.Map<String, String> root);\n" +
                "@GetByPath(\"$[0]\") byte first(byte[] root);", true);
        assertTrue(Files.exists(dir.resolve("testcase/Paths_Impl.class")));
    }

    private String compile(String backend, String methods, boolean expected) throws Exception {
        Path source = dir.resolve("Paths.java");
        Files.write(source, ("package testcase;\n" +
                "import org.sjf4j.annotation.*;\n" +
                "import org.sjf4j.annotation.path.*;\n" +
                "@CompiledNavigator(backend = Backend." + backend + ")\n" +
                "public interface Paths {\n" + methods + "\n}\n").getBytes(StandardCharsets.UTF_8));
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager files =
                     compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            boolean ok = compiler.getTask(null, files, diagnostics, Arrays.asList(
                            "-classpath", System.getProperty("java.class.path"),
                            "-processor", TestNavigatorProcessor.class.getName(),
                            "-d", dir.toString()), null,
                    files.getJavaFileObjectsFromFiles(Collections.singletonList(source.toFile()))).call();
            String messages = diagnostics.getDiagnostics().toString();
            assertEquals(expected, ok, messages);
            return messages;
        }
    }
}
