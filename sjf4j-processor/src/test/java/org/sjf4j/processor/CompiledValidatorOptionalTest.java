package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.ValidationException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorOptionalTest {

    private static final String NUMBER = """
            {"type":"integer","minimum":2,"exclusiveMaximum":8,"multipleOf":2}
            """;
    private static final String NULL = """
            {"type":"null","enum":[null],"const":null}
            """;
    private static final String TEXT = """
            {"type":["string","null"],"minLength":2,"pattern":"^a"}
            """;
    private static final String ARRAY = """
            {"type":"array","minItems":2,"items":{"type":["integer","null"],"minimum":2},
             "contains":{"type":"null"},"minContains":1,"maxContains":1,"uniqueItems":true}
            """;
    private static final String OBJECT = """
            {"type":"object","required":["name","age"],"properties":{
              "name":{"type":["string","null"],"minLength":2},
              "age":{"type":"integer","minimum":18}
             }}
            """;
    private static final String RECURSIVE = """
            {"$ref":"#/$defs/node","$defs":{"node":{"type":["object","null"],"properties":{
               "number":{"type":"integer","minimum":1},"next":{"$ref":"#/$defs/node"}
            }}}}
            """;
    private static final String APPLICATORS = """
            {"allOf":[{"anyOf":[{"type":"null"},{"type":"integer"}]},
             {"not":{"const":3}}],
             "if":{"type":"integer"},"then":{"minimum":2},"else":{"const":null}}
            """;
    private static final String ONE_OF = """
            {"oneOf":[{"type":"null"},{"type":"integer","minimum":2}]}
            """;
    private static final String DIAGNOSTIC = """
            {"type":"object","properties":{"items":{"type":"array","items":{"type":"integer","minimum":2}}}}
            """;

    @Test
    void directAndDynamicScalarChecksAgreeWithRuntime() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                method("integer", "OptionalInt", NUMBER, "boolean")
                + method("wide", "OptionalLong", NUMBER, "boolean")
                + method("decimal", "OptionalDouble", NUMBER, "boolean")
                + method("nested", "Optional<OptionalInt>", NUMBER, "boolean")
                + method("nil", "Optional<Optional<String>>", NULL, "boolean")
                + method("text", "Optional<? extends String>", TEXT, "boolean")
                + method("dynamic", "Optional<Object>", NUMBER, "boolean")
                + method("raw", "Optional", TEXT, "boolean")
                + method("shapeOnly", "OptionalInt", "{\"minimum\":2}", "boolean")
                + method("applicators", "Optional<OptionalInt>", APPLICATORS, "boolean")
                + method("oneOf", "OptionalInt", ONE_OF, "boolean"));
        assertDirect(result);
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".getAsInt()"), generated);
        assertTrue(generated.contains(".getAsLong()"), generated);
        assertTrue(generated.contains(".getAsDouble()"), generated);
        assertTrue(generated.contains(".orElse(null)"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Object validator = loader.loadClass("fixture.Check_Impl").getConstructor().newInstance();
            compare(validator, "integer", OptionalInt.class, NUMBER,
                    null, OptionalInt.empty(), OptionalInt.of(0), OptionalInt.of(4), OptionalInt.of(8));
            compare(validator, "wide", OptionalLong.class, NUMBER,
                    null, OptionalLong.empty(), OptionalLong.of(2), OptionalLong.of(3));
            compare(validator, "decimal", OptionalDouble.class, NUMBER,
                    null, OptionalDouble.empty(), OptionalDouble.of(4), OptionalDouble.of(4.5));
            compare(validator, "nested", Optional.class, NUMBER,
                    null, Optional.empty(), Optional.of(OptionalInt.empty()), Optional.of(OptionalInt.of(4)));
            compare(validator, "nil", Optional.class, NULL,
                    null, Optional.empty(), Optional.of(Optional.empty()), Optional.of(Optional.of("x")));
            compare(validator, "text", Optional.class, TEXT,
                    null, Optional.empty(), Optional.of("a"), Optional.of("ab"), Optional.of("bc"));
            compare(validator, "dynamic", Optional.class, NUMBER,
                    null, Optional.empty(), Optional.of(OptionalInt.of(4)),
                    Optional.of(Optional.of(OptionalLong.empty())), Optional.of("4"));
            compare(validator, "raw", Optional.class, TEXT,
                    null, Optional.empty(), Optional.of(Optional.of("ab")), Optional.of(OptionalInt.of(1)));
            compare(validator, "shapeOnly", OptionalInt.class, "{\"minimum\":2}",
                    null, OptionalInt.empty(), OptionalInt.of(1), OptionalInt.of(2));
            compare(validator, "applicators", Optional.class, APPLICATORS,
                    null, Optional.empty(), Optional.of(OptionalInt.empty()),
                    Optional.of(OptionalInt.of(1)), Optional.of(OptionalInt.of(2)), Optional.of(OptionalInt.of(3)));
            compare(validator, "oneOf", OptionalInt.class, ONE_OF,
                    null, OptionalInt.empty(), OptionalInt.of(1), OptionalInt.of(2));
        }
    }

    @Test
    void objectArrayReferenceAndDiagnosticPathsRetainContentSemantics() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                method("object", "Optional<Model>", OBJECT, "boolean")
                + method("map", "Optional<Map<String,Object>>", OBJECT, "boolean")
                + method("dynamicObject", "Object", OBJECT, "boolean")
                + method("wrappedDynamicObject", "Optional<Object>", OBJECT, "boolean")
                + method("dynamicCodecObject", "Object",
                        "{\"properties\":{\"timestamp\":{\"type\":\"integer\",\"const\":0},\"id\":{\"type\":\"string\"}}}", "boolean")
                + method("array", "Optional<List<OptionalInt>>", ARRAY, "boolean")
                + method("dynamicArray", "Object", ARRAY, "boolean")
                + method("wrappedDynamicArray", "Optional<Object>", ARRAY, "boolean")
                + method("recursive", "Optional<Node>", RECURSIVE, "boolean")
                + method("require", "Optional<Items>", DIAGNOSTIC, "void"));
        assertDirect(result);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object validator = impl.getConstructor().newInstance();
            Class<?> model = loader.loadClass("fixture.Check$Model");
            Object bean = model.getConstructor().newInstance();
            compare(validator, "object", Optional.class, OBJECT, null, Optional.empty(), Optional.of(bean));
            model.getField("age").set(bean, OptionalInt.empty());
            compare(validator, "object", Optional.class, OBJECT, Optional.of(bean));
            model.getField("age").set(bean, OptionalInt.of(20));
            model.getField("name").set(bean, Optional.of("x"));
            compare(validator, "object", Optional.class, OBJECT, Optional.of(bean));
            model.getField("name").set(bean, Optional.empty());
            compare(validator, "object", Optional.class, OBJECT, Optional.of(bean));

            Map<String,Object> map = new LinkedHashMap<>();
            map.put("name", Optional.empty());
            map.put("age", Optional.of(OptionalInt.of(20)));
            compare(validator, "map", Optional.class, OBJECT, Optional.of(map));
            compare(validator, "dynamicObject", Object.class, OBJECT, Optional.of(Optional.of(map)));
            compare(validator, "wrappedDynamicObject", Optional.class, OBJECT,
                    null, Optional.empty(), Optional.of(Optional.of(map)));
            map.remove("name");
            compare(validator, "wrappedDynamicObject", Optional.class, OBJECT, Optional.of(Optional.of(map)));
            compare(validator, "map", Optional.class, OBJECT, Optional.of(map));
            map.put("name", Optional.of("a"));
            compare(validator, "dynamicObject", Object.class, OBJECT, Optional.of(map));

            List<OptionalInt> good = List.of(OptionalInt.of(2), OptionalInt.empty());
            List<OptionalInt> bad = List.of(OptionalInt.of(1), OptionalInt.empty());
            List<OptionalInt> duplicate = List.of(OptionalInt.empty(), OptionalInt.empty());
            compare(validator, "array", Optional.class, ARRAY, null, Optional.empty(),
                    Optional.of(good), Optional.of(bad), Optional.of(duplicate));
            compare(validator, "dynamicArray", Object.class, ARRAY, Optional.of(good),
                    Optional.of(bad), Optional.of(Arrays.asList(OptionalInt.of(2), 2L, null)));
            compare(validator, "wrappedDynamicArray", Optional.class, ARRAY,
                    null, Optional.empty(), Optional.of(Optional.of(good)),
                    Optional.of(Optional.of(bad)), Optional.of(Optional.of(duplicate)));

            Object codecBean = loader.loadClass("fixture.Check$CodecModel").getConstructor().newInstance();
            compare(validator, "dynamicCodecObject", Object.class,
                    "{\"properties\":{\"timestamp\":{\"type\":\"integer\",\"const\":0},\"id\":{\"type\":\"string\"}}}",
                    Optional.of(Optional.of(codecBean)));

            Class<?> node = loader.loadClass("fixture.Check$Node");
            Object parent = node.getConstructor().newInstance();
            Object child = node.getConstructor().newInstance();
            node.getField("next").set(parent, Optional.of(child));
            compare(validator, "recursive", Optional.class, RECURSIVE, Optional.of(parent), Optional.empty());
            node.getField("number").set(child, OptionalInt.empty());
            compare(validator, "recursive", Optional.class, RECURSIVE, Optional.of(parent));

            Class<?> items = loader.loadClass("fixture.Check$Items");
            Object itemBean = items.getConstructor().newInstance();
            Method require = impl.getMethod("require", Optional.class);
            require.invoke(validator, Optional.of(itemBean));
            items.getField("items").set(itemBean, Optional.of(List.of(OptionalInt.of(2), OptionalInt.of(1))));
            InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                    () -> require.invoke(validator, Optional.of(itemBean)));
            ValidationException error = assertInstanceOf(ValidationException.class, failure.getCause());
            assertEquals("/items/1", error.getResult().getLastError().getInstancePs().rootedPointerExpr());
            assertEquals("minimum", error.getResult().getLastError().getKeyword());
        }
    }

    @Test
    void wrappedBuiltinAndLocalCodecsUseContentPlan() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@ValidJsonSchema(" + JavaWriter.stringLiteral("{\"type\":\"string\",\"format\":\"uuid\"}") + ") "
                + "boolean uuid(Optional<UUID> value, boolean strictFormat); "
                + method("tag", "Optional<Tag>", "{\"type\":[\"string\",\"null\"],\"pattern\":\"^ok$\"}", "boolean"));
        assertDirect(result);
        String source = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(source.contains("TAG.valueToRaw("), source);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object validator = impl.getConstructor().newInstance();
            Method uuid = impl.getMethod("uuid", Optional.class, boolean.class);
            assertEquals(true, uuid.invoke(validator, Optional.of(UUID.randomUUID()), true));
            assertEquals(false, uuid.invoke(validator, Optional.empty(), true));
            Class<?> tag = loader.loadClass("fixture.Extensions$Tag");
            Method validate = impl.getMethod("tag", Optional.class);
            assertEquals(true, validate.invoke(validator, Optional.empty()));
            assertEquals(true, validate.invoke(validator, Optional.of(tag.getConstructor(String.class).newInstance("ok"))));
            assertEquals(false, validate.invoke(validator, Optional.of(tag.getConstructor(String.class).newInstance("bad"))));
        }
    }

    private static String method(String name, String type, String schema, String result) {
        return "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + result + " " + name + "(" + type + " value); ";
    }

    private static NavigatorTestCompiler.Result compile(String methods) throws Exception {
        String extensions = """
                package fixture;
                import org.sjf4j.annotation.node.NodeValue;
                import org.sjf4j.value.ValueCodec;
                public interface Extensions {
                    record Tag(String text) {}
                    @NodeValue(format="plain", defaultCodec=true)
                    ValueCodec<Tag,String> TAG = new ValueCodec.SimpleValueCodec<>(
                            Tag.class, String.class, Tag::text, Tag::new);
                }
                """;
        String source = """
                package fixture;
                import java.util.*;
                import org.sjf4j.annotation.schema.*;
                @CompiledValidator(fallback=false) public interface Check extends Extensions {
                    final class Model {
                        public Optional<String> name = Optional.empty();
                        public OptionalInt age = OptionalInt.of(20);
                    }
                    final class CodecModel {
                        @org.sjf4j.annotation.node.NodeProperty(valueFormat="epochMillis")
                        public java.time.Instant timestamp = java.time.Instant.EPOCH;
                        public Optional<UUID> id = Optional.of(new UUID(0, 0));
                    }
                    final class Node {
                        public OptionalInt number = OptionalInt.of(1);
                        public Optional<Node> next = Optional.empty();
                    }
                    final class Items {
                        public Optional<List<OptionalInt>> items = Optional.of(List.of(OptionalInt.of(2)));
                    }
                """ + methods + "}";
        return NavigatorTestCompiler.compile(Map.of("fixture/Check.java", source,
                "fixture/Extensions.java", extensions), CodegenProcessor.class);
    }

    private static void assertDirect(NavigatorTestCompiler.Result result) throws java.io.IOException {
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(source.contains("SchemaPlan"), source);
    }

    private static void compare(Object validator, String method, Class<?> type,
                                String schema, Object... inputs) throws Exception {
        SchemaPlan runtime = JsonSchema.fromJson(schema).formulate();
        Method direct = validator.getClass().getMethod(method, type);
        for (Object input : inputs) {
            assertEquals(runtime.isValid(input), direct.invoke(validator, input),
                    method + ": " + input);
        }
    }
}
