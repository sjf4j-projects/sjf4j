package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.BindingException;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.schema.ValidationException;
import org.sjf4j.schema.ValidationResult;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class InputValidatorProcessorTest {
    private static final String RECORDS = """
            {"type":"array","minItems":1,"maxItems":2,"items":{
              "type":"object","required":["id"],"additionalProperties":false,
              "properties":{"id":{"type":"integer","minimum":2},"a/b~":{"type":"string","minLength":2}}
            }}
            """;

    @Test
    void consumesOneDocumentAndPreservesNodeMethods() throws Exception {
        try (Fixture f = compile(false, schema(RECORDS) + "boolean valid(@Input String parser);"
                + schema(RECORDS) + "void check(Reader reader);"
                + schema(RECORDS) + "boolean bytes(@Input byte[] input);"
                + schema(RECORDS) + "boolean stream(InputStream input);"
                + schema(RECORDS) + "boolean node(String value);"
                + schema("true") + "boolean any(@Input String value);")) {
            assertFalse(f.source.contains("readRaw("));
            assertTrue(f.source.contains("parser.skip()"));
            assertTrue(f.source.contains("parser.readNumberExact()"));
            String json = "[{\"a/b~\":\"😀x\",\"id\":2.0}]";
            assertTrue(f.valid(json));
            assertFalse(f.call("node", json));
            assertTrue(f.<Boolean>call("bytes", byte[].class, json.getBytes(UTF_8)));
            InputStream stream = new ByteArrayInputStream(json.getBytes(UTF_8)) {
                @Override public void close() { fail("closed caller's stream"); }
            };
            assertTrue(f.<Boolean>call("stream", InputStream.class, stream));
            for (String invalid : new String[]{"null", "[]", "[{}]", "[{\"id\":null}]", "[{\"id\":1}]",
                    "[{\"id\":2.0000000000000000001}]", "[{\"id\":2,\"extra\":0}]",
                    "[{\"id\":2},{\"id\":2},{\"id\":2}]"}) {
                assertFalse(f.valid(invalid), invalid);
            }
            Reader reader = new StringReader("[{\"id\":2},{\"a/b~\":\"😀\"}]") {
                @Override public void close() { fail("closed caller's reader"); }
            };
            ValidationException failure = assertThrows(ValidationException.class,
                    () -> f.call("check", Reader.class, reader));
            ValidationResult.Detail error = failure.getResult().getLastError();
            assertEquals("/1/a~1b~0", error.getInstancePs().rootedPointerExpr());
            assertEquals("/items/properties/a~1b~0/minLength", error.getKeywordPs().rootedPointerExpr());
            assertTrue(f.call("any", "null"));
            assertThrows(NullPointerException.class, () -> f.valid(null));
            for (String bad : new String[]{"", "[] []", "{\"nested\":[}"}) {
                assertThrows(BindingException.class, () -> f.call("any", bad));
            }
        }
    }

    @Test
    void selectsOnlyApplicableAssertionsAndSkipsUnknownSubtrees() throws Exception {
        String schema = """
                {"type":["array","object","null"],"minProperties":1,"maxProperties":3,
                 "propertyNames":{"pattern":"^[a-z]+$"},"dependentRequired":{"a":["b"]},
                 "patternProperties":{"^x":{"type":"number","multipleOf":0.1}},
                 "additionalProperties":{"type":["object","null"]},
                 "prefixItems":[{"enum":[null,1,"ok"]}],"items":{"type":"boolean"}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String value);"
                + schema("{\"format\":\"email\"}") + "boolean format(@Input String s, boolean strict);"
                + schema("{\"required\":[\"k\"]}") + "boolean presence(@Input String s);")) {
            for (String json : new String[]{"null", "[null,true]", "[1.0]", "[\"ok\",false]",
                    "{\"b\":null,\"a\":{},\"x\":0.3}", "{\"a\":null,\"b\":null}"}) {
                assertTrue(f.valid(json), json);
            }
            for (String json : new String[]{"false","{}", "[{}]", "[1,null]", "{\"x\":0.31}", "{\"A\":null}",
                    "{\"a\":null}", "{\"b\":1}", "{\"b\":{},\"c\":{},\"d\":{},\"e\":{}}"}) {
                assertFalse(f.valid(json), json);
            }
            assertTrue(f.call("presence", "{\"unknown\":[{},[1]],\"k\":null}"));
            assertTrue(f.call("presence", "false"));
            assertFalse(f.call("presence", "{}"));
            var format = f.impl.getClass().getMethod("format", String.class, boolean.class);
            assertEquals(true, format.invoke(f.impl, "\"bad\"", false));
            assertEquals(false, format.invoke(f.impl, "\"bad\"", true));
        }
    }

    @Test
    void typeAndPresenceDoNotRequestDecodedValues() throws Exception {
        String shape = """
                {"type":"object","required":["payload"],"properties":{
                  "payload":{"type":"string"},"count":{"type":"number"},"time":{"format":"date-time"}
                }}
                """;
        try (Fixture f = compile(false, schema(shape) + "boolean valid(@Input String input);")) {
            assertTrue(f.source.contains("parser.peek()"));
            assertTrue(f.source.contains("parser.skip()"));
            assertFalse(f.source.contains("parser.read"));
            assertTrue(f.valid("{\"payload\":\"a\",\"count\":1,\"time\":\"ignored\"}"));
            assertFalse(f.valid("{\"payload\":null}"));
            assertFalse(f.valid("{\"payload\":false,"));
        }
    }

    @Test
    void resolvesAutoBackendAndDistinguishesBooleanSchemasFromNull() throws Exception {
        var result = process(false, schema("false") + "boolean valid(@Input String input);"
                + schema("{\"type\":\"null\"}") + "boolean nullable(@Input String input);"
                + schema(RECORDS) + "boolean records(@Input String input);", "AUTO");
        try (Fixture f = fixture(result)) {
            assertFalse(f.valid("null"));
            assertTrue(f.call("nullable", "null"));
            assertFalse(f.call("nullable", "[]"));
            assertTrue(f.call("records", "[{\"id\":2}]"));
            assertFalse(f.call("records", "[{\"id\":2.5}]"));
        }
    }

    @Test
    void tracksPresenceAcrossWordBoundaries() throws Exception {
        String names = IntStream.range(0, 65).mapToObj(i -> "\"k" + i + "\"").collect(Collectors.joining(","));
        String object = "{" + names.replace(",", ":null,") + ":null}";
        try (Fixture f = compile(false, schema("{\"required\":[" + names + "]}")
                + "boolean valid(@Input String value);")) {
            assertTrue(f.valid(object));
            assertFalse(f.valid(object.replace(",\"k64\":null", "")));
            assertFalse(f.valid(object.replace("\"k0\":null,", "")));
        }
    }

    @Test
    void materializesOnlyAtTheSelectedBoundary() throws Exception {
        String unique = schema("{\"items\":{\"uniqueItems\":true}}") + "boolean valid(@Input String s);";
        var rejected = process(false, unique);
        assertFalse(rejected.success);
        assertTrue(rejected.diagnostics().contains("items/uniqueItems"), rejected.diagnostics());
        assertTrue(rejected.diagnostics().contains("fallback=true"));
        try (Fixture f = compile(true, unique)) {
            assertTrue(f.source.indexOf("parser.nextElement()") >= 0);
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextElement()"));
            assertFalse(f.source.contains("SchemaPlan"));
            assertTrue(f.valid("[[1,2],[1,2]]"));
            assertFalse(f.valid("[[1,2],[1,1.0]]"));
        }
        try (Fixture f = compile(true, schema(RECORDS) + "ValidationResult detail(@Input String s);")) {
            ValidationResult detail = f.call("detail", String.class, "[{},{}]");
            assertFalse(detail.isValid());
            assertEquals(2, detail.getErrors().size());
        }
    }

    @Test
    void rejectsInvalidInputSignatures() throws Exception {
        for (String parameter : new String[]{"@Input Object value", "String value, @Input boolean strict"}) {
            var result = process(false, schema("true") + "boolean valid(" + parameter + ");");
            assertFalse(result.success);
            assertTrue(result.diagnostics().contains("@Input"), result.diagnostics());
        }
    }

    @Test
    void recursiveHelpersConsumeOneChildAndRejectNonProgressingCycles() throws Exception {
        String tree = """
                {"type":"array","items":{"anyOf":[{"type":"null"},{"$ref":"#"}]}}
                """;
        try (Fixture f = compile(false, schema(tree) + "boolean valid(@Input String s);")) {
            assertTrue(f.source.contains("_validateReference("));
            assertFalse(f.source.contains("readRaw("));
            assertTrue(f.valid("[null,[[null],[]],null]"));
            assertFalse(f.valid("[[],[[null],[]],2]"));
        }
        var cycle = process(false, schema("{\"$ref\":\"#\"}") + "boolean valid(@Input String s);");
        assertFalse(cycle.success);
        assertTrue(cycle.diagnostics().contains("without instance descent"), cycle.diagnostics());
    }

    @Test
    void dispatchesByShapeAndCountsOverlappingScalarBranches() throws Exception {
        String choice = """
                {"oneOf":[{"type":"array","minItems":1},{"type":"object","required":["x"]},
                          {"type":"integer"},{"type":"number","minimum":0}]}
                """;
        String scalar = """
                {"type":"string","allOf":[{"minLength":2},{"not":{"const":"bad"}}],
                 "if":{"pattern":"^x"},"then":{"maxLength":2},"else":{"maxLength":4}}
                """;
        try (Fixture f = compile(false, schema(choice) + "boolean valid(@Input String s);"
                + schema(choice) + "void check(Reader reader);"
                + schema(scalar) + "boolean text(@Input String s);")) {
            assertTrue(f.valid("[1]"));
            assertTrue(f.valid("{\"x\":null}"));
            assertTrue(f.valid("-1"));
            assertTrue(f.valid("1.5"));
            assertFalse(f.valid("1.0"));
            assertFalse(f.valid("null"));
            assertFalse(f.valid("{}"));
            ValidationException e = assertThrows(ValidationException.class,
                    () -> f.call("check", Reader.class, new StringReader("[]")));
            assertEquals("oneOf", e.getResult().getLastError().getKeyword());
            assertTrue(f.call("text", "\"xy\""));
            assertTrue(f.call("text", "\"abc\""));
            assertFalse(f.call("text", "\"bad\""));
            assertFalse(f.call("text", "\"xyz\""));
            assertFalse(f.call("text", "\"a\""));
        }
    }

    @Test
    void overlappingObjectBranchesRequireOnlyAnItemRead() throws Exception {
        String schema = """
                {"items":{"anyOf":[{"required":["left"]},{"required":["right"]}]}}
                """;
        String method = schema(schema) + "boolean valid(@Input String s);";
        var rejected = process(false, method);
        assertFalse(rejected.success);
        assertTrue(rejected.diagnostics().contains("items/anyOf"), rejected.diagnostics());
        try (Fixture f = compile(true, method)) {
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextElement()"));
            assertTrue(f.valid("[{\"left\":1},{\"right\":2}]"));
            assertFalse(f.valid("[{\"left\":1},{}]"));
        }
    }

    private static String schema(String json) {
        return "@ValidJsonSchema(" + JavaWriter.stringLiteral(json) + ") ";
    }

    private static NavigatorTestCompiler.Result process(boolean fallback, String methods) throws Exception {
        return process(fallback, methods, "SIMPLE");
    }

    private static NavigatorTestCompiler.Result process(boolean fallback, String methods, String backend) throws Exception {
        String source = """
                package fixture;
                import java.io.*;
                import org.sjf4j.annotation.*;
                import org.sjf4j.annotation.schema.*;
                import org.sjf4j.schema.ValidationResult;
                @CompiledValidator(backend = Backend.%s, fallback = %s)
                public interface Check { %s }
                """.formatted(backend, fallback, methods);
        return NavigatorTestCompiler.compile(Map.of("fixture/Check.java", source), CodegenProcessor.class);
    }

    private static Fixture compile(boolean fallback, String methods) throws Exception {
        return fixture(process(fallback, methods));
    }

    private static Fixture fixture(NavigatorTestCompiler.Result result) throws Exception {
        assertTrue(result.success, result.diagnostics());
        return new Fixture(result.classLoader(InputValidatorProcessorTest.class.getClassLoader()),
                result.generatedSource("fixture/Check_Impl.java"));
    }

    private static final class Fixture implements AutoCloseable {
        final URLClassLoader loader;
        final Object impl;
        final String source;

        Fixture(URLClassLoader loader, String source) throws Exception {
            this.loader = loader;
            this.source = source;
            impl = loader.loadClass("fixture.Check_Impl").getConstructor().newInstance();
        }

        boolean valid(String json) throws Exception {
            return call("valid", json);
        }

        boolean call(String name, String json) throws Exception {
            return call(name, String.class, json);
        }

        @SuppressWarnings("unchecked")
        <T> T call(String name, Class<?> type, Object input) throws Exception {
            try {
                return (T) impl.getClass().getMethod(name, type).invoke(impl, input);
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof Exception cause) throw cause;
                throw e;
            }
        }

        @Override public void close() throws Exception { loader.close(); }
    }
}
