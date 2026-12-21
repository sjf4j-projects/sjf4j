package org.sjf4j.compiler.codegen;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.exception.BindingException;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaPlan;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModelCompilerTest {
    private static final String SCHEMA = "{\"type\":\"object\",\"additionalProperties\":false,"
            + "\"required\":[\"name\",\"count\",\"items\",\"open\"],\"properties\":{"
            + "\"name\":{\"type\":\"string\",\"format\":\"email\"},"
            + "\"count\":{\"type\":\"integer\",\"minimum\":9007199254740993},"
            + "\"optional\":{\"type\":\"string\"},"
            + "\"items\":{\"type\":\"array\",\"items\":{\"type\":\"boolean\"}},"
            + "\"open\":{\"type\":\"object\",\"required\":[\"nullable\"],\"properties\":{"
            + "\"label\":{\"type\":\"string\"},\"nullable\":{\"type\":[\"string\",\"null\"]}}}}}";

    private static final String VALID = "{\"name\":\"a@example.com\",\"count\":9007199254740993.0,"
            + "\"items\":[true,false],\"open\":{\"label\":\"ok\",\"nullable\":null,\"extra\":42}}";

    @Test
    void rejectsInexactBindersDuringPreparationAndInstantiation() {
        Binder<?, ?> inexact = new SimpleJsonBinder(NodeConfig.DEFAULT);
        Binder<?, ?> exact = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        assertThrows(IllegalArgumentException.class, () -> ModelCompiler.compile(SCHEMA, inexact));
        ModelCompiler.Compilation unit = ModelCompiler.prepare(SCHEMA, "",
                SchemaDialect.DRAFT_2020_12, exact, "org.sjf4j.compiler.model.generated");
        ClassLoader loader = JavaSourceCompiler.compile(unit.sources, unit.resources);
        assertThrows(IllegalArgumentException.class, () -> unit.instantiate(loader, inexact));
    }

    @Test
    void projectedReaderCreatesTheModelWithoutCoercion() throws Exception {
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        ModelEmitter emitter = new ModelEmitter(pkg, sources);
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(SCHEMA).formulate()),
                emitter, pkg, sources);
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser(VALID)) {
            parser.beginDocument();
            Object value = read.invoke(null, parser);
            parser.endDocument();
            Class<?> type = loader.loadClass(root);
            assertEquals(type, value.getClass());
            assertFalse(value instanceof JsonObject);
            assertEquals("a@example.com", type.getField("p0").get(value));
            assertNull(type.getField("p2").get(value));
            assertEquals(java.util.Arrays.asList(true, false), type.getField("p3").get(value));
            JsonObject open = (JsonObject) type.getField("p4").get(value);
            assertEquals("ok", open.getClass().getField("p0").get(open));
            assertTrue(open.containsKey("nullable"));
            assertNull(open.getNode("nullable"));
            assertFalse(open.containsKey("extra"));
        }
    }

    @Test
    void matchesRawValidationAcrossTypesPresencePrecisionAndDuplicateKeys() {
        SchemaPlan raw = JsonSchema.fromJson(SCHEMA).formulate();
        String[] examples = {
                VALID,
                VALID.replace("\"name\":\"a@example.com\"", "\"name\":123"),
                VALID.replace("\"name\":\"a@example.com\"", "\"name\":null"),
                VALID.replace("\"name\":\"a@example.com\",", ""),
                VALID.replace("\"name\":\"a@example.com\"", "\"name\":\"bad\""),
                VALID.replace("9007199254740993.0", "\"9007199254740993.0\""),
                VALID.replace("9007199254740993.0", "9007199254740992.999"),
                VALID.replace("9007199254740993.0", "9007199254740993.1"),
                VALID.replace("[true,false]", "[\"true\"]"),
                VALID.replace("[true,false]", "[null]"),
                VALID.replace("[true,false]", "false"),
                VALID.replace("\"nullable\":null,", ""),
                VALID.replace("\"nullable\":null", "\"nullable\":2"),
                VALID.replace("\"nullable\":null", "\"nullable\":\"ok\""),
                VALID.replace("\"label\":\"ok\"", "\"label\":null"),
                VALID.replace("\"label\":\"ok\"", "\"label\":123"),
                VALID.replace("\"name\":", "\"unknown\":1,\"name\":"),
                VALID.replace("\"name\":", "\"optional\":null,\"name\":"),
                VALID.replace("\"name\":", "\"name\":123,\"name\":"),
                VALID.replace("\"name\":", "\"name\":null,\"name\":"),
                VALID.replace("\"name\":\"a@example.com\"", "\"name\":\"a@example.com\",\"name\":123"),
                "null", "[]", "true"
        };
        for (Binder<?, ?> binder : new Binder<?, ?>[]{new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS),
                new Jackson2Binder(NodeConfig.EXACT_NUMBERS)}) {
            DynamicStreamingValidator validator = ModelCompiler.compile(SCHEMA, binder);
            for (String json : examples) {
                Object node = binder.readNode(json, Object.class);
                for (boolean strict : new boolean[]{false, true}) {
                    boolean expected = raw.isValid(node, strict);
                    assertEquals(expected, validator.isValid(json, strict), json);
                    assertEquals(expected, validator.isValid(json.getBytes(StandardCharsets.UTF_8), strict), json);
                }
            }
            assertTrue(validator.isValid(new StringReader(VALID)));
            assertTrue(validator.isValid(new ByteArrayInputStream(VALID.getBytes(StandardCharsets.UTF_8))));
            assertThrows(BindingException.class, () -> validator.isValid(VALID + " false"));
        }
    }

    @Test
    void projectsNullableObjectRootsWithoutConflatingNullAndMissing() throws Exception {
        String schema = "{\"type\":[\"object\",\"null\"],\"required\":[\"name\"],"
                + "\"properties\":{\"name\":{\"type\":\"string\"},\"nullable\":{\"type\":[\"string\",\"null\"]}}}";
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                new ModelEmitter(pkg, sources), pkg, sources);
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser("null")) {
            parser.beginDocument();
            assertNull(read.invoke(null, parser));
            parser.endDocument();
        }
        try (StreamingParser parser = binder.createParser("{\"name\":\"ok\",\"nullable\":null,\"extra\":null}")) {
            parser.beginDocument();
            JsonObject value = (JsonObject) read.invoke(null, parser);
            parser.endDocument();
            assertEquals("ok", value.getClass().getField("p0").get(value));
            assertTrue(value.containsKey("nullable"));
            assertFalse(value.containsKey("extra"));
        }
        assertTrue(JsonObject.class.isAssignableFrom(loader.loadClass(root)));
        for (String inputSchema : new String[]{schema,
                schema.substring(0, schema.length() - 1) + ",\"additionalProperties\":false}",
                schema.substring(0, schema.length() - 1) + ",\"not\":{\"type\":\"null\"}}"}) {
            assertEquivalent(inputSchema, "null", "{}", "{\"name\":\"ok\"}", "{\"name\":null}",
                    "{\"name\":\"ok\",\"nullable\":null,\"extra\":null}", "[]", "true");
        }
        assertEquivalent("{\"type\":[\"object\",\"null\"],\"additionalProperties\":false,"
                        + "\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"}}}",
                "null", "{}", "{\"name\":\"ok\"}", "{\"name\":null}", "{\"name\":\"ok\",\"extra\":1}");
        assertEquivalent("{\"type\":[\"object\",\"null\"],\"required\":[\"name\"],\"properties\":{"
                        + "\"name\":{\"type\":\"string\"},\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}}}",
                "null", "{\"name\":\"root\",\"children\":[null,{\"name\":\"child\"}]}",
                "{\"name\":\"root\",\"children\":[{}]}");
    }

    @Test
    void projectsNullableScalarsAndListsAtEveryDepth() {
        assertEquivalent("{\"type\":[\"string\",\"null\"],\"minLength\":2}", "null", "\"ok\"", "\"x\"", "1");
        assertEquivalent("{\"type\":[\"boolean\",\"null\"]}", "null", "true", "false", "\"true\"");
        assertEquivalent("{\"type\":[\"integer\",\"null\"],\"minimum\":2}", "null", "2.0", "1", "2.5");
        assertEquivalent("{\"type\":[\"array\",\"null\"],\"items\":{\"type\":[\"array\",\"null\"],"
                        + "\"items\":{\"type\":[\"number\",\"null\"]}}}",
                "null", "[]", "[null,[null,2.5]]", "[[\"2\"]]", "[true]");
        assertEquivalent("{\"type\":[\"array\",\"null\"]}", "null", "[null,{},1]", "{}");
        assertEquivalent("{\"type\":\"array\",\"uniqueItems\":true,\"items\":{\"type\":[\"string\",\"null\"]}}",
                "[null,\"x\"]", "[null,null]", "[\"x\",\"x\"]", "[1]");
    }

    @Test
    void readsNullableRecursiveItemsAsTheSameModelWithoutReplay() throws Exception {
        String schema = "{\"type\":[\"object\",\"null\"],\"additionalProperties\":false,"
                + "\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"},"
                + "\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}}}";
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                new ModelEmitter(pkg, sources), pkg, sources);
        assertEquals(2, sources.size());
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Class<?> model = loader.loadClass(root);
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        String valid = "{\"name\":\"root\",\"children\":[null,{\"name\":\"child\"}]}";
        for (Binder<?, ?> binder : new Binder<?, ?>[]{new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS),
                new Jackson2Binder(NodeConfig.EXACT_NUMBERS)}) {
            try (StreamingParser parser = binder.createParser(valid)) {
                parser.beginDocument();
                Object parsed = read.invoke(null, parser);
                parser.endDocument();
                java.util.List<?> children = (java.util.List<?>) model.getField("p1").get(parsed);
                assertNull(children.get(0));
                assertSame(model, children.get(1).getClass());
            }
        }
        assertEquivalent(schema, valid, "null", "{\"name\":\"root\",\"children\":[{}]}",
                "{\"name\":\"root\",\"children\":null}", "{\"name\":null}");
    }

    @Test
    void heterogeneousDeclaredMembersStayInTheJojoNamespace() throws Exception {
        String schema = "{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"mixed\"],"
                + "\"properties\":{\"mixed\":{\"type\":[\"string\",\"integer\"]},\"known\":{\"type\":\"string\"}}}";
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                new ModelEmitter(pkg, sources), pkg, sources);
        assertFalse(sources.get(root).contains("java.lang.Object"));
        assertFalse(sources.get(root).contains("Optional"));
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser("{\"mixed\":null,\"known\":\"ok\"}")) {
            parser.beginDocument();
            JsonObject value = (JsonObject) read.invoke(null, parser);
            parser.endDocument();
            assertEquals("ok", value.getClass().getField("p0").get(value));
            assertTrue(value.containsKey("mixed"));
            assertNull(value.getNode("mixed"));
        }
        assertEquivalent(schema, "{}", "{\"mixed\":null}", "{\"mixed\":\"x\"}", "{\"mixed\":1}",
                "{\"mixed\":1.5}", "{\"mixed\":true}", "{\"mixed\":1,\"extra\":1}");
    }

    @Test
    void supportsScalarAndListRootsWithoutCoercingValues() {
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        DynamicStreamingValidator scalar = ModelCompiler.compile("{\"type\":\"string\"}", binder);
        assertTrue(scalar.isValid("\"123\""));
        assertFalse(scalar.isValid("123"));
        DynamicStreamingValidator list = ModelCompiler.compile("{\"type\":\"array\","
                + "\"items\":{\"type\":\"number\"}}", binder);
        assertTrue(list.isValid("[1,2.5]"));
        assertFalse(list.isValid("[1,\"2.5\"]"));
        assertFalse(list.isValid("[null]"));
    }

    @Test
    void keepsContainerEqualityAndCrossApplicatorInputsRaw() {
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        String object = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"a\":{\"type\":\"string\"}}}";
        String equality = object.substring(0, object.length() - 1) + ",\"const\":{}}";
        DynamicStreamingValidator constant = ModelCompiler.compile(equality, binder);
        assertTrue(constant.isValid("{}"));
        assertFalse(constant.isValid("{\"a\":\"x\"}"));
        DynamicStreamingValidator unique = ModelCompiler.compile("{\"type\":\"array\",\"uniqueItems\":true,"
                + "\"items\":" + object + "}", binder);
        assertTrue(unique.isValid("[{}, {\"a\":\"x\"}]"));
        assertFalse(unique.isValid("[{}, {}]"));
        DynamicStreamingValidator contains = ModelCompiler.compile("{\"type\":\"array\",\"contains\":{\"const\":{}},"
                + "\"items\":" + object + "}", binder);
        assertTrue(contains.isValid("[{}]"));
        assertFalse(contains.isValid("[{\"a\":\"x\"}]"));
    }

    @Test
    void validatesRecursiveTreeWithExactTypedChildren() throws Exception {
        String schema = "{\"$ref\":\"#/$defs/node\",\"$defs\":{\"node\":{\"type\":\"object\","
                + "\"additionalProperties\":false,\"required\":[\"name\"],"
                + "\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":1},"
                + "\"next\":{\"$ref\":\"#/$defs/node\"},"
                + "\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#/$defs/node\"}}}}}}";
        String valid = "{\"name\":\"root\",\"next\":{\"name\":\"next\"},\"children\":[{\"name\":\"leaf\"}]}";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        SchemaPlan raw = JsonSchema.fromJson(schema).formulate();
        DynamicStreamingValidator validator = ModelCompiler.compile(schema, binder);
        for (String json : new String[]{valid, "{\"name\":\"root\"}", "{}",
                "{\"name\":\"root\",\"next\":null}", "{\"name\":\"root\",\"next\":{}}",
                "{\"name\":\"root\",\"children\":[{\"name\":\"\"}]}",
                "{\"name\":\"root\",\"children\":[{\"name\":\"leaf\",\"extra\":true}]}"}) {
            assertEquals(raw.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
        }

        // Exercise the reader independently so successful validation cannot
        // conceal an accidental projection fallback.
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(raw),
                new ModelEmitter(pkg, sources), pkg, sources);
        assertEquals(2, sources.size()); // one recursive model and one reader
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Class<?> model = loader.loadClass(root);
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        try (StreamingParser parser = binder.createParser(valid)) {
            parser.beginDocument();
            Object parsed = read.invoke(null, parser);
            parser.endDocument();
            assertSame(model, model.getField("p1").get(parsed).getClass());
            assertSame(model, ((java.util.List<?>) model.getField("p2").get(parsed)).get(0).getClass());
        }
    }

    @Test
    void validatesListObjectRecursionAndAnonymousArrayRecursion() {
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        String listSchema = "{\"type\":\"array\",\"items\":{\"type\":\"object\","
                + "\"required\":[\"name\"],\"additionalProperties\":false,"
                + "\"properties\":{\"name\":{\"type\":\"string\"},\"children\":{\"$ref\":\"#\"}}}}";
        DynamicStreamingValidator list = ModelCompiler.compile(listSchema, binder);
        assertTrue(list.isValid("[{\"name\":\"root\",\"children\":[{\"name\":\"leaf\"}]}]"));
        assertFalse(list.isValid("[{\"name\":\"root\",\"children\":[{}]}]"));
        DynamicStreamingValidator anonymous = ModelCompiler.compile("{\"type\":\"array\",\"items\":{\"$ref\":\"#\"}}", binder);
        assertTrue(anonymous.isValid("[[],[[]]]"));
        assertFalse(anonymous.isValid("[[1]]"));
    }

    @Test
    void validatesMutuallyRecursivePojoAndJojo() {
        String schema = "{\"$ref\":\"#/$defs/a\",\"$defs\":{"
                + "\"a\":{\"type\":\"object\",\"required\":[\"id\"],\"additionalProperties\":false,"
                + "\"properties\":{\"id\":{\"type\":\"string\"},\"b\":{\"$ref\":\"#/$defs/b\"}}},"
                + "\"b\":{\"type\":\"object\",\"properties\":{\"a\":{\"$ref\":\"#/$defs/a\"}}}}}";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        DynamicStreamingValidator validator = ModelCompiler.compile(schema, binder);
        assertTrue(validator.isValid("{\"id\":\"root\",\"b\":{\"extra\":null,\"a\":{\"id\":\"child\"}}}"));
        assertFalse(validator.isValid("{\"id\":\"root\",\"b\":{\"a\":{}}}"));
        assertFalse(validator.isValid("{\"id\":\"root\",\"b\":{\"a\":{\"id\":2}}}"));
    }

    @Test
    void validatesMergedAllOfAndStaticReferenceSiblingModels() {
        String schema = "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"$defs\":{\"base\":{\"type\":\"object\",\"required\":[\"name\"],"
                + "\"properties\":{\"name\":{\"type\":\"string\"}}}},"
                + "\"$ref\":\"#/$defs/base\",\"allOf\":[{\"properties\":{\"name\":{\"minLength\":2},"
                + "\"count\":{\"type\":\"integer\"}}},{\"required\":[\"count\"]}],"
                + "\"unevaluatedProperties\":false}";
        assertEquivalent(schema, "{\"name\":\"ok\",\"count\":2}", "{\"name\":\"ok\",\"count\":2.0}",
                "{}", "{\"name\":\"x\",\"count\":2}", "{\"name\":\"ok\"}",
                "{\"name\":\"ok\",\"count\":2.5}", "{\"name\":\"ok\",\"count\":null}",
                "{\"name\":\"ok\",\"count\":2,\"extra\":true}");
    }

    @Test
    void validatesClosedAnyOfAndOneOfWithoutDispatchingDuringBinding() {
        String a = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"a\":{\"type\":\"string\"}}}";
        String b = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"b\":{\"type\":\"integer\"}}}";
        for (String keyword : new String[]{"anyOf", "oneOf"}) {
            String schema = "{\"" + keyword + "\":[" + a + "," + b + "]}";
            assertEquivalent(schema, "{}", "{\"a\":\"x\"}", "{\"b\":1}", "{\"a\":null}",
                    "{\"b\":null}", "{\"a\":\"x\",\"b\":1}", "{\"other\":0}", "{\"a\":1}", "[]");
        }
        String open = "{\"oneOf\":[{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"}}},"
                + "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\"}}}]}";
        assertEquivalent(open, "{}", "{\"x\":\"s\"}", "{\"x\":1}", "{\"x\":null}", "{\"x\":true}", "{\"extra\":null}");
    }

    @Test
    void validatesAlternativeContainerScopesAndScalarTypeInference() {
        String schema = "{\"type\":\"object\",\"allOf\":[{\"properties\":{\"x\":{\"type\":\"object\","
                + "\"properties\":{\"a\":{\"type\":\"string\"}}}}},{\"properties\":{\"x\":{\"const\":{}}}}]}";
        assertEquivalent(schema, "{}", "{\"x\":{}}", "{\"x\":{\"a\":\"v\"}}", "{\"x\":{\"a\":null}}", "{\"x\":null}");
        assertEquivalent("{\"oneOf\":[{\"const\":\"a\"},{\"enum\":[\"b\",\"c\"]}]}",
                "\"a\"", "\"b\"", "\"object\"", "null", "1");
        assertEquivalent("{\"allOf\":[{\"type\":\"array\",\"items\":{\"type\":\"number\"}},"
                + "{\"items\":{\"type\":\"integer\"}}]}", "[]", "[1,2.0]", "[1.5]", "[\"1\"]", "[null]");
    }

    @Test
    void validatesConditionalPojoWithoutErasingFields() throws Exception {
        String schema = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"enabled\":{\"type\":\"boolean\"},\"name\":{\"type\":\"string\"},"
                + "\"child\":{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"string\"}}}},"
                + "\"if\":{\"properties\":{\"enabled\":{\"const\":true}}},\"then\":{\"required\":[\"name\"]},"
                + "\"else\":{\"not\":{\"required\":[\"name\"]}}}";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        String pkg = "org.sjf4j.compiler.model.generated";
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        assertEquals(2, unit.modelClasses);
        ClassLoader loader = JavaSourceCompiler.compile(unit.sources, unit.resources);
        Class<?> model = loader.loadClass(unit.rootType);
        assertFalse(JsonObject.class.isAssignableFrom(model));
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        String valid = "{\"enabled\":true,\"name\":\"ok\",\"child\":{\"id\":\"x\"}}";
        try (StreamingParser parser = binder.createParser(valid)) {
            parser.beginDocument();
            Object value = read.invoke(null, parser);
            parser.endDocument();
            assertEquals(Boolean.TRUE, model.getField("p0").get(value));
            assertEquals("ok", model.getField("p1").get(value));
            assertFalse(model.getField("p2").get(value) instanceof JsonObject);
        }
        assertEquivalent(schema, valid, "{}", "{\"enabled\":true}", "{\"enabled\":false}",
                "{\"enabled\":false,\"name\":\"x\"}", "{\"name\":\"x\"}", "{\"name\":null}",
                "{\"enabled\":null}", "{\"enabled\":true,\"name\":\"x\",\"child\":{\"id\":null}}");
    }

    @Test
    void validatesObservedChildrenAndSchemaDependencies() {
        String child = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"id\":{\"type\":\"string\"}}}";
        String base = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},\"a\":"
                + child + ",\"b\":" + child + "}";
        assertEquivalent(base + ",\"not\":{\"properties\":{\"a\":{\"const\":{}}},\"required\":[\"a\"]}}",
                "{}", "{\"name\":\"x\"}", "{\"a\":{}}", "{\"a\":{\"id\":\"x\"}}",
                "{\"a\":{\"id\":null}}", "{\"b\":{}}", "{\"extra\":null}");
        assertEquivalent(base + ",\"dependentSchemas\":{\"name\":{\"required\":[\"a\"]}}}",
                "{}", "{\"name\":\"x\"}", "{\"name\":\"x\",\"a\":{}}", "{\"a\":{}}", "{\"name\":null}");
        assertEquivalent(base + ",\"unevaluatedProperties\":{\"type\":\"string\"}}",
                "{}", "{\"name\":\"x\",\"a\":{}}", "{\"extra\":\"x\"}", "{\"extra\":null}");
    }

    @Test
    void validatesDependentCoverageWithMissingDeclaredTrigger() {
        String schema = "{\"type\":\"object\",\"properties\":{\"foo\":{\"type\":\"string\"}},"
                + "\"dependentSchemas\":{\"foo\":{\"properties\":{\"bar\":{\"const\":\"bar\"}},"
                + "\"required\":[\"bar\"]}},\"unevaluatedProperties\":false}";
        assertEquivalent(schema, "{}", "{\"bar\":\"bar\"}", "{\"foo\":\"foo\",\"bar\":\"bar\"}",
                "{\"foo\":\"foo\"}", "{\"foo\":null,\"bar\":\"bar\"}", "{\"foo\":\"foo\",\"bar\":\"wrong\"}");
    }

    @Test
    void validatesMergedStructuredAlternativesWithDirectModelReading() throws Exception {
        String a = "{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"name\",\"versions\"],\"properties\":{"
                + "\"name\":{\"const\":\"a\"},\"versions\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"enum\":[\"v1\"]}}}}";
        String b = a.replace("\"a\"", "\"b\"").replace("\"v1\"", "\"v2\"");
        String valid = "[{\"name\":\"a\",\"versions\":[\"v1\"]},{\"name\":\"b\",\"versions\":[\"v2\"]}]";
        for (String keyword : new String[]{"anyOf", "oneOf"}) {
            String schema = "{\"type\":\"array\",\"items\":{\"" + keyword + "\":[" + a + "," + b + "]}}";
            SchemaPlan raw = JsonSchema.fromJson(schema).formulate();
            ModelPlan model = ModelPlanner.plan(raw);
            assertEquals(ModelPlan.Kind.POJO, model.item.kind);
            assertEquals(ModelPlan.Kind.LIST, model.item.properties.get("versions").kind);
            assertEquals(ModelPlan.Kind.STRING, model.item.properties.get("versions").item.kind);
            Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
            String pkg = "org.sjf4j.compiler.model.generated";
            Map<String, String> sources = new LinkedHashMap<>();
            ModelReaderEmitter.emit(model, new ModelEmitter(pkg, sources), pkg, sources);
            ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
            Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
            read.setAccessible(true);
            try (StreamingParser parser = binder.createParser(valid)) {
                parser.beginDocument();
                java.util.List<?> parsed = (java.util.List<?>) read.invoke(null, parser);
                parser.endDocument();
                Object first = parsed.get(0);
                assertFalse(first instanceof JsonObject);
                assertEquals("a", first.getClass().getField("p0").get(first));
                assertEquals(java.util.Arrays.asList("v1"), first.getClass().getField("p1").get(first));
                assertSame(first.getClass(), parsed.get(1).getClass());
            }
            assertEquivalent(schema, valid, "[]", "[{}]", "[{\"name\":\"a\",\"versions\":[\"v2\"]}]",
                    "[{\"name\":\"a\",\"versions\":[null]}]", "[{\"name\":\"a\",\"versions\":null}]",
                    "[{\"name\":\"b\",\"versions\":[],\"other\":1}]", "[null]");
        }
    }

    @Test
    void validatesLocalUnevaluatedPropertiesInMergedChildScopes() {
        for (String dialect : new String[]{"2019-09", "2020-12"}) {
            String schema = "{\"$schema\":\"https://json-schema.org/draft/" + dialect + "/schema\","
                    + "\"type\":\"object\",\"properties\":{\"foo\":{\"type\":\"object\","
                    + "\"properties\":{\"bar\":{\"type\":\"string\"}},\"unevaluatedProperties\":false}},"
                    + "\"anyOf\":[{\"properties\":{\"foo\":{\"properties\":{\"faz\":{\"type\":\"string\"}}}}}]}";
            assertEquivalent(schema, "{}", "{\"foo\":{}}", "{\"foo\":{\"bar\":\"test\"}}",
                    "{\"foo\":{\"bar\":\"test\",\"faz\":\"test\"}}", "{\"foo\":{\"faz\":null}}",
                    "{\"foo\":{\"bar\":null}}", "{\"foo\":{\"other\":true}}");
        }
    }

    @Test
    void skipsUnobservedPropertiesInOrdinaryPojoAndPreservesForbiddenNames() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},"
                + "\"additionalProperties\":false},\"required\":[\"name\"]}";
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                new ModelEmitter(pkg, sources), pkg, sources);
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        for (Binder<?, ?> binder : new Binder<?, ?>[]{new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS),
                new Jackson2Binder(NodeConfig.EXACT_NUMBERS)}) {
            try (StreamingParser parser = binder.createParser("{\"extra\":{\"nested\":[1,null,{}]},\"name\":\"x\",\"other\":null}")) {
                parser.beginDocument();
                Object value = read.invoke(null, parser);
                parser.endDocument();
                assertFalse(value instanceof JsonObject);
                assertEquals("x", loader.loadClass(root).getField("p0").get(value));
                assertEquals(1, value.getClass().getFields().length);
            }
        }
        assertEquivalent(schema, "{\"name\":\"x\",\"extra\":null}", "{\"name\":\"x\",\"extra\":{\"a\":[1,2]}}",
                "{\"name\":\"x\",\"additionalProperties\":true}", "{\"name\":\"x\",\"additionalProperties\":null}",
                "{\"name\":null}", "{}", "{\"extra\":\"x\"}");
    }

    @Test
    void retainsObservedNamesInOpenObjectsButSkipsUnrelatedProperties() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"if\":{\"required\":[\"trigger\"]},\"then\":{\"required\":[\"other\"]},"
                + "\"dependentRequired\":{\"name\":[\"dep\"]}}";
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                new ModelEmitter(pkg, sources), pkg, sources);
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser("{\"name\":\"x\",\"trigger\":null,\"other\":null,\"dep\":null,\"extra\":1}")) {
            parser.beginDocument();
            JsonObject value = (JsonObject) read.invoke(null, parser);
            parser.endDocument();
            assertTrue(value.containsKey("trigger"));
            assertTrue(value.containsKey("other"));
            assertTrue(value.containsKey("dep"));
            assertFalse(value.containsKey("extra"));
        }
        assertEquivalent(schema, "{}", "{\"name\":\"x\"}", "{\"name\":\"x\",\"dep\":null}",
                "{\"trigger\":null}", "{\"trigger\":null,\"other\":null}", "{\"extra\":1}");
    }

    @Test
    void preservesOpenObjectAssertionsThatObserveUnlistedNames() {
        String base = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},";
        for (String assertion : new String[]{"\"minProperties\":2", "\"maxProperties\":1",
                "\"propertyNames\":{\"minLength\":2}", "\"patternProperties\":{\"^x\":{\"type\":\"integer\"}}",
                "\"additionalProperties\":{\"type\":\"string\"}", "\"unevaluatedProperties\":false",
                "\"not\":{\"additionalProperties\":false}", "\"if\":{\"maxProperties\":1},\"then\":false",
                "\"anyOf\":[{\"additionalProperties\":false},{\"required\":[\"x\"]}]",
                "\"dependentSchemas\":{\"name\":{\"minProperties\":2}}"}) {
            assertEquivalent(base + assertion + "}", "{}", "{\"name\":\"x\"}", "{\"name\":\"x\",\"x\":1}",
                    "{\"name\":\"x\",\"x\":null}", "{\"name\":\"x\",\"x\":\"other\"}", "{\"x\":true}");
        }
    }

    @Test
    void validatesOpenPlatformAlternativesWithIgnoredExtras() {
        String a = "{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"a\"},"
                + "\"versions\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"enum\":[\"1\"]}}}}";
        String b = a.replace("\"a\"", "\"b\"").replace("\"1\"", "\"2\"");
        for (String keyword : new String[]{"anyOf", "oneOf"}) {
            String schema = "{\"type\":\"array\",\"items\":{\"" + keyword + "\":[" + a + "," + b + "]}}";
            assertEquivalent(schema, "[{\"name\":\"a\",\"versions\":[\"1\"],\"extra\":{\"a\":true}}]",
                    "[{\"name\":\"b\",\"versions\":[\"2\"],\"version\":null}]",
                    "[{\"name\":\"a\",\"versions\":[\"2\"],\"extra\":1}]", "[{\"name\":\"c\"}]",
                    "[{\"name\":null}]", "[{}]", "[]");
        }
    }

    @Test
    void guardedPojoReplaysOnlyWhenUnprojectedMemberIsPresent() throws Exception {
        String child = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{"
                + "\"name\":{\"type\":\"string\"},\"enabled\":{\"type\":\"boolean\"},"
                + "\"extra\":{\"description\":\"optional data\"}},\"required\":[\"name\"],"
                + "\"if\":{\"required\":[\"enabled\"],\"properties\":{\"enabled\":{\"const\":false}}},"
                + "\"then\":{\"not\":{\"required\":[\"extra\"]}}}";
        String schema = "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"child\":" + child + "}}";
        String pkg = "org.sjf4j.compiler.model.generated";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                new ModelEmitter(pkg, sources), pkg, sources);
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser("{\"child\":{\"name\":\"x\",\"enabled\":false}}")) {
            parser.beginDocument();
            Object parsed = read.invoke(null, parser);
            parser.endDocument();
            Object inner = loader.loadClass(root).getField("p0").get(parsed);
            assertFalse(inner instanceof JsonObject);
            assertEquals(2, inner.getClass().getFields().length);
            assertEquals("x", inner.getClass().getField("p0").get(inner));
        }
        try (StreamingParser parser = binder.createParser("{\"child\":{\"name\":\"x\",\"extra\":null}}")) {
            parser.beginDocument();
            java.lang.reflect.InvocationTargetException failure =
                    assertThrows(java.lang.reflect.InvocationTargetException.class, () -> read.invoke(null, parser));
            assertInstanceOf(BindingException.class, failure.getCause());
            assertEquals("UnprojectedMember", failure.getCause().getClass().getSimpleName());
        }
        assertEquivalent(schema, "{}", "{\"child\":{\"name\":\"x\",\"enabled\":false}}",
                "{\"child\":{\"name\":\"x\",\"extra\":null}}",
                "{\"child\":{\"name\":\"x\",\"enabled\":true,\"extra\":[1,2]}}",
                "{\"child\":{\"name\":\"x\",\"enabled\":false,\"extra\":null}}",
                "{\"child\":{\"name\":\"x\",\"enabled\":false,\"extra\":{}}}",
                "{\"child\":{\"name\":\"x\",\"unknown\":1}}", "{\"child\":{}}", "{\"child\":null}");
    }

    private static void assertEquivalent(String schema, String... inputs) {
        SchemaPlan raw = JsonSchema.fromJson(schema).formulate();
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        DynamicStreamingValidator validator = ModelCompiler.compile(schema, binder);
        for (String input : inputs) {
            assertEquals(raw.isValid(binder.readNode(input, Object.class)), validator.isValid(input), input);
            assertEquals(raw.isValid(binder.readNode(input, Object.class)),
                    validator.isValid(input.getBytes(StandardCharsets.UTF_8)), input);
        }
    }

    @Test
    void homogeneousMapsPreserveKeysNullsAndTypedMembers() throws Exception {
        String schema = "{\"type\":\"object\",\"required\":[\"first\"],\"minProperties\":1,"
                + "\"propertyNames\":{\"minLength\":2},\"additionalProperties\":"
                + "{\"type\":[\"object\",\"null\"],\"required\":[\"id\"],"
                + "\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}}}}";
        String json = "{\"first\":{\"id\":\"ok\"},\"second\":null}";
        String pkg = "org.sjf4j.compiler.model.dictionary";
        Map<String, String> sources = new LinkedHashMap<>();
        ModelEmitter emitter = new ModelEmitter(pkg, sources);
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                emitter, pkg, sources);
        assertTrue(root.startsWith("java.util.Map<java.lang.String,"));
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser(json)) {
            parser.beginDocument();
            Map<?, ?> value = (Map<?, ?>) read.invoke(null, parser);
            parser.endDocument();
            Object first = value.get("first");
            assertFalse(first instanceof JsonObject);
            assertEquals("ok", first.getClass().getField("p0").get(first));
            assertTrue(value.containsKey("second"));
            assertNull(value.get("second"));
        }
        assertEquivalent(schema, json, "{}", "{\"first\":null}", "{\"first\":{}}",
                "{\"first\":{\"id\":\"x\"}}", "{\"first\":{\"id\":3}}",
                "{\"first\":null,\"x\":null}", "{\"second\":null}", "null");
        assertEquivalent("{\"type\":\"object\",\"patternProperties\":{\"^x\":"
                        + "{\"type\":\"string\",\"minLength\":2}},\"additionalProperties\":false}",
                "{}", "{\"xx\":\"ok\"}", "{\"xx\":\"x\"}", "{\"other\":\"ok\"}",
                "{\"xx\":null}", "{\"xx\":7}");
        assertEquivalent("{\"type\":\"object\",\"additionalProperties\":{\"type\":\"array\","
                        + "\"items\":{\"type\":\"integer\",\"minimum\":2}}}",
                "{}", "{\"first\":[2,3]}", "{\"first\":[1]}", "{\"first\":[2.5]}");
    }

    @Test
    void closedExtensionDictionaryReadsTypedEntriesAndElidesOnlyExtensions() throws Exception {
        String schema = "{\"type\":\"object\",\"patternProperties\":{\"^/\":{\"$ref\":\"#/$defs/entry\"}},"
                + "\"$ref\":\"#/$defs/extensions\",\"unevaluatedProperties\":false,\"$defs\":{"
                + "\"extensions\":{\"patternProperties\":{\"^x-\":true}},"
                + "\"entry\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}},"
                + "\"required\":[\"id\"],\"$ref\":\"#/$defs/extensions\",\"unevaluatedProperties\":false}}}";
        String json = "{\"/a\":{\"id\":\"ok\",\"x-nested\":[1,2]},\"x-root\":{\"anything\":null}}";
        String pkg = "org.sjf4j.compiler.model.extensions";
        Map<String, String> sources = new LinkedHashMap<>();
        ModelEmitter emitter = new ModelEmitter(pkg, sources);
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                emitter, pkg, sources);
        assertTrue(root.startsWith("java.util.Map<java.lang.String,"));
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser(json)) {
            parser.beginDocument();
            Map<?, ?> value = (Map<?, ?>) read.invoke(null, parser);
            parser.endDocument();
            assertEquals(Collections.singleton("/a"), value.keySet());
            Object entry = value.get("/a");
            assertFalse(entry instanceof JsonObject);
            assertEquals("ok", entry.getClass().getField("p0").get(entry));
        }
        assertEquivalent(schema, json, "{}", "{\"x-free\":null}", "{\"/a\":{\"id\":\"ok\"}}",
                "{\"/a\":{\"id\":\"x\"}}", "{\"/a\":{}}", "{\"/a\":{\"id\":\"ok\",\"bad\":true}}",
                "{\"bad\":{\"id\":\"ok\"}}", "{\"/a\":null}", "{\"/a\":{\"id\":null}}");
        // Cardinality, explicit extension names and dependencies must remain observable.
        assertEquivalent(schema.replace("\"$defs\":", "\"minProperties\":1,\"$defs\":"),
                "{}", "{\"x-only\":1}", "{\"/a\":{\"id\":\"ok\"}}");
        assertEquivalent(schema.replace("\"$defs\":", "\"required\":[\"x-required\"],\"$defs\":"),
                "{}", "{\"x-required\":null}", "{\"x-other\":null}");
    }

    @Test
    void jojoCoverageOnlyClosureChecksDeclaredAndDynamicNames(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path output) throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"ref\":{\"type\":\"string\"},"
                + "\"description\":{\"type\":\"string\"},\"x-known\":{\"type\":\"string\"},"
                + "\"other\":{\"type\":\"string\"}},"
                + "\"if\":{\"required\":[\"ref\"]},\"then\":{},\"else\":{"
                + "\"properties\":{\"description\":true},\"patternProperties\":{\"^x-\":true},"
                + "\"additionalProperties\":false}}";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        String pkg = "org.sjf4j.compiler.model.jojocoverage";
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        String key = "sjf4j.compiler.sourceDir";
        String previous = System.getProperty(key);
        ClassLoader loader;
        try {
            System.setProperty(key, output.toString());
            loader = JavaSourceCompiler.compile(unit.sources, unit.resources);
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
        String source = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertTrue(source.contains("InternalAccess.dynamicMembers("), source);
        assertFalse(source.contains("value.keySet()"), source);
        assertFalse(source.contains(".ROOT.isValid("), source);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        SchemaPlan raw = JsonSchema.fromJson(schema).formulate();
        for (String json : new String[]{"{}", "{\"description\":\"ok\"}", "{\"x-known\":\"ok\"}",
                "{\"x-free\":null}", "{\"x-free\":42,\"description\":\"ok\"}", "{\"other\":\"no\"}",
                "{\"extra\":42}", "{\"ref\":\"ok\",\"other\":\"yes\",\"extra\":null}",
                "{\"ref\":null}", "{\"other\":null}", "{\"x-known\":null}"})
            assertEquals(raw.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
        // Value-bearing patterns cannot use the coverage-only shortcut.
        assertEquivalent(schema.replace("\"^x-\":true", "\"^x-\":{\"type\":\"string\"}"),
                "{\"x-free\":\"ok\"}", "{\"x-free\":42}", "{\"x-known\":\"ok\"}", "{\"ref\":\"ok\",\"x-free\":42}");
    }

    @Test
    void guardedHomogeneousDictionaryRetainsDefaultAndPatternEntries() throws Exception {
        String pattern = "^[1-5](?:[0-9]{2}|XX)$";
        String schema = "{\"type\":\"object\",\"properties\":{\"default\":{\"$ref\":\"#/$defs/entry\"}},"
                + "\"patternProperties\":{\"" + pattern + "\":{\"$ref\":\"#/$defs/entry\"}},"
                + "\"$ref\":\"#/$defs/ext\",\"unevaluatedProperties\":false,\"minProperties\":1,"
                + "\"if\":{\"patternProperties\":{\"" + pattern + "\":false}},"
                + "\"then\":{\"required\":[\"default\"]},\"$defs\":{"
                + "\"ext\":{\"patternProperties\":{\"^x-\":true}},"
                + "\"entry\":{\"type\":\"object\",\"required\":[\"id\"],"
                + "\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}}}}}";
        String json = "{\"200\":{\"id\":\"ok\"},\"default\":{\"id\":\"yes\"},\"x-free\":{\"a\":null}}";
        String pkg = "org.sjf4j.compiler.model.guardedmap";
        Map<String, String> sources = new LinkedHashMap<>();
        ModelEmitter emitter = new ModelEmitter(pkg, sources);
        String root = ModelReaderEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                emitter, pkg, sources);
        assertTrue(root.startsWith("java.util.Map<java.lang.String,"), root);
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Method read = loader.loadClass(pkg + ".ModelReader").getDeclaredMethod("read", StreamingParser.class);
        read.setAccessible(true);
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        try (StreamingParser parser = binder.createParser(json)) {
            parser.beginDocument();
            Map<?, ?> value = (Map<?, ?>) read.invoke(null, parser);
            parser.endDocument();
            assertEquals(2, value.size());
            assertEquals("ok", value.get("200").getClass().getField("p0").get(value.get("200")));
            assertEquals("yes", value.get("default").getClass().getField("p0").get(value.get("default")));
        }
        assertEquivalent(schema, json, "{\"200\":{\"id\":\"ok\"},\"x-free\":null}",
                "{\"default\":{\"id\":\"ok\"},\"x-free\":42}", "{\"2XX\":{\"id\":\"ok\"}}",
                "{}", "{\"x-free\":1}", "{\"600\":{\"id\":\"ok\"}}",
                "{\"200\":{\"id\":\"x\"}}", "{\"default\":null}", "{\"200\":{}}",
                "{\"default\":{\"id\":\"ok\"},\"200\":false}", "{\"default\":{\"id\":\"ok\"},\"bad\":1}");
    }

    @Test
    void closedNamedExtensionObjectsRetainAllSchemaAssertions() {
        String schema = "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2},"
                + "\"enabled\":{\"type\":\"boolean\"}},\"anyOf\":[{\"required\":[\"id\"]},"
                + "{\"required\":[\"enabled\"]}],\"$ref\":\"#/$defs/ext\",\"unevaluatedProperties\":false,"
                + "\"$defs\":{\"ext\":{\"patternProperties\":{\"^x-\":true}}}}";
        assertEquivalent(schema, "{}", "{\"x-a\":true}", "{\"id\":\"ok\",\"x-a\":null}",
                "{\"id\":\"x\",\"x-a\":1}", "{\"enabled\":false}", "{\"id\":\"ok\",\"unlisted\":true}");
    }

    @Test
    void ambiguousNestedProjectionRetainsCompiledSiblingFields(@org.junit.jupiter.api.io.TempDir java.nio.file.Path output)
            throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":2},"
                + "\"child\":{\"type\":\"object\",\"properties\":{\"first\":{\"type\":\"object\","
                + "\"properties\":{\"a\":{\"type\":\"string\"}}}},\"patternProperties\":{\"^first$\":"
                + "{\"type\":\"object\",\"properties\":{\"b\":{\"type\":\"string\"}}}}}},"
                + "\"required\":[\"name\",\"child\"],\"additionalProperties\":false}";
        String pkg = "org.sjf4j.compiler.model.localfallback";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        String key = "sjf4j.compiler.sourceDir";
        String previous = System.getProperty(key);
        ClassLoader loader;
        try {
            System.setProperty(key, output.toString());
            loader = JavaSourceCompiler.compile(unit.sources, unit.resources);
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
        String source = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(source.contains(".ROOT.isValid("), source);
        assertTrue(source.contains(".p0"), source);
        assertTrue(source.contains("SUBPLAN_"), source);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        SchemaPlan raw = JsonSchema.fromJson(schema).formulate();
        for (String json : new String[]{"{\"name\":\"ok\",\"child\":{\"first\":{\"a\":\"a\",\"b\":\"b\"}}}",
                "{\"name\":\"x\",\"child\":{}}", "{\"name\":\"ok\",\"child\":{\"first\":{\"a\":1}}}",
                "{\"name\":\"ok\",\"child\":{\"first\":{\"b\":null}}}", "{\"name\":\"ok\",\"child\":{}}", "{}"})
            assertEquals(raw.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
    }

    @Test
    void exhaustiveConditionalProjectionPreservesRawSemantics() {
        String schema = "{\"type\":\"array\",\"items\":{\"if\":{\"required\":[\"id\"]},"
                + "\"then\":{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}}},"
                + "\"else\":{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"properties\":{\"count\":{\"type\":\"integer\",\"minimum\":1}}}}}";
        assertEquivalent(schema, "[]", "[{\"id\":\"ok\"},{\"count\":2}]", "[{}]",
                "[{\"id\":\"x\"}]", "[{\"id\":null}]", "[{\"count\":null}]",
                "[{\"id\":\"ok\",\"count\":2}]", "[{\"count\":0}]", "[null]", "[1]");
        // A missing else is unconstrained; an open reference-like arm can
        // contain values of any type under another arm's field names.
        assertEquivalent("{\"if\":{\"required\":[\"ref\"]},\"then\":{\"type\":\"object\"},"
                        + "\"else\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}",
                "{\"ref\":null,\"id\":42}", "{\"id\":\"ok\"}", "{\"id\":42}", "{}", "null");
    }

    @Test
    void namedDictionaryWithPatternNameAssertionsPreservesRawSemantics() {
        String dictionary = "{\"type\":\"object\",\"additionalProperties\":"
                + "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}}}}";
        String schema = "{\"type\":\"object\",\"properties\":{\"first\":" + dictionary
                + ",\"second\":" + dictionary + "},\"patternProperties\":{"
                + "\"^(first|second)$\":{\"propertyNames\":{\"minLength\":2}}}}";
        assertEquivalent(schema, "{}", "{\"first\":{\"ok\":{\"id\":\"ok\"}}}",
                "{\"second\":{\"x\":{\"id\":\"ok\"}}}", "{\"first\":{\"ok\":{\"id\":\"x\"}}}",
                "{\"first\":{\"ok\":null}}", "{\"first\":null}", "{\"third\":null}");
        assertEquivalent("{\"allOf\":[" + dictionary + ",{\"propertyNames\":{\"minLength\":2}}]}",
                "{}", "{\"ok\":{\"id\":\"ok\"}}", "{\"x\":{}}",
                "{\"ok\":{\"id\":\"x\"}}", "{\"ok\":null}");
    }

    @Test
    void guardedCoverageKeepsKnownJojoFields(@org.junit.jupiter.api.io.TempDir java.nio.file.Path output)
            throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"foo\":{\"type\":\"string\"}},"
                + "\"dependentSchemas\":{\"foo\":{\"properties\":{\"bar\":{\"const\":\"bar\"}},"
                + "\"required\":[\"bar\"]}},\"unevaluatedProperties\":false}";
        String pkg = "org.sjf4j.compiler.model.typedcoverage";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        ClassLoader loader = compileExported(unit, output);
        String source = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(source.contains(".ROOT.isValid("), source);
        assertFalse(source.contains("missingDeclaredProperties("), source);
        assertTrue(source.contains(".p0"), source);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        SchemaPlan raw = JsonSchema.fromJson(schema).formulate();
        for (String json : new String[]{"{}", "{\"bar\":\"bar\"}", "{\"foo\":\"foo\",\"bar\":\"bar\"}",
                "{\"foo\":\"foo\"}", "{\"foo\":null,\"bar\":\"bar\"}", "{\"foo\":\"foo\",\"bar\":\"wrong\"}",
                "{\"foo\":\"foo\",\"bar\":null}", "{\"extra\":true}"})
            assertEquals(raw.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
    }

    @Test
    void identicalConditionalPredicatesShareGeneratedMethods(@org.junit.jupiter.api.io.TempDir java.nio.file.Path output)
            throws Exception {
        String conditional = "{\"if\":{\"required\":[\"name\"]},"
                + "\"then\":{\"properties\":{\"name\":{\"minLength\":2}}}}";
        String other = "{\"if\":{\"required\":[\"name\"]},"
                + "\"then\":{\"properties\":{\"name\":{\"maxLength\":10}}}}";
        String prefix = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"additionalProperties\":false,\"allOf\":[";
        String schema = prefix + conditional + "," + other + "," + conditional + "]}";
        String pkg = "org.sjf4j.compiler.model.sharedconditions";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        String baselinePkg = pkg + ".baseline";
        ModelCompiler.Compilation baseline = ModelCompiler.prepare(prefix + conditional + "," + other + "]}",
                "", SchemaDialect.DRAFT_2020_12, binder, baselinePkg);
        java.nio.file.Path baselineOutput = java.nio.file.Files.createDirectories(output.resolve("baseline"));
        compileExported(baseline, baselineOutput);
        String baselineSource = new String(java.nio.file.Files.readAllBytes(
                baselineOutput.resolve(baselinePkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        ClassLoader loader = compileExported(unit, output);
        String source = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(source.contains(".ROOT.isValid("), source);
        // A compound conditional may need its own wrapper helper as well
        // as condition and branch helpers. Compare equivalent generated work
        // instead of placing an absolute bound on internal lowering choices.
        assertTrue(booleanHelpers(baselineSource) > 0, baselineSource);
        assertEquals(booleanHelpers(baselineSource), booleanHelpers(source), source);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        for (String json : new String[]{"{}", "{\"name\":\"ok\"}", "{\"name\":\"x\"}", "{\"name\":null}", "{\"other\":0}"})
            assertEquals(unit.plan.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
    }

    @Test
    void finiteNamePatternsUseExactMemberProjection(@org.junit.jupiter.api.io.TempDir java.nio.file.Path output)
            throws Exception {
        String dictionary = "{\"type\":\"object\",\"additionalProperties\":"
                + "{\"type\":\"string\",\"minLength\":2}}";
        String schema = "{\"type\":\"object\",\"properties\":{\"first\":" + dictionary
                + ",\"second\":" + dictionary + "},\"patternProperties\":{"
                + "\"^(first|second)$\":{\"propertyNames\":{\"minLength\":2}}},"
                + "\"unevaluatedProperties\":false}";
        String pkg = "org.sjf4j.compiler.model.finitepatterns";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        ClassLoader loader = compileExported(unit, output);
        String source = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(source.contains(".ROOT.isValid("), source);
        assertFalse(source.contains("SUBPLAN_"), source);
        assertTrue(source.contains(".p0"), source);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        for (String json : new String[]{"{}", "{\"first\":{\"ok\":\"yes\"}}",
                "{\"second\":{\"x\":\"yes\"}}", "{\"first\":{\"ok\":\"x\"}}",
                "{\"first\":null}", "{\"other\":null}",
                "{\"first\\n\":{\"ok\":null}}", "{\"first\\n\":{\"x\":null}}",
                "{\"first\\r\\n\":{\"ok\":1}}", "{\"first\\u0085\":null}",
                "{\"second\\u2028\":{\"x\":1}}", "{\"second\\u2029\":{\"ok\":1}}"})
            assertEquals(unit.plan.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
    }

    @Test
    void knownJojoDynamicMembersBypassOwnerMetadata(@org.junit.jupiter.api.io.TempDir java.nio.file.Path output)
            throws Exception {
        // A genuinely heterogeneous value remains in the ordinary JOJO map.
        // Its owner is known even though the selected value's type is not.
        String schema = "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2},"
                + "\"data\":{\"type\":[\"string\",\"null\"],\"minLength\":2}},"
                + "\"required\":[\"id\",\"data\"],\"minProperties\":1}";
        String pkg = "org.sjf4j.compiler.model.dynamicmembers";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        ClassLoader loader = compileExported(unit, output);
        String source = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(source.contains(".ROOT.isValid("), source);
        assertFalse(source.contains("NodeWalker.accessForValueRawInObject("), source);
        assertTrue(source.contains("readDynamicMember"), source);
        assertTrue(source.contains(".p0"), source);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        for (String json : new String[]{"{}", "{\"id\":\"ok\"}", "{\"id\":\"ok\",\"data\":null}",
                "{\"id\":\"ok\",\"data\":\"ok\"}", "{\"id\":\"ok\",\"data\":\"x\"}",
                "{\"id\":\"ok\",\"data\":42}", "{\"id\":null,\"data\":null}",
                "{\"id\":\"ok\",\"data\":null,\"extra\":true}"})
            assertEquals(unit.plan.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
    }

    @Test
    void impossibleConditionalTriggerKeepsOtherNamesOpen() {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"if\":{\"required\":[\"name\"]},\"then\":{\"additionalProperties\":false}}";
        assertEquivalent(schema, "{}", "{\"other\":\"ok\"}", "{\"other\":null}",
                "{\"name\":\"ok\"}", "{\"name\":null}", "{\"name\":7}",
                "{\"name\":\"ok\",\"other\":true}");
    }

    @Test
    void requiredGuardCarriesNestedMemberType(@org.junit.jupiter.api.io.TempDir java.nio.file.Path output)
            throws Exception {
        String schema = "{\"type\":\"object\",\"if\":{\"type\":\"object\",\"required\":[\"ref\"]},"
                + "\"then\":{\"properties\":{\"ref\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}},"
                + "\"required\":[\"id\"]},\"extra\":{\"type\":\"string\"}}},"
                + "\"else\":{\"properties\":{\"count\":{\"type\":\"integer\"}}}}";
        String pkg = "org.sjf4j.compiler.model.presenceguard";
        Binder<?, ?> binder = new SimpleJsonBinder(NodeConfig.EXACT_NUMBERS);
        ModelCompiler.Compilation unit = ModelCompiler.prepare(schema, "", SchemaDialect.DRAFT_2020_12, binder, pkg);
        ClassLoader loader = compileExported(unit, output);
        String generated = new String(java.nio.file.Files.readAllBytes(
                output.resolve(pkg.replace('.', '/') + "/Check_Impl.java")), StandardCharsets.UTF_8);
        assertFalse(generated.contains(".ROOT.isValid("), generated);
        assertTrue(generated.contains(".p0"), generated);
        DynamicStreamingValidator validator = unit.instantiate(loader, binder);
        for (String json : new String[]{"{}", "{\"ref\":{\"id\":\"ok\"}}", "{\"ref\":{\"id\":\"x\"}}",
                "{\"ref\":null}", "{\"ref\":{}}", "{\"ref\":7}", "{\"count\":2}", "{\"count\":null}",
                "{\"extra\":42}", "{\"ref\":{\"id\":\"ok\"},\"count\":null}",
                "{\"ref\":{\"id\":\"ok\"},\"extra\":42}"})
            assertEquals(unit.plan.isValid(binder.readNode(json, Object.class)), validator.isValid(json), json);
    }

    @Test
    void homogeneousNamedAndPatternMapMatchesRaw() {
        String ref = "{\"$ref\":\"#/$defs/item\"}";
        String base = "{\"type\":\"object\",\"$defs\":{\"item\":{\"type\":\"object\","
                + "\"properties\":{\"id\":{\"type\":\"string\",\"minLength\":2}},\"required\":[\"id\"]}},"
                + "\"properties\":{\"default\":" + ref + "},\"patternProperties\":{\"^a\":" + ref + ",\"^b\":" + ref + "},";
        for (String additional : new String[]{"false", ref})
            assertEquivalent(base + "\"additionalProperties\":" + additional + "}",
                    "{}", "{\"default\":{\"id\":\"ok\"}}", "{\"a\":{\"id\":\"ok\"}}", "{\"b\":{\"id\":\"x\"}}",
                    "{\"default\":null}", "{\"a\":{}}", "{\"other\":{\"id\":\"ok\"}}", "{\"other\":null}");
    }

    private static long booleanHelpers(String source) {
        return java.util.Arrays.stream(source.split("\\R"))
                .filter(line -> line.contains("private static boolean _matchesSchema")).count();
    }

    private static ClassLoader compileExported(ModelCompiler.Compilation unit, java.nio.file.Path output)
            throws Exception {
        String key = "sjf4j.compiler.sourceDir";
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, output.toString());
            return JavaSourceCompiler.compile(unit.sources, unit.resources);
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }

}
