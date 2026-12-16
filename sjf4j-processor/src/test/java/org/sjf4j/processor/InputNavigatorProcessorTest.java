package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputNavigatorProcessorTest {
    @TempDir
    Path dir;

    @Test
    void allInputTypesExecuteStreamingPaths() throws Exception {
        compile("SIMPLE",
                "@GetByPath(\"$.users[0].name\") String text(@Input String json);\n" +
                "@GetByPath(\"$.users[1].name\") String bytes(@Input byte[] json);\n" +
                "@GetByPath(\"$.name\") String reader(java.io.Reader json);\n" +
                "@GetByPath(\"$.name\") String stream(java.io.InputStream json);\n" +
                "@GetByPath(\"$.name\") String stringReader(java.io.StringReader json);\n" +
                "@GetByPath(\"$.name\") String byteStream(java.io.ByteArrayInputStream json);\n" +
                "@GetByPath(\"$.name\") String annotatedReader(@Input java.io.Reader json);\n" +
                "@GetByPath(\"$.name\") String annotatedStream(@Input java.io.InputStream json);\n" +
                "@GetByPath(\"$.name\") String node(java.util.Map<String, String> root);", true);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            String json = "{\"skip\":[{},1],\"users\":[{\"name\":\"A\"},{\"name\":\"B\"}],\"tail\":true}";
            assertEquals("A", call(nav, "text", String.class, json));
            assertEquals("B", call(nav, "bytes", byte[].class, json.getBytes(StandardCharsets.UTF_8)));
            String name = "{\"name\":\"C\"}";
            byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
            assertEquals("C", call(nav, "reader", Reader.class, new StringReader(name)));
            assertEquals("C", call(nav, "stream", InputStream.class, new ByteArrayInputStream(bytes)));
            assertEquals("C", call(nav, "stringReader", StringReader.class, new StringReader(name)));
            assertEquals("C", call(nav, "byteStream", ByteArrayInputStream.class, new ByteArrayInputStream(bytes)));
            assertEquals("C", call(nav, "annotatedReader", Reader.class, new StringReader(name)));
            assertEquals("C", call(nav, "annotatedStream", InputStream.class, new ByteArrayInputStream(bytes)));
            assertEquals("D", call(nav, "node", java.util.Map.class, Collections.singletonMap("name", "D")));
        }
        String generated = new String(Files.readAllBytes(dir.resolve("testcase/Paths_Impl.java")), StandardCharsets.UTF_8);
        assertTrue(generated.contains(".skip()"), generated);
        assertTrue(generated.contains(".nextElement()"), generated);
        assertFalse(generated.contains(".readRaw("), generated);
        assertFalse(generated.contains("JsonPath.parse"), generated);
    }

    @Test
    void missingPathsAndDocumentLifecycle() throws Exception {
        compile("JACKSON2", false,
                "@GetByPath(\"$.a[1].n\") Integer get(@Input String json);\n" +
                "@GetByPath(\"$[0]\") int first(@Input String json);\n" +
                "@GetByPath(\"$.n\") boolean flag(@Input String json);\n" +
                "@GetByPath(\"$.n\") long number(@Input String json);\n" +
                "@GetByPath(\"$.a[1].n\") Integer reader(java.io.Reader parser);", true);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            assertEquals(7, call(nav, "get", String.class, "{\"a\":[0,{\"n\":7},9]}"));
            for (String json : Arrays.asList("null", "[]", "{}", "{\"a\":null}",
                    "{\"a\":[0]}", "{\"a\":[0,{}]}", "{\"a\":[0,{\"n\":null}]}",
                    "{\"a\":[],\"a\":[0,{\"n\":7}]}")) {
                assertNull(call(nav, "get", String.class, json), json);
            }
            assertEquals(7, call(nav, "get", String.class,
                    "{\"a\":[0,{\"n\":7}],\"a\":[0,{\"n\":8}]}"));
            assertEquals(7, call(nav, "get", String.class,
                    "{\"a\":[0,{\"n\":7}],\"a\":[]}"));
            assertEquals(3, call(nav, "first", String.class, "[3,4]"));
            assertEquals(true, call(nav, "flag", String.class, "{\"n\":true,\"n\":false}"));
            assertEquals(0L, call(nav, "number", String.class, "{\"n\":0}"));
            InvocationTargetException absent = assertThrows(InvocationTargetException.class,
                    () -> call(nav, "number", String.class, "{\"n\":null,\"n\":1}"));
            assertTrue(absent.getCause() instanceof org.sjf4j.exception.BindingException);
            assertEquals(1L, call(nav, "number", String.class, "{\"n\":1,\"n\":null}"));
            for (String json : Arrays.asList("[]", "[null]", "[3,]", "[3] {}")) {
                InvocationTargetException error = assertThrows(InvocationTargetException.class,
                        () -> call(nav, "first", String.class, json));
                assertTrue(error.getCause() instanceof org.sjf4j.exception.BindingException, json);
            }
            final boolean[] closed = {false};
            StringReader reader = new StringReader("{\"a\":[0,{\"n\":9}]}") {
                @Override public void close() { closed[0] = true; super.close(); }
            };
            assertEquals(9, call(nav, "reader", Reader.class, reader));
            assertFalse(closed[0]);
            reader.close();
        }
        String generated = new String(Files.readAllBytes(dir.resolve("testcase/Paths_Impl.java")), StandardCharsets.UTF_8);
        assertTrue(generated.contains(".readIntValue()"), generated);
        assertTrue(generated.contains(".readBooleanValue()"), generated);
        assertTrue(generated.contains(".readLongValue()"), generated);
    }

    private URLClassLoader loader() throws Exception {
        return new URLClassLoader(new URL[]{dir.toUri().toURL()}, getClass().getClassLoader());
    }

    private Object implementation(URLClassLoader loader) throws Exception {
        return Class.forName("testcase.Paths_Impl", true, loader).getConstructor().newInstance();
    }

    private Object call(Object nav, String method, Class<?> inputType, Object input) throws Exception {
        return nav.getClass().getMethod(method, inputType).invoke(nav, input);
    }

    @Test
    void descendantReusesNodeTraversalAtLocalBoundary() throws Exception {
        compile("SIMPLE", true, true,
                "@FindByPath(\"$..name\") java.util.List<String> scalar(@Input String json);\n" +
                "@FindByPath(\"$.books..name..title\") java.util.List<String> complex(@Input String json);\n" +
                "@FindByPath(\"$.books..users\") java.util.List<Object> structured(@Input String json);", true);
        String generated = new String(Files.readAllBytes(dir.resolve("testcase/Paths_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(generated.contains("visitInputDescendant"), generated);
        assertTrue(generated.contains("findInputNode"), generated);
        assertTrue(generated.contains(".readRaw("), generated);
        assertTrue(generated.contains(".skip()"), generated);
        assertFalse(generated.contains("InputDescendantState"), generated);
        assertFalse(generated.contains("JsonPath.parse"), generated);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            assertEquals(Arrays.asList("A", "B"), call(nav, "scalar", String.class,
                    "{\"child\":{\"name\":\"B\"},\"name\":\"A\"}"));
            assertEquals(Arrays.asList("A", "B"), call(nav, "complex", String.class,
                    "{\"ignored\":{\"name\":{\"title\":\"X\"}},\"books\":[{\"name\":{\"title\":\"A\"}},"
                            + "{\"name\":{\"title\":\"B\"}}]}"));
            assertEquals(Collections.emptyList(), call(nav, "structured", String.class, "{\"books\":null}"));
        }
    }

    @Test
    void findMaterializesOnlyAtFirstUnsupportedStreamingSelector() throws Exception {
        compile("SIMPLE", true, true,
                "@FindByPath(\"$.a[2,0,2]\") java.util.List<String> union(@Input String json);\n" +
                "@FindByPath(\"$.a[-1]\") java.util.List<String> last(@Input String json);\n" +
                "@FindByPath(\"$.a[-2:]\") java.util.List<String> tail(@Input String json);\n" +
                "@FindByPath(\"$.a[::-1]\") java.util.List<String> reverse(@Input String json);\n" +
                "@FindByPath(\"$.a[?(@.age > 1)].name\") java.util.List<String> filter(@Input String json);\n" +
                "@FindByPath(\"$.a[?(@.age > $.min)].name\") java.util.List<String> rooted(@Input String json);", true);
        String source = new String(Files.readAllBytes(dir.resolve("testcase/Paths_Impl.java")), StandardCharsets.UTF_8);
        assertTrue(source.contains(".readRaw("), source);
        assertTrue(source.contains(".skip()"), source);
        assertFalse(source.contains("JsonPath.parse("), source);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            String json = "{\"a\":[\"A\",\"B\",\"C\"],\"ignored\":[1,2]}";
            assertEquals(Arrays.asList("C", "A", "C"), call(nav, "union", String.class, json));
            assertEquals(Collections.singletonList("C"), call(nav, "last", String.class, json));
            assertEquals(Arrays.asList("B", "C"), call(nav, "tail", String.class, json));
            assertEquals(Arrays.asList("C", "B", "A"), call(nav, "reverse", String.class, json));
            String objects = "{\"a\":[{\"age\":1,\"name\":\"A\"},{\"age\":3,\"name\":\"B\"}],\"min\":2}";
            assertEquals(Collections.singletonList("B"), call(nav, "filter", String.class, objects));
            assertEquals(Collections.singletonList("B"), call(nav, "rooted", String.class, objects));
        }
    }

    @Test
    void negativeGetUsesRawSuffixOnlyWhenEnabled() throws Exception {
        compile("SIMPLE", true, true,
                "@GetByPath(\"$.a[-1].name\") String last(@Input String json);\n" +
                "@GetByPath(\"$.a[{i}][{key}]\") String dynamic(@Input String json, int i, String key);\n" +
                "@GetByPath(\"$.a[-1]\") java.util.OptionalInt optional(@Input String json);\n" +
                "@GetByPath(\"$.a[-1]\") int primitive(@Input String json);", true);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            String json = "{\"a\":[{\"name\":\"A\"},{\"name\":\"B\"}]}";
            assertEquals("B", call(nav, "last", String.class, json));
            java.lang.reflect.Method dynamic = nav.getClass().getMethod("dynamic", String.class, int.class, String.class);
            assertEquals("A", dynamic.invoke(nav, json, 0, "name"));
            assertEquals("B", dynamic.invoke(nav, json, -1, "name"));
            assertNull(dynamic.invoke(nav, json, -3, "name"));
            assertEquals(java.util.OptionalInt.empty(), call(nav, "optional", String.class, "{\"a\":[null]}"));
            assertNull(call(nav, "optional", String.class, "{\"a\":[]}"));
            assertEquals(7, call(nav, "primitive", String.class, "{\"a\":[7]}"));
            assertThrows(InvocationTargetException.class, () -> call(nav, "primitive", String.class, "{\"a\":[null]}"));
        }
    }

    @Test
    void materializingSelectorsRequireExplicitFallback() throws Exception {
        String diagnostics = compile("SIMPLE",
                "@FindByPath(\"$..name\") java.util.List<String> names(@Input String json);\n" +
                "@FindByPath(\"$[1,0]\") java.util.List<String> union(@Input String json);\n" +
                "@FindByPath(\"$[?(@.age > 1)]\") java.util.List<Object> filter(@Input String json);\n" +
                "@FindByPath(\"$[::-1]\") java.util.List<String> reverse(@Input String json);\n" +
                "@GetByPath(\"$[-1]\") String last(@Input String json);", false);
        assertTrue(diagnostics.contains("@CompiledNavigator(fallback=true)"), diagnostics);
    }

    @Test
    void rejectsInvalidInputSignaturesAndSelectors() throws Exception {
        String messages = compile("SIMPLE",
                "@GetByPath(\"$.name\") String wrong(@Input int json);\n" +
                "@GetByPath(\"$.name\") String extra(@Input String json, int index);\n" +
                "@GetByPath(\"$.name\") String twice(@Input String a, @Input String b);\n" +
                "@GetByPath(\"$[{index}]\") String wrongParam(@Input String json, long index);\n" +
                "@GetByPath(\"$[{index}]\") String missingParam(@Input String json);\n" +
                "@FindByPath(\"$[{index}]\") java.util.List<String> findParam(@Input String json, int index);\n" +
                "@FindByPath(\"$[{index}]\") java.util.List<String> unboundFindParam(@Input String json);\n" +
                "@GetByPath(\"$.name\") void missingReturn(@Input String json);\n" +
                "@PutByPath(\"$.name\") String put(@Input String json, String value);\n" +
                "@PutByPath(\"$.name\") String putReader(java.io.Reader json, String value);\n" +
                "@GetByPath(\"$.name\") String extraStream(java.io.InputStream json, int index);\n" +
                "@FindByPath(\"$.users[*]\") String findWrong(@Input String json);\n" +
                "@FindByPath(\"$.users[*]\") java.util.List<? extends String> findWildcardType(@Input String json);\n" +
                "@FindByPath(\"$.users[:2:0]\") java.util.List<String> zeroSlice(@Input String json);\n" +
                "@GetByPath(\"$.users[-1]\") String negative(@Input String json);\n" +
                "@GetByPath(\"$.users[*]\") String wildcard(@Input String json);\n" +
                "@GetByPath(\"$\" ) String root(@Input String json);\n" +
                "@GetByPath(\"$[+]\") String append(@Input String json);", false);
        for (String expected : Arrays.asList(
                "@Input must be String, byte[], InputStream, or Reader",
                "Streaming input @FindByPath must have exactly one input parameter",
                "@Input is only allowed on the first parameter",
                "method parameter 'index' is not used by the path",
                "path parameter 'index' must be String or int",
                "path parameter '{index}' has no matching method parameter",
                "Streaming input method must return the path value",
                "Streaming input is read-only",
                "Streaming input @FindByPath return type must be List<T>",
                "Streaming input @FindByPath return List element type is not writable",
                "slice step cannot be 0",
                "Streaming input @FindByPath supports only Name, Index, Wildcard, Slice, Descendant, Union and Filter paths",
                "use @CompiledNavigator(fallback=true)",
                "Streaming input supports only Name and nonnegative Index paths",
                "Streaming input requires a non-root path")) {
            assertTrue(messages.contains(expected), messages);
        }
    }

    @Test
    void supportsPointerTokensWithoutDuplicatingContinuations() throws Exception {
        compile("SIMPLE",
                "@GetByPath(\"/users/2/name\") String get(@Input String json);\n" +
                "@GetByPath(\"/0/1/2\") Integer nested(@Input String json);\n" +
                "@GetByPath(\"/01\") String leadingZero(@Input String json);\n" +
                "@GetByPath(\"/-\") String dash(@Input String json);\n" +
                "@GetByPath(\"/a~1b/~0/\") String escaped(@Input String json);\n" +
                "@FindByPath(\"/users/2/name\") java.util.List<String> find(@Input String json);", true);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            assertEquals("C", call(nav, "get", String.class, "{\"users\":[{}, {}, {\"name\":\"C\"}]}"));
            assertEquals("C", call(nav, "get", String.class, "{\"users\":{\"2\":{\"name\":\"C\"}}}"));
            assertEquals(7, call(nav, "nested", String.class, "[{\"1\":[0,1,7]}]"));
            assertEquals("zero", call(nav, "leadingZero", String.class, "{\"01\":\"zero\"}"));
            assertNull(call(nav, "leadingZero", String.class, "[\"A\",\"B\"]"));
            assertEquals("dash", call(nav, "dash", String.class, "{\"-\":\"dash\"}"));
            assertNull(call(nav, "dash", String.class, "[\"A\"]"));
            assertEquals("escaped", call(nav, "escaped", String.class, "{\"a/b\":{\"~\":{\"\":\"escaped\"}}}"));
            assertEquals(Collections.singletonList("C"), call(nav, "find", String.class,
                    "{\"users\":{\"2\":{\"name\":\"C\"}}}"));
            assertEquals(Collections.emptyList(), call(nav, "find", String.class, "{\"users\":[]}"));
        }
        String source = new String(Files.readAllBytes(dir.resolve("testcase/Paths_Impl.java")), StandardCharsets.UTF_8);
        assertEquals(1, source.split("\\.readInt\\(\\)", -1).length - 1, source);
    }

    @Test
    void emitsOneContinuationPerWildcardAndUsesPortableTerminalRead() throws Exception {
        compile("SIMPLE",
                "@FindByPath(\"$[*][*][*]\") java.util.List<Integer> nested(@Input String json);\n" +
                "@FindByPath(\"$[:]\") java.util.List<Integer> all(@Input String json);\n" +
                "@FindByPath(\"$[*]\") java.util.List raw(@Input String json);", true);
        String source = new String(Files.readAllBytes(dir.resolve("testcase/Paths_Impl.java")), StandardCharsets.UTF_8);
        assertEquals(2, source.split("\\.readInt\\(\\)", -1).length - 1, source);
        assertFalse(source.contains("JsonPath.parse("), source);
        assertFalse(source.contains("NodeWalker"), source);
    }

    @Test
    void streamingFindDoesNotFallBackForUnsupportedSelectors() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(java.util.Map.of(
                "fixture/Unsupported.java", """
                package fixture;
                import org.sjf4j.annotation.*;
                import org.sjf4j.annotation.path.*;
                import java.util.List;
                @CompiledNavigator(backend=Backend.SIMPLE, fallback=true)
                public interface Unsupported {
                    @FindByPath("$[{index}]") List<Object> param(@Input String json);
                }
                """));
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("Streaming input @FindByPath supports only Name"), result.diagnostics());
    }

    @Test
    void inputParameterNamesCannotShadowGeneratedTypesOrMetadata() throws Exception {
        compile("SIMPLE",
                "@GetByPath(\"$.n\") int number(@Input String JsonType);\n" +
                "@GetByPath(\"$.n\") Object raw(@Input String NodeConfig);\n" +
                "@GetByPath(\"$.id\") java.util.UUID id(@Input String uuidValueInfo);\n" +
                "@FindByPath(\"$.ids[*]\") java.util.List<java.util.UUID> ids(@Input String uuidValueSet);\n" +
                "@GetByPath(\"$.id\") java.util.UUID codec(@Input String StreamingIO);\n" +
                "@FindByPath(\"$.ids[*]\") java.util.List<java.util.UUID> root(@Input String org);\n" +
                "@GetByPath(\"$.n\") int internal(@Input String _input);", true);
        try (URLClassLoader loader = loader()) {
            Object nav = implementation(loader);
            String id = "123e4567-e89b-12d3-a456-426614174000";
            String json = "{\"n\":9,\"id\":\"" + id + "\",\"ids\":[\"" + id + "\"]}";
            java.util.UUID expected = java.util.UUID.fromString(id);
            assertEquals(9, call(nav, "number", String.class, json));
            assertEquals(9, call(nav, "raw", String.class, json));
            assertEquals(expected, call(nav, "id", String.class, json));
            assertEquals(expected, call(nav, "codec", String.class, json));
            assertEquals(Collections.singletonList(expected), call(nav, "ids", String.class, json));
            assertEquals(Collections.singletonList(expected), call(nav, "root", String.class, json));
            assertEquals(9, call(nav, "internal", String.class, json));
        }
    }

    @Test
    void rejectsIncompatibleBackendForInputOnly() throws Exception {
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
        return compile(backend, false, methods, expected);
    }

    private String compile(String backend, boolean earlyTerminate, String methods, boolean expected) throws Exception {
        return compile(backend, earlyTerminate, false, methods, expected);
    }

    private String compile(String backend, boolean earlyTerminate, boolean fallback, String methods, boolean expected) throws Exception {
        Path source = dir.resolve("Paths.java");
        Files.write(source, ("package testcase;\n" +
                "import org.sjf4j.annotation.*;\n" +
                "import org.sjf4j.annotation.path.*;\n" +
                "@CompiledNavigator(backend = Backend." + backend + ", earlyTerminate = " + earlyTerminate + ", fallback = " + fallback + ")\n" +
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
