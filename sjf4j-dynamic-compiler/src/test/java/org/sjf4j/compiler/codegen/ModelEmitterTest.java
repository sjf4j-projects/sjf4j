package org.sjf4j.compiler.codegen;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.compiler.JavaSourceCompiler;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.exception.BindingException;
import org.sjf4j.schema.JsonSchema;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModelEmitterTest {
    private static final String PACKAGE = "org.sjf4j.compiler.model.generated";
    private static final String SCHEMA_RESOURCE = "model-schema.json";

    @Test
    void emitsAndCompilesTypedModelBinderAndValidatorTogether() throws Exception {
        String schema = "{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"name\",\"count\",\"items\",\"open\"],\"properties\":{"
                + "\"name\":{\"type\":\"string\",\"minLength\":2},"
                + "\"count\":{\"type\":\"integer\",\"minimum\":1},"
                + "\"items\":{\"type\":\"array\",\"items\":{\"type\":\"object\","
                + "\"additionalProperties\":false,\"required\":[\"active\"],\"properties\":{\"active\":{\"type\":\"boolean\"}}}},"
                + "\"open\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"},"
                + "\"nullable\":{\"type\":[\"string\",\"null\"]}}}}}";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()),
                PACKAGE, sources);
        sources.put(PACKAGE + ".Reader", "package " + PACKAGE + ";\n"
                + "@org.sjf4j.annotation.binding.CompiledBinder(backend=org.sjf4j.annotation.Backend.SIMPLE,"
                + "exactNumbers=true,allowUnknownProperties=false,allowNullProperties=false)\n"
                + "public interface Reader { @org.sjf4j.annotation.binding.Read "
                + root + " read(String json); }");
        sources.put(PACKAGE + ".Validator", "package " + PACKAGE + ";\n"
                + "@org.sjf4j.annotation.schema.CompiledValidator\n"
                + "public interface Validator { @org.sjf4j.annotation.schema.ValidJsonSchema(ref=\"classpath:/"
                + SCHEMA_RESOURCE + "\") boolean isValid(" + root + " value); }");

        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.singletonMap(SCHEMA_RESOURCE, schema));
        Class<?> model = loader.loadClass(root);
        Class<?> readerType = loader.loadClass(PACKAGE + ".Reader");
        Class<?> validatorType = loader.loadClass(PACKAGE + ".Validator");
        Object reader = CompiledInstances.create(readerType);
        Object validator = CompiledInstances.create(validatorType);
        Method read = readerType.getMethod("read", String.class);
        Method isValid = validatorType.getMethod("isValid", model);

        assertFalse(JsonObject.class.isAssignableFrom(model));
        assertEquals(String.class, property(model, "name").getType());
        assertEquals(Number.class, property(model, "count").getType());
        Field items = property(model, "items");
        assertEquals(List.class, items.getType());
        Class<?> item = (Class<?>) ((ParameterizedType) items.getGenericType()).getActualTypeArguments()[0];
        assertEquals(Boolean.class, property(item, "active").getType());

        Object value = read.invoke(reader, "{\"name\":\"ok\",\"count\":1.0,\"items\":[{\"active\":true}],"
                + "\"open\":{\"id\":\"x\",\"nullable\":null,\"extra\":42}}");
        assertEquals(Boolean.TRUE, isValid.invoke(validator, value));
        JsonObject open = (JsonObject) property(model, "open").get(value);
        assertEquals("x", property(open.getClass(), "id").get(open));
        assertTrue(open.containsKey("nullable"));
        assertNull(open.getNode("nullable"));
        assertTrue(open.containsKey("extra"));

        for (String invalid : new String[]{"{\"items\":[]}", "{\"name\":\"x\",\"items\":[]}",
                "{\"name\":\"ok\",\"items\":[],\"count\":0}", "{\"name\":\"ok\",\"items\":[],\"count\":1.5}"}) {
            assertEquals(Boolean.FALSE, isValid.invoke(validator, read.invoke(reader, invalid)), invalid);
        }
        for (String invalid : new String[]{"{\"name\":null,\"items\":[]}",
                "{\"name\":\"ok\",\"items\":[],\"extra\":1}",
                "{\"name\":\"ok\",\"items\":[{\"extra\":1}]}"}) {
            InvocationTargetException ex = assertThrows(InvocationTargetException.class,
                    () -> read.invoke(reader, invalid));
            assertInstanceOf(BindingException.class, ex.getCause());
        }
        // The typed binder is not a JSON Schema type checker. Coercion and
        // raw-document validation equivalence are addressed separately.
    }

    @Test
    void preservesArbitraryPropertyNamesAsData() throws Exception {
        Map<String, ModelPlan> properties = new LinkedHashMap<>();
        String[] names = {"class", "p0", "a-b", "a_b", "\"\\\n\r\t", "汉字", "\\u000a", "\u0000"};
        for (String name : names) properties.put(name, ModelPlan.STRING);
        ModelPlan plan = ModelPlan.object(false, false, properties);
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelEmitter.emit(plan, PACKAGE, sources);
        Map<String, String> repeated = new LinkedHashMap<>();
        assertEquals(root, ModelEmitter.emit(plan, PACKAGE, repeated));
        assertEquals(sources, repeated);
        Class<?> model = JavaSourceCompiler.compile(root, sources.get(root), Collections.emptyMap());
        for (String name : names) assertEquals(String.class, property(model, name).getType());
    }

    @Test
    void emptyNamesRemainDynamicAndUntypedRootsNeedNoSource() {
        ModelPlan plan = ModelPlanner.plan(JsonSchema.fromJson("{\"type\":\"object\","
                + "\"additionalProperties\":false,\"properties\":{\"\":{\"type\":\"string\"}}}").formulate());
        assertEquals(ModelPlan.Kind.JOJO, plan.kind);
        assertTrue(plan.properties.isEmpty());
        Map<String, String> sources = new LinkedHashMap<>();
        assertEquals("org.sjf4j.JsonObject", ModelEmitter.emit(plan, PACKAGE, sources));
        assertEquals("java.util.List<java.lang.Number>",
                ModelEmitter.emit(ModelPlan.list(ModelPlan.NUMBER, false), PACKAGE, sources));
        assertEquals("java.lang.Object", ModelEmitter.emit(ModelPlan.ANY, PACKAGE, sources));
        assertTrue(sources.isEmpty());
    }

    private static Field property(Class<?> type, String name) {
        for (Field field : type.getFields()) {
            NodeProperty annotation = field.getAnnotation(NodeProperty.class);
            if (annotation != null && name.equals(annotation.value())) return field;
        }
        throw new AssertionError("missing property '" + name + "' on " + type.getName());
    }

    @Test
    void reusesGeneratedTypesForRecursiveReferences() throws Exception {
        String schema = "{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"left\",\"right\"],\"properties\":{\"left\":{\"$ref\":\"#/$defs/node\"},\"right\":{\"$ref\":\"#/$defs/node\"}},"
                + "\"$defs\":{\"node\":{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"next\",\"children\"],\"properties\":{"
                + "\"next\":{\"$ref\":\"#/$defs/node\"},\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#/$defs/node\"}}}}}}";
        ModelPlan plan = ModelPlanner.plan(JsonSchema.fromJson(schema).formulate());
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelEmitter.emit(plan, PACKAGE, sources);
        assertEquals(2, sources.size());
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Class<?> model = loader.loadClass(root);
        Class<?> node = property(model, "left").getType();
        assertSame(node, property(model, "right").getType());
        assertSame(node, property(node, "next").getType());
        assertSame(node, ((ParameterizedType) property(node, "children").getGenericType()).getActualTypeArguments()[0]);
    }

    @Test
    void emitsMutuallyRecursivePojoTypes() throws Exception {
        String schema = "{\"$ref\":\"#/$defs/a\",\"$defs\":{"
                + "\"a\":{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"b\"],"
                + "\"properties\":{\"b\":{\"$ref\":\"#/$defs/b\"}}},"
                + "\"b\":{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"a\"],"
                + "\"properties\":{\"a\":{\"$ref\":\"#/$defs/a\"}}}}}";
        Map<String, String> sources = new LinkedHashMap<>();
        String root = ModelEmitter.emit(ModelPlanner.plan(JsonSchema.fromJson(schema).formulate()), PACKAGE, sources);
        assertEquals(2, sources.size());
        ClassLoader loader = JavaSourceCompiler.compile(sources, Collections.emptyMap());
        Class<?> a = loader.loadClass(root);
        Class<?> b = property(a, "b").getType();
        assertFalse(JsonObject.class.isAssignableFrom(a));
        assertFalse(JsonObject.class.isAssignableFrom(b));
        assertSame(a, property(b, "a").getType());
    }
}
