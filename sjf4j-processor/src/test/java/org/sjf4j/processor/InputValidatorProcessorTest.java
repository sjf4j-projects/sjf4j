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
            assertTrue(f.source.contains("= FormatValidator.of(\"email\");"), f.source);
            assertTrue(f.source.contains("&& !FORMAT.validate("), f.source);
            var format = f.impl.getClass().getMethod("format", String.class, boolean.class);
            assertEquals(true, format.invoke(f.impl, "\"bad\"", false));
            assertEquals(false, format.invoke(f.impl, "\"bad\"", true));
        }
    }

    @Test
    void cachesRepeatedFormatChecksWithoutShadowingParameters() throws Exception {
        String schema = """
                {"properties":{"a":{"format":"email"},"b":{"format":"email"}}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(java.util.Map<String,String> FORMAT, boolean strict);")) {
            String initializer = "FormatValidator.of(\"email\")";
            int index = f.source.indexOf(initializer);
            assertTrue(index >= 0, f.source);
            assertEquals(index, f.source.lastIndexOf(initializer), f.source);
            var valid = f.impl.getClass().getMethod("valid", Map.class, boolean.class);
            assertEquals(true, valid.invoke(f.impl, Map.of("a", "bad", "b", "bad"), false));
            assertEquals(false, valid.invoke(f.impl, Map.of("a", "bad"), true));
            assertEquals(false, valid.invoke(f.impl, Map.of("b", "bad"), true));
            assertEquals(true, valid.invoke(f.impl, Map.of("a", "a@example.com", "b", "b@example.com"), true));
        }
    }

    @Test
    void comparesScalarLiteralsWithTypedReadsAndPreservesFailures() throws Exception {
        String longLiteral = "a".repeat(7000);
        try (Fixture f = compile(false, schema("{\"enum\":[null,false,\"ok\",1.00000000000000001]}")
                + "boolean valid(@Input String s);"
                + schema("{\"const\":\"" + longLiteral + "\"}") + "boolean longLiteral(@Input String s);"
                + schema("{\"items\":{\"const\":false}}") + "void check(@Input String s);")) {
            assertTrue(f.source.contains("parser.readIfNull();"), f.source);
            assertTrue(f.source.contains("parser.readBooleanValue()"), f.source);
            assertTrue(f.source.contains("parser.readString()"), f.source);
            assertTrue(f.source.contains("parser.readNumberExact()"), f.source);
            assertFalse(f.source.contains("Nodes.equals("), f.source);
            assertTrue(f.source.contains("private static final String STRING_LITERAL = new StringBuilder("));
            assertTrue(f.call("longLiteral", "\"" + longLiteral + "\""));
            assertFalse(f.call("longLiteral", "\"" + longLiteral + "b\""));

            for (String input : new String[]{"null", "false", "\"o\\u006b\"", "1.000000000000000010"}) {
                assertTrue(f.valid(input), input);
            }
            for (String input : new String[]{"true", "\"false\"", "[]", "{}", "1.0"}) {
                assertFalse(f.valid(input), input);
            }
            assertThrows(BindingException.class, () -> f.valid("false true"));
            assertThrows(BindingException.class, () -> f.call("check", "[\"\\q\"]"));
            ValidationException failure = assertThrows(ValidationException.class, () -> f.call("check", "[false,true]"));
            ValidationResult.Detail detail = failure.getResult().getLastError();
            assertEquals("/1", detail.getInstancePs().rootedPointerExpr());
            assertEquals("/items/const", detail.getKeywordPs().rootedPointerExpr());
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
    void finalizedProjectionDeterminesFallbackEligibility() throws Exception {
        String projected = """
                {"properties":{"v":{"anyOf":[{"type":"array","items":{"type":"integer"}},
                                             {"type":"array","items":{"type":"string"}}]}},
                 "if":{"properties":{"v":{"type":"array"}}},"then":{"required":["v"]}}
                """;
        try (Fixture f = compile(false, schema(projected) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"v\":[1,2]}"));
            assertFalse(f.valid("{\"v\":[1,\"a\"]}"));
        }
        String unsupported = projected.replace("\"properties\":{\"v\"",
                "\"properties\":{\"tail\":{\"uniqueItems\":true},\"v\"");
        var rejected = process(false, schema(unsupported) + "boolean valid(@Input String s);");
        assertFalse(rejected.success);
        assertTrue(rejected.diagnostics().contains("tail"), rejected.diagnostics());
    }

    @Test
    void projectedOrdinaryAndCandidateScopesKeepIndependentOccurrenceSemantics() throws Exception {
        String projected = """
                {"properties":{"v":{"type":"object","properties":{"id":{"type":"integer"}}}},
                 "if":{"properties":{"v":{"type":"object","properties":{"kind":{"const":1}}}}},
                 "then":{"required":["needed"]}}
                """;
        try (Fixture f = compile(false, schema(projected) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.valid("{\"v\":{\"id\":false,\"id\":1},\"needed\":true}"));
            assertFalse(f.valid("{\"v\":{\"id\":1,\"id\":false},\"needed\":true}"));
            assertTrue(f.valid("{\"v\":{\"id\":1,\"id\":2},\"needed\":true}"));
            assertFalse(f.valid("{\"v\":{\"id\":1,\"kind\":0,\"kind\":1}}"));
            assertTrue(f.valid("{\"v\":{\"id\":1,\"kind\":1,\"kind\":0}}"));
        }
    }

    @Test
    void nonProgressingReferencesAreRejectedBeforeDeferredEmission() throws Exception {
        String cyclic = """
                {"$defs":{"loop":{"$ref":"#/$defs/loop"}},
                 "if":{"required":["mode"]},"then":{"properties":{"v":{"$ref":"#/$defs/loop"}}}}
                """;
        for (boolean fallback : new boolean[]{false, true}) {
            for (String method : new String[]{"boolean valid(@Input String s);", "boolean node(Object value);"}) {
                var result = process(fallback, schema(cyclic) + method);
                assertFalse(result.success);
                assertTrue(result.diagnostics().contains("without instance descent"), result.diagnostics());
            }
        }
    }

    @Test
    void recursiveReferenceAlternativesShareCompleteConsumption() throws Exception {
        String schema = """
                {"$defs":{
                   "left":{"type":"object","required":["id"],"properties":{
                       "id":{"type":"integer"},"next":{"$ref":"#/$defs/left"}}},
                   "right":{"type":"object","required":["name"],"properties":{
                       "name":{"type":"string"},"next":{"$ref":"#/$defs/right"}}}},
                 "properties":{"tail":{"type":"integer"}},
                 "oneOf":[{"required":["v"],"properties":{"v":{"$ref":"#/$defs/left"}}},
                          {"required":["v"],"properties":{"v":{"$ref":"#/$defs/right"}}}]}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("private static long _projectReference"), f.source);
            assertObjectChoiceMatchesRuntime(f, schema,
                    "{\"v\":{\"id\":1,\"next\":{\"id\":2}},\"tail\":1}",
                    "{\"v\":{\"name\":\"a\",\"next\":{\"name\":\"b\"}},\"tail\":2}",
                    "{\"v\":{\"id\":1,\"name\":\"a\",\"next\":{\"id\":2,\"name\":\"b\"}}}",
                    "{\"v\":{\"id\":1,\"name\":\"a\",\"next\":{\"name\":\"b\"}}}",
                    "{\"v\":{\"id\":1,\"next\":{\"id\":false}}}", "{\"v\":null}", "{}",
                    "{\"v\":{\"name\":\"ok\"},\"tail\":false}", "null");
            assertTrue(f.valid("{\"v\":{\"id\":false,\"id\":1,\"next\":{\"id\":2}}}"));
            assertFalse(f.valid("{\"v\":{\"id\":1,\"next\":{\"id\":2,\"id\":false}}}"));
            String nested = "{\"id\":1}";
            for (int i = 0; i < 20; i++) nested = "{\"id\":1,\"next\":" + nested + "}";
            assertTrue(f.valid("{\"v\":" + nested + "}"));
        }
    }

    @Test
    void recursiveArrayAlternativesAndAdjacentReferenceAssertions() throws Exception {
        String schema = """
                {"$defs":{
                  "numbers":{"anyOf":[{"type":"integer"},{"type":"array","items":{"$ref":"#/$defs/numbers"}}]},
                  "strings":{"anyOf":[{"type":"string"},{"type":"array","items":{"$ref":"#/$defs/strings"}}]}},
                 "type":"array","oneOf":[{"$ref":"#/$defs/numbers"},{"$ref":"#/$defs/strings"}],
                 "minItems":1}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("_projectReference"), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "[1,[2,[3]]]", "[\"a\",[\"b\"]]", "[[],[]]", "[]",
                    "[1,\"a\"]", "[[false]]", "null", "1");
        }
        String unsupported = """
                {"$defs":{"r":{"type":"object","properties":{
                    "value":{"pattern":"^a$"},"next":{"$ref":"#/$defs/r"}}}},
                 "if":{"required":["mode"]},"then":{"properties":{"v":{"$ref":"#/$defs/r"}}}}
                """;
        assertFalse(process(false, schema(unsupported) + "boolean valid(@Input String s);").success);
        try (Fixture f = compile(true, schema(unsupported) + "boolean valid(@Input String s);")) {
            assertTrue(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"v\":{\"value\":\"bad\"}}"));
            assertFalse(f.valid("{\"mode\":null,\"v\":{\"next\":{\"value\":\"bad\"}}}"));
        }
    }

    @Test
    void recursiveContainsAndItemsShareTheCandidate() throws Exception {
        String schema = """
                {"$defs":{
                   "item":{"type":"object","properties":{"next":{"$ref":"#/$defs/item"},"id":{"type":"integer"}}},
                   "match":{"type":"object","required":["id"],"properties":{"next":{"$ref":"#/$defs/match"}}}},
                 "type":"array","items":{"$ref":"#/$defs/item"},
                 "contains":{"$ref":"#/$defs/match"},"minContains":1,"maxContains":2}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("_projectReference"), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "[{}, {\"id\":1,\"next\":{\"id\":2}}]",
                    "[{\"id\":1,\"next\":{}}, {\"id\":2}]", "[{\"id\":false}]", "[{},{}]",
                    "[{\"id\":1},{\"id\":2},{\"id\":3}]", "[]", "[{\"id\":1},false]");
        }
    }

    @Test
    void recursiveReferenceProjectionPreservesWideVerdictsAndMultiplicity() throws Exception {
        StringBuilder defs = new StringBuilder(), choices = new StringBuilder();
        for (int i = 0; i < 65; i++) {
            if (i != 0) { defs.append(','); choices.append(','); }
            defs.append(("\"r%d\":{\"type\":\"object\",\"required\":[\"p%d\"],"
                    + "\"properties\":{\"next\":{\"$ref\":\"#/$defs/r%d\"}}}").formatted(i, i, i));
            choices.append(("{\"required\":[\"v\"],\"properties\":{\"v\":{\"$ref\":\"#/$defs/r%d\"}}}").formatted(i));
        }
        String schema = "{\"$defs\":{" + defs + "},\"oneOf\":[" + choices + "]}";
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("private static long[] _projectReference"), f.source);
            assertTrue(f.valid("{\"v\":{\"p63\":null,\"next\":{\"p63\":null}}}"));
            assertTrue(f.valid("{\"v\":{\"p64\":null,\"next\":{\"p64\":null}}}"));
            assertFalse(f.valid("{\"v\":{\"p63\":null,\"p64\":null,\"next\":{\"p63\":null,\"p64\":null}}}"));
            assertFalse(f.valid("{\"v\":{\"p64\":null,\"next\":{\"p63\":null}}}"));
        }
        String duplicate = """
                {"$defs":{"r":{"type":"object","properties":{"next":{"$ref":"#/$defs/r"}}}},
                 "oneOf":[{"properties":{"v":{"$ref":"#/$defs/r"}}},
                          {"properties":{"v":{"$ref":"#/$defs/r"}}}]}
                """;
        try (Fixture f = compile(false, schema(duplicate) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.valid("{\"v\":{\"next\":{}}}"));
            assertFalse(f.valid("{\"v\":null}"));
        }
    }

    @Test
    void recursiveSelectorProjectionHandlesMutualReferences() throws Exception {
        String schema = """
                {"$defs":{
                    "a":{"type":"object","patternProperties":{"^x":{"$ref":"#/$defs/b"}},
                         "additionalProperties":{"type":"integer"}},
                    "b":{"type":"array","items":{"$ref":"#/$defs/a"}}},
                 "if":{"required":["mode"]},
                 "then":{"patternProperties":{"^v":{"$ref":"#/$defs/a"}}},
                 "else":{"patternProperties":{"^v":{"type":"object","required":["ok"]}}}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("_projectReference"), f.source);
            assertObjectChoiceMatchesRuntime(f, schema,
                    "{\"mode\":true,\"v\":{\"n\":1,\"x\":[{\"x\":[{\"n\":2}]}]}}",
                    "{\"mode\":true,\"v\":{\"x\":[{\"n\":false}]}}",
                    "{\"mode\":true,\"v\":{\"x\":1}}", "{\"v\":{\"ok\":true}}", "{\"v\":{}}",
                    "{\"mode\":true,\"v\":{\"x\":[]}}", "{}", "null");
        }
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
            assertTrue(f.valid("{\"alpha\":1,\"beta\":\"ok\",\"xray\":true,\"wz\":3}"));
            assertFalse(f.call("text", "\"a\""));
        }
    }

    @Test
    void overlappingObjectBranchesShareScalarAndStructuralReads() throws Exception {
        String schema = """
                {"items":{"anyOf":[{"required":["left"],"properties":{"left":{"type":"integer"}}},{"required":["right"],"properties":{"right":{"type":"integer"}}}]}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("parser.readRaw("), f.source);
            assertTrue(f.valid("[{\"left\":1},{\"right\":2}]"));
            assertTrue(f.valid("[{\"left\":false,\"right\":2}]"));
            assertFalse(f.valid("[{\"left\":1},{}]"));
        }
        String structural = """
                {"items":{"anyOf":[{"required":["left"],"properties":{"left":{"type":"object","required":["id"]}}},
                  {"required":["right"],"properties":{"right":{"type":"integer"}}}]}}
                """;
        String method = schema(structural) + "boolean valid(@Input String s);";
        try (Fixture f = compile(false, method)) {
            assertFalse(f.source.contains("parser.readRaw("), f.source);
            assertTrue(f.valid("[{\"left\":{\"id\":1}},{\"right\":2}]"));
            assertFalse(f.valid("[{\"left\":{}},{}]"));
        }
    }

    @Test
    void closedObjectBranchesShareOneTraversalAndDeferSelectedChecks() throws Exception {
        String schema = """
                {"oneOf":[
                  {"type":"object","required":["kind","id"],
                   "properties":{"kind":{"const":"a"},"id":{"type":"string","format":"uuid"}},
                   "additionalProperties":false},
                  {"type":"object","required":["kind","n"],
                   "properties":{"kind":{"const":"b"},"n":{"type":"integer"}},
                   "patternProperties":{"^x-":true},"additionalProperties":false}]}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("closedValid"), f.source);
            assertObjectChoiceMatchesRuntime(f, schema,
                    "{\"id\":\"00000000-0000-0000-0000-000000000000\",\"kind\":\"a\"}",
                    "{\"kind\":\"b\",\"x-extra\":{},\"n\":1}",
                    "{\"kind\":\"b\",\"n\":1,\"id\":null}", "{\"kind\":\"a\",\"id\":0}",
                    "{\"kind\":\"a\",\"id\":\"bad\"}", "{\"kind\":\"b\",\"n\":1,\"extra\":null}",
                    "{}", "null", "[]");
        }
        String conditional = """
                {"if":{"properties":{"mode":{"const":"a"}},"required":["mode"]},
                 "then":{"properties":{"v":{"pattern":"^a$"}}},
                 "else":{"properties":{"v":{"format":"uuid"}}}}
                """;
        try (Fixture f = compile(false, schema(conditional) + "boolean valid(@Input String s);"
                + schema(conditional) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, conditional, "{\"v\":\"a\",\"mode\":\"a\"}",
                    "{\"v\":\"b\",\"mode\":\"a\"}", "{\"v\":\"00000000-0000-0000-0000-000000000000\",\"mode\":\"b\"}",
                    "{\"v\":\"a\",\"mode\":\"b\"}", "{\"v\":null}", "{}");
            assertTrue(f.valid("{\"mode\":\"a\",\"v\":\"b\",\"v\":\"a\"}"));
            assertFalse(f.valid("{\"mode\":\"a\",\"v\":\"a\",\"v\":\"b\"}"));
        }
    }

    @Test
    void conjunctiveStructuralBranchesKeepDirectConsumption() throws Exception {
        String schema = """
                {"allOf":[
                  {"properties":{"v":{"type":"object","required":["id"]}}},
                  {"properties":{"v":{"properties":{"id":{"type":"integer"}}}}}]}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "{\"v\":{\"id\":1}}", "{\"v\":{\"id\":false}}",
                    "{\"v\":{}}", "{\"v\":null}", "{}", "null");
        }
    }

    @Test
    void structuralBranchChecksReadOnlyTheSelectedMemberAndKeepLastValue() throws Exception {
        String schema = """
                {"if":{"required":["a"]},"then":{"properties":{"v":{"type":"object","required":["id"]}}},
                 "else":{"properties":{"v":{"type":"array","items":{"type":"integer"}}}}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("parser.readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "{\"v\":{\"id\":null},\"a\":null}",
                    "{\"v\":[1,2],\"unrelated\":{\"deep\":[{},null]}}", "{\"v\":[false]}",
                    "{\"a\":null,\"v\":{}}", "{\"a\":null}", "[]");
            assertTrue(f.valid("{\"a\":null,\"v\":{},\"v\":{\"id\":null}}"));
            assertFalse(f.valid("{\"a\":null,\"v\":{\"id\":null},\"v\":{}}"));
        }
    }

    @Test
    void recursiveMemberProjectionKeepsIndependentArrayAndObjectVerdicts() throws Exception {
        String schema = """
                {"oneOf":[
                  {"required":["v"],"properties":{"v":{"type":"array","minItems":1,
                    "prefixItems":[{"type":"object","required":["id"]}],
                    "items":{"type":"integer"},"contains":{"type":"integer"},"minContains":1,"maxContains":2}}},
                  {"required":["v"],"properties":{"v":{"type":"array","maxItems":3,
                    "items":{"anyOf":[{"type":"object","properties":{"id":{"type":"integer"}}},
                                     {"type":"number","minimum":2}]}}}}]}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "{\"v\":[{\"id\":1},2]}", "{\"v\":[{\"id\":false},1]}",
                    "{\"v\":[{\"id\":1},1,2,3]}", "{\"v\":[{\"id\":1},1,2]}",
                    "{\"v\":[{},2]}", "{\"v\":[{\"id\":1},false]}", "{\"v\":[]}", "{\"v\":null}", "{}", "null",
                    "{\"v\":[{\"id\":false},2],\"tail\":{\"nested\":[1,2]}}");
            assertTrue(f.valid("{\"v\":[{\"id\":1},2],\"v\":[{\"id\":false},1]}"));
            assertFalse(f.valid("{\"v\":[{\"id\":false},1],\"v\":[{\"id\":1},2]}"));
        }
        String unsupported = """
                {"if":{"required":["a"]},"then":{"properties":{"v":{"uniqueItems":true}}}}
                """;
        assertFalse(process(false, schema(unsupported) + "boolean valid(@Input String s);").success);
        try (Fixture f = compile(true, schema(unsupported) + "boolean valid(@Input String s);")) {
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextName()"), f.source);
            assertTrue(f.valid("{\"a\":null,\"v\":[1,2]}"));
            assertFalse(f.valid("{\"a\":null,\"v\":[1,1]}"));
        }
    }

    @Test
    void streamsStaticCoverageWithoutWideningSiblingBoundaries() throws Exception {
        String object = """
                {"type":"array","items":{
                  "$ref":"#/$defs/base","properties":{"own":{"type":"number"}},
                  "allOf":[{"properties":{"other":{"type":"boolean"}},"required":["other"]}],
                  "unevaluatedProperties":false},
                 "$defs":{"base":{"properties":{"id":{"type":"integer"}},"required":["id"]}}}
                """;
        String array = """
                {"allOf":[{"prefixItems":[true,{"type":"number"}]}],
                 "prefixItems":[{"type":"string"}],"unevaluatedItems":false}
                """;
        String closed = """
                {"allOf":[{"properties":{"id":true},"additionalProperties":false},
                          {"properties":{"other":true}}]}
                """;
        try (Fixture f = compile(false, schema(object) + "boolean valid(@Input String s);"
                + schema(array) + "boolean array(@Input String s);"
                + schema(closed) + "boolean closed(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            assertTrue(f.valid("[{\"id\":1,\"other\":false,\"own\":2}]"));
            assertFalse(f.valid("[{\"id\":1,\"other\":false,\"unused\":0}]"));
            assertFalse(f.valid("[{\"id\":1}]"));
            assertFalse(f.valid("[{\"id\":1.1,\"other\":true}]"));
            assertTrue(f.call("array", "[\"s\",2]"));
            assertFalse(f.call("array", "[\"s\",2,null]"));
            assertFalse(f.call("array", "[\"s\",false]"));
            assertTrue(f.call("closed", "{\"id\":1}"));
            assertFalse(f.call("closed", "{\"id\":1,\"other\":2}"));
        }
    }

    @Test
    void countsContainsWithoutRetainingTheArray() throws Exception {
        String types = """
                {"contains":{"type":"object"},"minContains":1,"maxContains":2,
                 "items":{"type":["object","null"]}}
                """;
        String scalar = """
                {"contains":{"type":"integer","minimum":2},"minContains":2,
                 "prefixItems":[{"type":"string"}],"items":{"type":["number","object"]}}
                """;
        try (Fixture f = compile(false, schema(types) + "boolean valid(@Input String s);"
                + schema(scalar) + "boolean scalar(@Input String s);")) {
            assertTrue(f.valid("[null,{}]"));
            assertFalse(f.valid("[null]"));
            assertFalse(f.valid("[{},{},{}]"));
            assertFalse(f.valid("[{},false]"));
            assertTrue(f.call("scalar", "[\"x\",{},2.0,3]"));
            assertFalse(f.call("scalar", "[\"x\",2.0000000000000000001,3]"));
            assertFalse(f.call("scalar", "[\"x\",2,3,false]"));
        }
        try (Fixture f = compile(false, schema("{\"items\":{\"type\":\"number\"},\"contains\":{\"minimum\":3}}")
                + "boolean valid(@Input String s);")) {
            assertTrue(f.valid("[1,3]"));
            assertFalse(f.valid("[1,2]"));
            assertFalse(f.valid("[{},1,3]"));
        }
        String complex = "{\"contains\":{\"required\":[\"id\"],\"type\":\"object\"}}";
        String method = schema(complex) + "boolean valid(@Input String s);";
        assertFalse(process(false, method).success);
        try (Fixture f = compile(true, method)) {
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextElement()"));
            assertTrue(f.valid("[{},null,{\"id\":null}]"));
            assertFalse(f.valid("[{},null]"));
        }
    }

    @Test
    void adjacentContainsContributesCoverageToUnevaluatedItems() throws Exception {
        String schema = """
                {"prefixItems":[true],"contains":{"type":"string"},
                 "minContains":1,"maxContains":2,"unevaluatedItems":false}
                """;
        String other = """
                {"contains":{"type":"number"},"minContains":0,
                 "unevaluatedItems":{"type":"boolean"}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(other) + "boolean other(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("SchemaPlan"));
            assertTrue(f.valid("[1,\"a\",\"b\"]"));
            assertTrue(f.valid("[\"a\"]"));
            assertFalse(f.valid("[1]"));
            assertFalse(f.valid("[1,2,\"a\"]"));
            assertFalse(f.valid("[\"a\",\"b\",\"c\"]"));
            assertTrue(f.call("other", "[]"));
            assertTrue(f.call("other", "[true,3,false]"));
            assertFalse(f.call("other", "[3,null]"));
        }
    }

    @Test
    void overlappingPatternsReadOnlySelectedMembers() throws Exception {
        String schema = """
                {"properties":{"ax":{"type":"object"}},"patternProperties":{
                  "^a":{"required":["id"]},"x$":{"minProperties":1}},
                 "additionalProperties":true}
                """;
        String method = schema(schema) + "boolean valid(@Input String s);";
        assertFalse(process(false, method).success);
        try (Fixture f = compile(true, method)) {
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextName()"));
            assertFalse(f.source.contains("SchemaPlan"));
            assertTrue(f.valid("{\"ax\":{\"id\":1},\"unknown\":[{},{}]}"));
            assertFalse(f.valid("{\"ax\":{}}"));
            assertFalse(f.valid("{\"ax\":1}"));
        }
        String coverageOnly = """
                {"allOf":[{"patternProperties":{"^a":true,"x$":true}}],
                 "properties":{"id":true},"unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(coverageOnly) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("));
            assertTrue(f.valid("{\"ax\":{},\"x\":2,\"id\":null}"));
            assertFalse(f.valid("{\"other\":1}"));
        }
    }

    @Test
    void repeatedStructuralReferencesSharePredicatesWithoutLosingStreamingComposition() throws Exception {
        String schema = """
                {"$defs":{"record":{"type":"object","required":["id"],
                  "properties":{"id":{"type":"integer"}}}},
                 "type":"object","properties":{
                   "a":{"$ref":"#/$defs/record"},
                   "b":{"$ref":"#/$defs/record"},
                   "c":{"$ref":"#/$defs/record","properties":{"extra":{"type":"string"}}}},
                 "additionalProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            // The standalone a/b references share a streaming helper; c
            // must still compose its reference and adjacent property assertion.
            assertEquals(1, f.source.lines().filter(line -> line.contains("private static boolean _validateReference")).count(), f.source);
            assertEquals(1, f.source.lines().filter(line -> line.contains("private static boolean _matchesSchema")).count(), f.source);
            for (String json : new String[]{"{\"a\":{\"id\":1},\"b\":{\"id\":2},\"c\":{\"id\":3,\"extra\":\"ok\"}}",
                    "{\"a\":{}}", "{\"b\":{\"id\":null}}", "{\"c\":{\"id\":1,\"extra\":false}}",
                    "{\"c\":{\"extra\":\"ok\"}}", "{\"a\":null}", "{}"}) {
                Object node = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(node);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, node), json);
            }
        }
        // Throwing calls still report the original target and current instance.
        try (Fixture f = compile(false, schema(schema) + "void check(Reader reader);")) {
            ValidationException e = assertThrows(ValidationException.class,
                    () -> f.call("check", Reader.class, new StringReader("{\"b\":{\"id\":false}}")));
            assertEquals("/b/id", e.getResult().getLastError().getInstancePs().rootedPointerExpr());
            assertEquals("/$defs/record/properties/id/type", e.getResult().getLastError().getKeywordPs().rootedPointerExpr());
        }
    }

    @Test
    void sharedReferenceKeepsDynamicScopeAndRecursiveDescent() throws Exception {
        String schema = """
                {"$id":"https://example.org/root","type":"object",
                 "$defs":{
                   "base":{"$id":"https://example.org/base","$dynamicAnchor":"node",
                     "type":"object","properties":{"children":{"type":"array","items":{"$dynamicRef":"#node"}}}},
                   "strict":{"$id":"https://example.org/strict","$dynamicAnchor":"node",
                     "$ref":"https://example.org/base","required":["id"],
                     "properties":{"id":{"type":"integer"}}}},
                 "properties":{"a":{"$ref":"https://example.org/base"},
                   "b":{"$ref":"https://example.org/base"},
                   "c":{"$ref":"https://example.org/strict"},
                   "d":{"$ref":"https://example.org/strict"}}}
                """;
        try (Fixture f = compile(true, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertTrue(f.source.contains("_validateReference("), f.source);
            assertFalse(f.source.contains(".ROOT.isValid("), f.source);
            for (String json : new String[]{
                    "{\"a\":{\"children\":[{}]},\"b\":{}}",
                    "{\"c\":{\"id\":1,\"children\":[{\"id\":2}]},\"d\":{\"id\":3}}",
                    "{\"a\":{\"children\":[null]}}",
                    "{\"c\":{\"id\":1,\"children\":[{}]}}",
                    "{\"d\":{\"id\":1,\"children\":[{\"id\":false}]}}",
                    "{\"d\":{}}"}) {
                Object node = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(node);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, node), json);
            }
        }
    }

    @Test
    void repeatedReferencesKeepOneOfMultiplicityAndSmallScalarsInline() throws Exception {
        String scalar = """
                {"$defs":{"text":{"type":"string","minLength":2}},
                 "properties":{"a":{"$ref":"#/$defs/text"},"b":{"$ref":"#/$defs/text"}}}
                """;
        try (Fixture f = compile(false, schema(scalar) + "boolean valid(@Input String s);"
                + schema(scalar) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("_validateReference("), f.source);
            assertFalse(f.source.contains("_matchesSchema("), f.source);
            assertTrue(f.valid("{\"a\":\"ab\",\"b\":\"cd\"}"));
            assertFalse(f.valid("{\"a\":\"a\"}"));
        }
        String duplicate = """
                {"$defs":{"record":{"type":"object","required":["id"]}},
                 "oneOf":[{"$ref":"#/$defs/record"},{"$ref":"#/$defs/record"}]}
                """;
        try (Fixture f = compile(true, schema(duplicate) + "boolean valid(@Input String s);"
                + schema(duplicate) + "boolean node(Object value);")) {
            for (String json : new String[]{"{\"id\":1}", "{}", "null"}) {
                assertFalse(f.valid(json));
                assertFalse(f.<Boolean>call("node", Object.class,
                        org.sjf4j.schema.SchemaSupport.readJsonValue(json)));
            }
        }
    }

    @Test
    void coverageOnlyPatternsDoNotMaterializeNamedMembers() throws Exception {
        String schema = """
                {"$defs":{"extensions":{"patternProperties":{"^x-":true}}},
                 "$ref":"#/$defs/extensions",
                 "properties":{"records":{"type":"array","items":{"type":"object",
                   "required":["id"],"properties":{"id":{"type":"integer"}}}}},
                 "unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "void check(Reader reader);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.source.contains("parser.nextElement()"), f.source);
            for (String json : new String[]{"{\"records\":[{\"id\":1}],\"x-ext\":{\"any\":true}}",
                    "{\"x-ext\":[1,{}]}", "{\"records\":[{\"id\":false}]}",
                    "{\"records\":[{}]}", "{\"other\":0}", "null"}) {
                Object node = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(node);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, node), json);
            }
            ValidationException e = assertThrows(ValidationException.class,
                    () -> f.call("check", Reader.class, new StringReader("{\"records\":[{\"id\":false}]}")));
            assertEquals("/records/0/id", e.getResult().getLastError().getInstancePs().rootedPointerExpr());
        }
        // No local unmatched assertion means a successful pattern is not a
        // predicate at all, even for a Node validator.
        try (Fixture f = compile(false, schema("{\"patternProperties\":{\"^x-\":true},\"required\":[\"id\"]}")
                + "boolean valid(@Input String s);"
                + schema("{\"patternProperties\":{\"^x-\":true},\"required\":[\"id\"]}")
                + "boolean node(Object value);")) {
            assertFalse(f.source.contains("compileRegex("), f.source);
            assertTrue(f.valid("{\"id\":0,\"x-extension\":{}}"));
            assertFalse(f.valid("{\"x-extension\":0}"));
        }
    }

    @Test
    void coveragePatternsPreserveIndependentUnmatchedChecks() throws Exception {
        String schema = """
                {"allOf":[{"patternProperties":{"^x":true},"additionalProperties":false},
                           {"properties":{"x-id":{"type":"integer"},"bad":{"type":"integer"}}}]}
                """;
        try (Fixture f = compile(true, schema(schema) + "boolean valid(@Input String s);")) {
            assertTrue(f.valid("{\"x-id\":1,\"x-extra\":{}}"));
            assertFalse(f.valid("{\"x-id\":false}"));
            // A named property in another schema cannot bypass local coverage.
            assertFalse(f.valid("{\"bad\":1}"));
        }
        String additional = """
                {"properties":{"records":{"type":"array","items":{"type":"integer"}}},
                 "patternProperties":{"^x":true,"^y":true},
                 "additionalProperties":{"type":"object","required":["id"]}}
                """;
        try (Fixture f = compile(false, schema(additional) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"records\":[1,2],\"x\":null,\"extra\":{\"id\":true}}"));
            assertFalse(f.valid("{\"extra\":{}}"));
            assertFalse(f.valid("{\"records\":[false]}"));
        }
        String pattern = """
                {"patternProperties":{"^x":true,"x$":{"type":"array","items":{"type":"integer"}}},
                 "additionalProperties":false}
                """;
        try (Fixture f = compile(false, schema(pattern) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"x\":[1,2],\"xy\":{}}"));
            assertFalse(f.valid("{\"x\":[false]}"));
            assertFalse(f.valid("{\"other\":1}"));
        }
    }

    @Test
    void delegatesDynamicCoverageAtTheIndependentChildBoundary() throws Exception {
        String schema = """
                {"type":"array","items":{"anyOf":[
                  {"properties":{"a":{"type":"integer"}},"required":["a"]},
                  {"properties":{"b":{"type":"string"}},"required":["b"]}],
                  "unevaluatedProperties":false}}
                """;
        String method = schema(schema) + "boolean valid(@Input String s);";
        assertFalse(process(false, method).success);
        try (Fixture f = compile(true, method)) {
            assertTrue(f.source.contains("SUBPLAN_0"), f.source);
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextElement()"));
            assertTrue(f.valid("[{\"a\":1},{\"a\":2,\"b\":\"x\"},{\"b\":\"y\"}]"));
            assertFalse(f.valid("[{\"a\":1,\"b\":0}]"));
            assertFalse(f.valid("[{\"b\":\"x\"},{\"extra\":1}]"));
        }
        String throwingMethod = schema(schema) + "void check(Reader reader);";
        assertFalse(process(false, throwingMethod).success);
        try (Fixture f = compile(true, throwingMethod)) {
            assertTrue(f.source.contains("SUBPLAN_0"), f.source);
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextElement()"));
            int probe = f.source.indexOf(".isValid(");
            int diagnostic = f.source.indexOf("SchemaSupport.requireValid(");
            assertTrue(probe >= 0 && probe < diagnostic && diagnostic < f.source.indexOf("parser.endDocument()"), f.source);
            assertDoesNotThrow(() -> f.call("check", Reader.class, new StringReader("[{\"a\":1},{\"b\":\"ok\"}]")));
            // An invalid child is reported without parsing the malformed suffix.
            ValidationException e = assertThrows(ValidationException.class,
                    () -> f.call("check", Reader.class, new StringReader("[{\"b\":\"ok\"},{\"a\":1,\"bad/key~\":2},broken")));
            ValidationResult.Detail detail = e.getResult().getLastError();
            assertEquals("/1/bad~1key~0", detail.getInstancePs().rootedPointerExpr());
            assertEquals("/items/unevaluatedProperties", detail.getKeywordPs().rootedPointerExpr());
        }
    }

    @Test
    void dynamicReferencesKeepTheOriginalRuntimeScope() throws Exception {
        String schema = """
                {"$id":"https://example.org/tree","$dynamicAnchor":"node",
                 "type":"object","properties":{"children":{"type":"array","items":{"$dynamicRef":"#node"}}},
                 "anyOf":[{"properties":{"label":true}}],"unevaluatedProperties":false}
                """;
        try (Fixture f = compile(true, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "void check(Reader reader);")) {
            assertFalse(f.source.contains("SUBPLAN_"));
            assertTrue(f.valid("{\"children\":[{\"label\":1}]}"));
            assertFalse(f.valid("{\"children\":[{\"other\":1}]}"));
            assertThrows(ValidationException.class,
                    () -> f.call("check", Reader.class, new StringReader("{\"children\":[{\"other\":1}]}")));
        }
    }

    @Test
    void localCoveragePreservesCrossResourceDynamicScope() throws Exception {
        String schema = """
                {"$id":"https://example.org/root","type":"object",
                 "$defs":{
                   "outer":{"$dynamicAnchor":"target","const":"outer"},
                   "child":{"$id":"https://example.org/child","type":"object",
                     "$defs":{"inner":{"$dynamicAnchor":"target","const":"inner"}},
                     "properties":{"v":{"$dynamicRef":"#target"}},
                     "anyOf":[{"properties":{"a":true},"required":["a"]},
                              {"properties":{"b":true},"required":["b"]}],
                     "unevaluatedProperties":false}},
                 "properties":{"child":{"$ref":"https://example.org/child"},"sibling":{"type":"integer"}}}
                """;
        try (Fixture f = compile(true, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object node);"
                + schema(schema) + "void check(Reader reader);")) {
            assertTrue(f.source.contains("SCOPE_0"), f.source);
            assertTrue(f.source.indexOf("parser.readRaw(") > f.source.indexOf("parser.nextName()"), f.source);
            for (String json : new String[]{
                    "{\"child\":{\"v\":\"outer\",\"a\":1},\"sibling\":1}",
                    "{\"child\":{\"v\":\"inner\",\"a\":1},\"sibling\":1}",
                    "{\"child\":{\"v\":\"outer\",\"b\":1,\"extra\":1}}",
                    "{\"child\":{\"v\":\"outer\",\"b\":1},\"sibling\":false}"}) {
                Object node = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(node);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, node), json);
                if (expected) assertDoesNotThrow(() -> f.call("check", Reader.class, new StringReader(json)));
                else assertThrows(ValidationException.class,
                        () -> f.call("check", Reader.class, new StringReader(json)), json);
            }
            assertTrue(f.valid("{\"child\":{\"v\":\"outer\",\"a\":1}}"));
            assertFalse(f.valid("{\"child\":{\"v\":\"inner\",\"a\":1}}"));
        }
    }

    @Test
    void presenceApplicatorsReuseObjectTraversalInBothModes() throws Exception {
        String choice = """
                {"type":"object","properties":{"a":{"type":"integer"},"b":true,"c":true},
                 "anyOf":[{"required":["a"]},{"required":["b"]},{"required":["c"]}],
                 "oneOf":[{"required":["a"]},{"required":["b"]}],
                 "not":{"required":["a","c"]},
                 "if":{"required":["b"]},"then":{"required":["c"]},
                 "unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(choice) + "boolean valid(@Input String s);"
                + schema(choice) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("matchCount"), f.source);
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            for (String json : new String[]{"{\"a\":1}", "{\"b\":null,\"c\":0}",
                    "{}", "{\"a\":1,\"b\":2}", "{\"a\":1,\"c\":0}",
                    "{\"b\":null}", "{\"a\":1,\"extra\":0}", "{\"a\":\"x\"}", "[]", "null"}) {
                Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(choice).formulate().isValid(value);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
            }
        }
        // Required is vacuously true on scalars; both oneOf arms then match.
        String one = """
                {"oneOf":[{"required":["a"]},{"required":["b"]}]}
                """;
        try (Fixture f = compile(false, schema(one) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"a\":null}"));
            assertFalse(f.valid("{\"a\":1,\"b\":2}"));
            assertFalse(f.valid("[]"));
            assertFalse(f.valid("null"));
        }
        // Masks can span multiple words.
        String many = "{\"anyOf\":[" + IntStream.range(0, 70)
                .mapToObj(n -> "{\"required\":[\"p" + n + "\"]}").collect(Collectors.joining(",")) + "]}";
        try (Fixture f = compile(false, schema(many) + "boolean valid(@Input String s);")) {
            assertTrue(f.valid("{\"p69\":null}"));
            assertFalse(f.valid("{}"));
            assertTrue(f.valid("false"));
            assertFalse(f.source.contains("readRaw("), f.source);
        }
    }

    @Test
    void prunesImpossibleObjectApplicatorBranchesBeforeStreamingPlanning() throws Exception {
        for (String keyword : new String[]{"anyOf", "oneOf"}) {
            String choice = """
                    {"type":"object","properties":{"blocked":false},
                     "$defs":{"dead":{"required":["blocked"],"properties":{"discardedMarker":{"type":"object"}}}},
                     "%s":[{"$ref":"#/$defs/dead"},
                           {"required":["payload"],"properties":{"payload":{"type":"object","required":["id"]}}}]}
                    """.formatted(keyword);
            try (Fixture f = compile(false, schema(choice) + "boolean valid(@Input String s);"
                    + schema(choice) + "boolean node(Object value);")) {
                assertFalse(f.source.contains("readRaw("), f.source);
                assertFalse(f.source.contains("discardedMarker"), f.source);
                assertObjectChoiceMatchesRuntime(f, choice, "{\"payload\":{\"id\":null}}",
                        "{\"payload\":{}}", "{\"payload\":{\"id\":1},\"blocked\":null}",
                        "{}", "null", "[]");
            }
        }
    }

    @Test
    void keepsOverlappingSurvivorsAndNonObjectCandidates() throws Exception {
        String choice = """
                {"type":"object","required":["a"],"properties":{"a":true,"b":true},
                 "additionalProperties":false,
                 "oneOf":[
                   {"required":["a"],"properties":{"a":{"type":"integer"}}},
                   {"required":["a"],"properties":{"a":{"minimum":1}}},
                   {"required":["discardedName"]},
                   {"properties":{"a":false}}]}
                """;
        try (Fixture f = compile(false, schema(choice) + "boolean valid(@Input String s);"
                + schema(choice) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("discardedName"), f.source);
            assertObjectChoiceMatchesRuntime(f, choice, "{\"a\":0}", "{\"a\":1}",
                    "{\"a\":1.5}", "{\"a\":null}", "{\"a\":1,\"discardedName\":0}", "{}", "null");
        }
        // The conflicting property constraints do not forbid successful
        // scalar candidates when neither schema requires an object.
        String nonObject = """
                {"properties":{"a":false},"anyOf":[{"required":["a"]},{"required":["b"]}]}
                """;
        try (Fixture f = compile(false, schema(nonObject) + "boolean valid(@Input String s);"
                + schema(nonObject) + "boolean node(Object value);")) {
            assertObjectChoiceMatchesRuntime(f, nonObject, "{\"a\":null}", "{\"b\":null}", "{}", "null", "[]");
        }
    }

    @Test
    void mutuallyExclusiveObjectBranchesShortCircuitOneOf() throws Exception {
        String choice = """
                {"oneOf":[
                  {"type":"object","required":["a"],"properties":{"a":{"type":"object","required":["id"]}},
                   "additionalProperties":false},
                  {"type":"object","required":["b"],"properties":{"b":{"type":"object","required":["id"]}},
                   "additionalProperties":false}]}
                """;
        try (Fixture f = compile(true, schema(choice) + "boolean valid(@Input String s);"
                + schema(choice) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("matchCount"), f.source);
            assertObjectChoiceMatchesRuntime(f, choice, "{\"a\":{\"id\":1}}", "{\"b\":{\"id\":null}}",
                    "{\"a\":{}}", "{\"a\":{\"id\":1},\"b\":{\"id\":1}}", "{}", "null", "[]");
        }
        // Without an explicit object constraint both branches accept scalars.
        // With an overlapping pattern the closed scope cannot exclude b.
        for (String overlapping : new String[]{
                choice.replace("\"type\":\"object\",\"required\"", "\"required\""),
                choice.replace("\"additionalProperties\":false",
                        "\"patternProperties\":{\"^[ab]$\":true},\"additionalProperties\":false")}) {
            try (Fixture f = compile(true, schema(overlapping) + "boolean valid(@Input String s);"
                    + schema(overlapping) + "boolean node(Object value);")) {
                assertTrue(f.source.contains("matchCount"), f.source);
                assertObjectChoiceMatchesRuntime(f, overlapping, "{\"a\":{\"id\":1}}",
                        "{\"a\":{\"id\":1},\"b\":{\"id\":1}}", "{}", "null", "[]");
            }
        }
    }

    private static void assertObjectChoiceMatchesRuntime(Fixture f, String schema, String... instances)
            throws Exception {
        org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        for (String json : instances) {
            Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
            boolean expected = runtime.isValid(value);
            assertEquals(expected, f.valid(json), json);
            assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
        }
    }

    @Test
    void nameDrivenDependenciesSharePresenceStateWithOrdinaryProperties() throws Exception {
        String schema = """
                {"type":"object","properties":{
                    "name":{"type":"string"},"identifier":true,"url":true,"other":true},
                 "required":["name"],
                 "dependentSchemas":{"identifier":{"not":{"required":["url"]}},
                    "other":{"dependentRequired":{"identifier":["name"]}}},
                 "unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            for (String json : new String[]{"{\"name\":\"MIT\",\"identifier\":null}",
                    "{\"url\":null,\"name\":\"MIT\"}", "{\"name\":\"MIT\",\"url\":null,\"identifier\":null}",
                    "{\"identifier\":\"MIT\",\"name\":\"MIT\",\"other\":{}}",
                    "{\"name\":false}", "{\"name\":\"MIT\",\"unknown\":0}", "null"}) {
                Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(value);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
            }
        }
        String nested = """
                {"anyOf":[{"dependentSchemas":{"a":{"not":{"required":["b"]}}}},
                           {"required":["c"]}]}
                """;
        try (Fixture f = compile(false, schema(nested) + "boolean valid(@Input String s);"
                + schema(nested) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.valid("{\"a\":null,\"b\":null}"));
            assertTrue(f.valid("{\"a\":null,\"b\":null,\"c\":null}"));
            assertTrue(f.valid("null"));
            assertFalse(f.<Boolean>call("node", Object.class,
                    org.sjf4j.schema.SchemaSupport.readJsonValue("{\"a\":null,\"b\":null}")));
        }
    }

    @Test
    void forbiddenNamesInConditionsHaveNeutralSuccessfulCoverage() throws Exception {
        String schema = """
                {"$defs":{"extension":{"patternProperties":{"^x-":true}}},
                 "properties":{"default":true,"never":true},
                 "patternProperties":{"^[1-5][0-9]{2}$":true},
                 "$ref":"#/$defs/extension",
                 "if":{"patternProperties":{"^[1-5][0-9]{2}$":false},"properties":{"never":false}},
                 "then":{"required":["default"]},"unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            assertTrue(f.source.contains("patternPresent"), f.source);
            for (String json : new String[]{"{}", "{\"default\":null}", "{\"200\":{}}",
                    "{\"never\":null}", "{\"x-extra\":true}", "{\"default\":null,\"x-extra\":{}}",
                    "{\"200\":{},\"invalid\":0}", "{\"x-extra\":{},\"204\":null}", "null", "[]"}) {
                Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(value);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
            }
        }
        // Conditions requiring structural child assertions are still not scalar predicates.
        String valueDriven = """
                {"if":{"properties":{"a":{"const":{"nested":1}}}},"then":{"required":["b"]}}
                """;
        assertFalse(process(false, schema(valueDriven) + "boolean valid(@Input String s);").success);
        // A condition with successful coverage of real members is not neutral.
        String covered = """
                {"if":{"patternProperties":{"^x":true}},"then":{"required":["b"]},
                 "unevaluatedProperties":false}
                """;
        assertFalse(process(false, schema(covered) + "boolean valid(@Input String s);").success);
    }

    @Test
    void scalarConditionsShareMemberReadsAndLocalCoverage() throws Exception {
        String schema = """
                {"$defs":{"extension":{"patternProperties":{"^x-":true}}},
                 "$ref":"#/$defs/extension",
                 "properties":{"kind":{"enum":["x","y",null]},"x":true,"y":true,"n":true},
                 "if":{"properties":{"kind":{"const":"x"}},"required":["kind"]},
                 "then":{"properties":{"x":{"type":"integer","minimum":2}},"required":["x"]},
                 "else":{"properties":{"y":{"enum":[null,false,1]}},"required":["y"]},
                 "dependentSchemas":{"n":{"properties":{"n":{"type":"number","maximum":10}}}},
                 "unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            assertTrue(f.source.contains("memberValid"), f.source);
            org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
            for (String json : new String[]{"{\"kind\":\"x\",\"x\":2}", "{\"x\":2.0,\"kind\":\"x\"}",
                    "{\"x\":2.000000000000000001,\"kind\":\"x\"}", "{\"kind\":\"x\",\"x\":[2]}",
                    "{\"kind\":\"x\",\"x\":2,\"y\":{\"nested\":0}}", "{\"kind\":\"y\",\"y\":false}",
                    "{\"kind\":null,\"y\":null}", "{\"y\":1}", "{\"y\":1,\"n\":11}", "{\"y\":1,\"n\":10}",
                    "{\"y\":1,\"x-extension\":[1]}", "{\"y\":1,\"unknown\":0}", "{}", "null", "[]"}) {
                Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = runtime.isValid(value);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
            }
        }
        String optional = """
                {"if":{"properties":{"a":{"const":1}}},"then":{"required":["b"]}}
                """;
        try (Fixture f = compile(false, schema(optional) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.valid("{}"));
            assertFalse(f.valid("{\"a\":1}"));
            assertTrue(f.valid("{\"b\":null,\"a\":1.0}"));
            assertTrue(f.valid("{\"a\":{}}"));
            assertTrue(f.valid("{\"a\":null}"));
            // Conditional observations retain the last occurrence, as did the
            // previous materialized predicate.
            assertTrue(f.valid("{\"a\":1,\"a\":2}"));
            assertFalse(f.valid("{\"a\":2,\"a\":1}"));
        }
        String shape = """
                {"if":{"properties":{"a":{"type":"array"}},"required":["a"]},
                 "then":{"properties":{"b":{"type":"object"}},"required":["b"]}}
                """;
        try (Fixture f = compile(false, schema(shape) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"b\":{\"deep\":[1,2]},\"a\":[{},null]}"));
            assertFalse(f.valid("{\"a\":[],\"b\":[]}"));
        }
        String ordinary = """
                {"properties":{"a":{"items":{"type":"integer"}}},
                 "if":{"properties":{"a":{"type":"array"}}},"then":{"required":["b"]}}
                """;
        try (Fixture f = compile(false, schema(ordinary) + "boolean valid(@Input String s);"
                + schema(ordinary) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, ordinary, "{\"a\":[1,2],\"b\":null}",
                    "{\"a\":[false],\"b\":null}", "{\"a\":[]}", "{\"a\":null}", "{}");
        }
        String competing = """
                {"patternProperties":{"^a":{"type":"integer"}},
                 "if":{"properties":{"a":{"const":1}}},"then":{"required":["b"]}}
                """;
        try (Fixture f = compile(false, schema(competing) + "boolean valid(@Input String s);"
                + schema(competing) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, competing, "{}", "{\"a\":1}", "{\"a\":2}",
                    "{\"a\":1,\"b\":null}", "{\"ax\":false,\"b\":null}", "{\"a\":1,\"ax\":2,\"b\":null}");
        }
        assertFalse(process(false, schema(optional) + "void check(Reader reader);").success);
    }

    @Test
    void branchSelectorsPreserveIndependentCoverageAndLastValues() throws Exception {
        String schema = """
                {"oneOf":[
                  {"type":"object","required":["ax"],"properties":{"ax":{"type":"integer"}},
                   "patternProperties":{"^a":{"minimum":2},"x$":{"maximum":4}},
                   "additionalProperties":{"type":"boolean"}},
                  {"type":"object","required":["ax"],"patternProperties":{"^a":{"type":"integer"}},
                   "additionalProperties":false}]}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "{\"ax\":3}", "{\"ax\":1}", "{\"ax\":5}",
                    "{\"ax\":3,\"extra\":true}", "{\"ax\":3,\"extra\":null}",
                    "{\"ax\":3,\"x\":2}", "{\"ax\":3,\"a2\":2}", "{\"ax\":false}", "{}", "null", "[]");
            // Both named and unknown matched names can replace earlier failures.
            assertTrue(f.valid("{\"ax\":1,\"ax\":3,\"extra\":false}"));
            assertFalse(f.valid("{\"ax\":3,\"ax\":1,\"extra\":false}"));
            assertTrue(f.valid("{\"ax\":3,\"extra\":null,\"extra\":false}"));
            assertFalse(f.valid("{\"ax\":3,\"extra\":false,\"extra\":null}"));
        }
    }

    @Test
    void intersectingOrdinarySelectorScopesShareProjection() throws Exception {
        String schema = """
                {"allOf":[
                  {"properties":{"a":{"type":"integer"}},"patternProperties":{"^x":{"type":"integer"}},
                   "additionalProperties":{"type":"boolean"}},
                  {"patternProperties":{"^x":{"minimum":2},"z$":{"type":"number"}},
                   "properties":{"a":true},"additionalProperties":{"type":"boolean"}}]}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "{}", "{\"a\":2,\"xz\":3,\"other\":false}",
                    "{\"a\":false}", "{\"xz\":1}", "{\"z\":2}", "{\"other\":true}",
                    "{\"other\":null}", "{\"xz\":2.5}", "null");
            // Ordinary assertions retain fail-fast per-occurrence semantics.
            assertFalse(f.valid("{\"xz\":1,\"xz\":3}"));
        }
    }

    @Test
    void nestedStructuralSelectorsShareOneMemberProjection() throws Exception {
        String schema = """
                {"if":{"required":["mode"]},
                 "then":{"patternProperties":{"^x":{"type":"array","items":{
                   "type":"object","patternProperties":{"^n":{"type":"integer"}},"additionalProperties":false}}},
                   "additionalProperties":true},
                 "else":{"patternProperties":{"x$":{"type":"array","contains":{"type":"object","required":["n"]}}},
                   "additionalProperties":{"type":"boolean"}}}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertObjectChoiceMatchesRuntime(f, schema, "{\"mode\":true,\"xx\":[{\"n\":1}]}",
                    "{\"xx\":[{\"n\":false}],\"mode\":true}", "{\"xx\":[{\"n\":false}]}",
                    "{\"xx\":[{\"other\":1}]}", "{\"xx\":[{\"other\":1}],\"mode\":true}",
                    "{\"xx\":[null],\"tail\":true}", "{\"tail\":false}", "{\"tail\":null}", "{}", "null");
        }
        String deferred = """
                {"if":{"required":["mode"]},"then":{"patternProperties":{"^x":{"pattern":"^ok$"}}}}
                """;
        assertFalse(process(false, schema(deferred) + "boolean valid(@Input String s);").success);
        try (Fixture f = compile(true, schema(deferred) + "boolean valid(@Input String s);")) {
            assertTrue(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{\"x\":\"bad\"}"));
            assertFalse(f.valid("{\"mode\":null,\"x\":\"bad\"}"));
        }
    }

    @Test
    void staticObjectCoverageRequiresEqualSuccessfulPaths() throws Exception {
        String equal = """
                {"properties":{"kind":true},
                 "anyOf":[{"properties":{"a":{"type":"string"}}},{"properties":{"a":{"type":"integer"}}}],
                 "if":{"properties":{"kind":{"const":"x"}}},
                 "then":{"properties":{"b":true}},
                 "else":{"properties":{"b":true,"kind":true}},
                 "dependentSchemas":{"a":{"required":["b"]}},
                 "unevaluatedProperties":false}
                """;
        // Equal successful coverage is statically projected in both modes.
        try (Fixture f = compile(false, schema(equal) + "boolean valid(@Input String s);"
                + schema(equal) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            for (String json : new String[]{"{}", "{\"a\":1,\"b\":null}", "{\"kind\":\"x\",\"b\":false}",
                    "{\"a\":true,\"b\":1}", "{\"a\":1}", "{\"extra\":1}"}) {
                Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = org.sjf4j.schema.JsonSchema.fromJson(equal).formulate().isValid(value);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
            }
        }
        String unequal = """
                {"if":{"properties":{"a":true}},"then":{"patternProperties":{"^b":true}},
                 "else":{"properties":{"b":true}},"unevaluatedProperties":false}
                """;
        assertFalse(process(false, schema(unequal) + "boolean node(Object value);").success);
    }

    @Test
    void conditionalNamedCoverageUsesTheSelectedPathsOnly() throws Exception {
        String schema = """
                {"properties":{"kind":true,"trigger":true},
                 "patternProperties":{"^x-":true},
                 "allOf":[{"if":{"properties":{"kind":{"const":"x"}},"required":["kind"]},
                           "then":{"properties":{"n":{"type":"integer"},"x-extra":true}},
                           "else":{"properties":{"other":true}}},
                          {"dependentSchemas":{"trigger":{"properties":{"n":true},
                             "if":{"properties":{"kind":{"const":"y"}},"required":["kind"]},
                             "then":{"properties":{"nested":true}}}}}],
                 "unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);"
                + schema(schema) + "boolean node(Object value);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertFalse(f.source.contains("SchemaPlan"), f.source);
            org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
            for (String json : new String[]{"{}", "{\"kind\":\"x\",\"n\":1}", "{\"n\":1,\"kind\":\"x\"}",
                    "{\"kind\":\"x\",\"n\":false}", "{\"kind\":\"y\",\"n\":1}",
                    "{\"n\":1,\"trigger\":null,\"kind\":\"y\"}",
                    "{\"trigger\":null,\"kind\":\"x\",\"n\":false}",
                    "{\"kind\":\"y\",\"nested\":1,\"trigger\":null}",
                    "{\"kind\":\"x\",\"nested\":1,\"trigger\":null}",
                    "{\"kind\":\"y\",\"nested\":1}", "{\"kind\":\"x\",\"other\":1}",
                    "{\"kind\":\"y\",\"other\":1}", "{\"x-extra\":1}", "{\"unknown\":1}", "null", "[]"}) {
                Object value = org.sjf4j.schema.SchemaSupport.readJsonValue(json);
                boolean expected = runtime.isValid(value);
                assertEquals(expected, f.valid(json), json);
                assertEquals(expected, f.<Boolean>call("node", Object.class, value), json);
            }
        }
        String conditionOnly = """
                {"if":{"properties":{"a":{"const":1}}},"unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(conditionOnly) + "boolean valid(@Input String s);")) {
            assertFalse(f.source.contains("readRaw("), f.source);
            assertTrue(f.valid("{}"));
            assertTrue(f.valid("{\"a\":1}"));
            assertFalse(f.valid("{\"a\":2}"));
        }
        String legacy = """
                {"$schema":"https://json-schema.org/draft/2019-09/schema",
                 "properties":{"a":true},"dependencies":{"a":{"properties":{"b":true}}},
                 "unevaluatedProperties":false}
                """;
        try (Fixture f = compile(false, schema(legacy) + "boolean valid(@Input String s);")) {
            assertTrue(f.valid("{\"a\":null,\"b\":2}"));
            assertFalse(f.valid("{\"b\":2}"));
        }
        // Non-false unevaluated assertions still need to evaluate the selected
        // uncovered value, and throwing diagnostics retain their old boundary.
        assertFalse(process(false, schema(schema.replace("\"unevaluatedProperties\":false",
                "\"unevaluatedProperties\":{\"type\":\"string\"}")) + "boolean valid(@Input String s);").success);
        assertFalse(process(false, schema(schema) + "void check(Reader reader);").success);
    }

    @Test
    void patternedMembersDispatchNamedPropertiesOnce() throws Exception {
        String schema = """
                {"properties":{"alpha":{"type":"integer"},"beta":{"type":"string"}},
                 "patternProperties":{"^x":{"type":"boolean"},"z$":{"type":"number"}},
                 "additionalProperties":false}
                """;
        try (Fixture f = compile(false, schema(schema) + "boolean valid(@Input String s);")) {
            assertTrue(f.source.contains("switch (name"), f.source);
            assertTrue(f.source.contains("case \"alpha\""), f.source);
            assertFalse(f.source.contains(".equals(\"alpha\")"), f.source);
            assertTrue(f.valid("{\"alpha\":1,\"beta\":\"ok\",\"xray\":true,\"wz\":3}"));
            assertFalse(f.valid("{\"alpha\":\"bad\"}"));
            assertFalse(f.valid("{\"unknown\":1}"));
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
