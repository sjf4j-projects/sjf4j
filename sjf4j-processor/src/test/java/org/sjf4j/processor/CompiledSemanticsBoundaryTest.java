package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueRegistry;

import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Explicit boundaries that are not implied by ordinary recursive composition. */
class CompiledSemanticsBoundaryTest {

    @Test
    void M02_ignoredPropertySourcesAreExcludedAcrossOperations() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Bean.java", "package fixture; import org.sjf4j.annotation.node.*; "
                + "public final class Bean { public String visible; "
                + "@NodeIgnore public String secret; public transient String temporary; "
                + "@NodeIgnore public static final class Hidden {} "
                + "public Hidden getHidden() { return null; } public void setHidden(Hidden value) {} "
                + "@NodeIgnore public String getPassword() { return \"secret\"; } "
                + "@NodeIgnore public void setPassword(String value) {} }");
        sources.put("fixture/Target.java", "package fixture; public class Target { public String visible, secret, temporary, password; }");
        sources.put("fixture/Binder.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binder { "
                + "@Read Bean read(String json); @Write String write(Bean value); }");
        sources.put("fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper { Target map(Bean value); }");
        sources.put("fixture/Jdbc.java", "package fixture; import org.sjf4j.annotation.mapping.jdbc.*; "
                + "@CompiledJdbcMapper public interface Jdbc { Bean row(java.sql.ResultSet rs); }");
        sources.put("fixture/Check.java", "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral("{\"type\":\"object\",\"required\":[\"visible\"]}")
                + ") boolean visible(Bean value); "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral("{\"type\":\"object\",\"required\":[\"secret\"]}")
                + ") boolean secret(Bean value); }");
        NavigatorTestCompiler.Result result = compile(sources);
        for (String api : new String[]{"Binder", "Mapper", "Jdbc"}) {
            String generated = result.generatedSource("fixture/" + api + "_Impl.java");
            assertTrue(generated.contains("visible"), generated);
            for (String ignored : new String[]{".secret", ".temporary", ".getPassword(", ".setPassword(", ".getHidden(", ".setHidden("}) {
                assertFalse(generated.contains(ignored), generated);
            }
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> bean = loader.loadClass("fixture.Bean");
            Object value = bean.getConstructor().newInstance();
            Object validator = instance(loader, "Check");
            assertEquals(true, call(validator, "visible", bean, value));
            assertEquals(false, call(validator, "secret", bean, value));
        }
        sources.put("fixture/Paths.java", "package fixture; import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface Paths { @GetByPath(\"$.secret\") String secret(Bean value); }");
        NavigatorTestCompiler.Result rejected = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(rejected.success, rejected.diagnostics());
    }

    @Test
    void N08_jajoBindingRejectedButValidationSupported() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Jajo.java",
                "package fixture; public final class Jajo extends org.sjf4j.JsonArray {}");
        for (String method : new String[]{"@Read Jajo read(String json);", "@Write String write(Jajo value);"}) {
            sources.put("fixture/Binding.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binding { " + method + " }");
            NavigatorTestCompiler.Result rejected = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertFalse(rejected.success, rejected.diagnostics());
            assertTrue(rejected.diagnostics().contains("ARRAY_JAJO"), rejected.diagnostics());
        }
        sources.remove("fixture/Binding.java");
        sources.put("fixture/Check.java", "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator public interface Check { @ValidJsonSchema("
                + JavaWriter.stringLiteral("{\"type\":\"array\",\"minItems\":1}")
                + ") boolean valid(Jajo value); }");
        NavigatorTestCompiler.Result result = compile(sources);
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains("private static final class SchemaPlan"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Jajo");
            org.sjf4j.JsonArray value = (org.sjf4j.JsonArray) type.getConstructor().newInstance();
            Object check = instance(loader, "Check");
            assertEquals(false, call(check, "valid", type, value));
            value.add("one");
            assertEquals(true, call(check, "valid", type, value));
        }
    }

    @Test
    void B02_unknownRawShapeDelegatesOneOfNotItsParent() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java", "package fixture; public record Token(long value) {}");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; import org.sjf4j.annotation.node.NodeValue; "
                        + "public interface Codecs { "
                        + "@NodeValue ValueCodec<Token,String> TEXT = new ValueCodec.SimpleValueCodec<>("
                        + "Token.class,String.class,t -> \"t\"+t.value(),s -> new Token(Long.parseLong(s.substring(1)))); "
                        + "@NodeValue(format=\"number\") ValueCodec<Token,Long> NUMBER = new ValueCodec.SimpleValueCodec<>("
                        + "Token.class,Long.class,Token::value,Token::new); }");
        sources.put("fixture/Envelope.java", "package fixture; import org.sjf4j.annotation.node.*; "
                + "public class Envelope { public int before; "
                + "@OneOf(cases={@OneOfCase(type=Token.class),@OneOfCase(type=Boolean.class)}) public Object choice; "
                + "public int after; }");
        sources.put("fixture/Binding.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binding extends Codecs { "
                + "@Read Envelope read(String json); }");
        NavigatorTestCompiler.Result result = compile(sources);
        String generated = result.generatedSource("fixture/Binding_Impl.java");
        assertTrue(generated.contains("OneOfIO.readOneOf("), generated);
        assertFalse(generated.contains("switch (jsonType)"), generated);
        assertFalse(generated.contains("StreamingIO.readNode("), generated);
        assertTrue(generated.contains(".before ="), generated);
        assertTrue(generated.contains(".after ="), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            // The entire shape table uses Runtime metadata, not the local formats.
            Class<?> token = loader.loadClass("fixture.Token");
            assertNull(ValueRegistry.resolve(token));
            ValueRegistry.register((ValueCodec<?, ?>) loader.loadClass("fixture.Codecs").getField("TEXT").get(null),
                    "", false);
            Object binder = instance(loader, "Binding");
            for (String input : new String[]{"\"t42\"", "true"}) {
                Object envelope = call(binder, "read", String.class,
                        "{\"before\":1,\"choice\":" + input + ",\"after\":2}");
                assertEquals(1, field(envelope, "before"));
                assertEquals(2, field(envelope, "after"));
                Object choice = field(envelope, "choice");
                assertEquals(input.equals("true") ? Boolean.TRUE : token.getConstructor(long.class).newInstance(42L),
                        choice);
            }
        }
    }

    @Test
    void B06_B08_keyAndParentFallbackHaveDifferentBoundaries() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Parent.java", "package fixture; import org.sjf4j.annotation.node.*; "
                + "public class Parent { public String kind; "
                + "@OneOf(scope=OneOf.Scope.PARENT,discriminatorKey=\"kind\","
                + "cases=@OneOfCase(type=org.sjf4j.processor.SemanticsModels.Row.class,when=\"row\")) "
                + "public Object child; }");
        sources.put("fixture/Root.java", "package fixture; import org.sjf4j.processor.SemanticsModels.KeyChoice; "
                + "public class Root { public int before; public Parent parent; public KeyChoice choice; public int after; }");
        sources.put("fixture/Binding.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binding { @Read Root read(String json); }");
        NavigatorTestCompiler.Result result = compile(sources);
        String generated = result.generatedSource("fixture/Binding_Impl.java");
        assertTrue(generated.contains("StreamingIO.readNode("), generated);
        assertTrue(generated.contains("Parent.class"), generated);
        assertTrue(generated.contains("OneOfIO.readOneOf("), generated);
        assertFalse(generated.contains(".child ="), generated);
        assertTrue(generated.contains(".before ="), generated);
        assertTrue(generated.contains(".after ="), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Object binder = instance(loader, "Binding");
            String json = "{\"before\":1,\"parent\":{\"child\":{\"id\":7,\"name\":\"Ada\"},\"kind\":\"row\"},"
                    + "\"choice\":{\"name\":\"selected\",\"kind\":\"named\"},\"after\":2}";
            Object root = call(binder, "read", String.class, json);
            assertEquals(1, field(root, "before"));
            assertEquals(2, field(root, "after"));
            assertEquals(7, assertInstanceOf(SemanticsModels.Row.class, field(field(root, "parent"), "child")).id);
            assertEquals("selected", assertInstanceOf(SemanticsModels.Named.class, field(root, "choice")).name);
        }
    }

    @Test
    void X07_memberOneOfDoesNotSelectMapperOrJdbcSubtype() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Source.java", "package fixture; public class Source { public Object value; }");
        sources.put("fixture/Target.java", "package fixture; import org.sjf4j.annotation.node.*; "
                + "public class Target { @OneOf(cases=@OneOfCase(type=String.class)) public Object value; }");
        sources.put("fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper { Target map(Source value); }");
        sources.put("fixture/Column.java", "package fixture; import org.sjf4j.processor.SemanticsModels.KeyChoice; "
                + "public class Column { public KeyChoice value; }");
        sources.put("fixture/Jdbc.java", "package fixture; import org.sjf4j.annotation.mapping.jdbc.*; "
                + "@CompiledJdbcMapper public interface Jdbc { Column row(java.sql.ResultSet rs); }");
        NavigatorTestCompiler.Result result = compile(sources);
        String mapping = result.generatedSource("fixture/Mapper_Impl.java");
        assertFalse(mapping.contains("OneOfIO"), mapping);
        assertFalse(mapping.contains("NodeMapper."), mapping);
        String jdbc = result.generatedSource("fixture/Jdbc_Impl.java");
        assertTrue(jdbc.contains(".getObject("), jdbc);
        assertTrue(jdbc.contains("KeyChoice.class"), jdbc);
        assertFalse(jdbc.contains("NodeMapper."), jdbc);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> source = loader.loadClass("fixture.Source");
            Object value = source.getConstructor().newInstance();
            Object raw = Map.of("not", "a String");
            source.getField("value").set(value, raw);
            Object target = call(instance(loader, "Mapper"), "map", source, value);
            assertSame(raw, field(target, "value"));
        }

        // A polymorphic row interface needs an explicit mapping creator.
        sources.put("fixture/Jdbc.java", "package fixture; import org.sjf4j.annotation.mapping.jdbc.*; "
                + "import org.sjf4j.processor.SemanticsModels.KeyChoice; "
                + "@CompiledJdbcMapper public interface Jdbc { KeyChoice row(java.sql.ResultSet rs); }");
        NavigatorTestCompiler.Result rejected = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(rejected.success, rejected.diagnostics());
        assertTrue(rejected.diagnostics().contains("requires @MappingCreator"), rejected.diagnostics());
    }

    @Test
    void X18_runtimeOnlyCodecDoesNotReclassifyCompiledPojo() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java", "package fixture; public final class Token { public String text; }");
        sources.put("fixture/RuntimeCodecs.java", "package fixture; import org.sjf4j.value.ValueCodec; "
                + "public interface RuntimeCodecs { ValueCodec<Token,String> TOKEN = new ValueCodec.SimpleValueCodec<>("
                + "Token.class,String.class,t -> \"runtime:\"+t.text,s -> { Token t = new Token(); t.text=s; return t; }); }");
        sources.put("fixture/Binding.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binding { "
                + "@Read Token read(String json); @Write String typed(Token value); @Write String dynamic(Object value); }");
        sources.put("fixture/Paths.java", "package fixture; import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface Paths { @GetByPath(\"$.text\") String text(Token value); }");
        sources.put("fixture/Copy.java", "package fixture; public final class Copy { public String text; }");
        sources.put("fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper { Copy copy(Token value); }");
        sources.put("fixture/Check.java", "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator public interface Check { @ValidJsonSchema("
                + JavaWriter.stringLiteral("{\"type\":\"string\"}") + ") boolean dynamic(Object value); }");
        NavigatorTestCompiler.Result result = compile(sources);
        String binding = result.generatedSource("fixture/Binding_Impl.java");
        assertTrue(binding.contains(".text ="), binding);
        assertFalse(binding.contains("RuntimeCodecs.TOKEN"), binding);
        String paths = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(paths.contains(".text"), paths);
        assertFalse(paths.contains("NodeWalker.getInObject("), paths);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> token = loader.loadClass("fixture.Token");
            Object binder = instance(loader, "Binding");
            Object value = call(binder, "read", String.class, "{\"text\":\"abc\"}");
            assertNull(ValueRegistry.resolve(token));
            ValueRegistry.register((ValueCodec<?, ?>) loader.loadClass("fixture.RuntimeCodecs").getField("TOKEN").get(null),
                    "", false);
            assertEquals("{\"text\":\"abc\"}", call(binder, "typed", token, value));
            assertEquals("\"runtime:abc\"", call(binder, "dynamic", Object.class, value));
            assertEquals("\"runtime:abc\"", new Jackson2Binder().writeNodeAsString(value));
            assertEquals("abc", call(instance(loader, "Paths"), "text", token, value));
            assertEquals("abc", field(call(instance(loader, "Mapper"), "copy", token, value), "text"));
            assertEquals(true, call(instance(loader, "Check"), "dynamic", Object.class, value));
        }
    }


    @Test
    void X18_runtimeOnlyExternalAdapterDoesNotReclassifyCompiledPojo() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        String nodeImport = "package fixture; import org.sjf4j.processor.RuntimeOnlyExternalProvider.Node; ";
        sources.put("fixture/Copy.java", "package fixture; public final class Copy { public String text; }");
        sources.put("fixture/Paths.java", nodeImport + """
                import org.sjf4j.annotation.path.*;
                @CompiledNavigator public interface Paths {
                    @GetByPath("$.text") String typed(Node value);
                    @GetByPath("$.text") Object dynamic(Object value);
                }
                """);
        sources.put("fixture/Mapper.java", nodeImport + """
                import org.sjf4j.annotation.mapping.*;
                @CompiledMapper public interface Mapper {
                    Copy typed(Node value);
                    Copy dynamic(Object value);
                }
                """);
        String typedSchema = "{\"type\":\"object\",\"properties\":{\"text\":{\"const\":\"declared\"}}}";
        String dynamicSchema = "{\"type\":\"object\",\"required\":[\"text\"],"
                + "\"properties\":{\"text\":{\"const\":\"runtime:declared\"}}}";
        sources.put("fixture/Check.java", nodeImport + "import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(typedSchema) + ") boolean typed(Node value); "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(dynamicSchema) + ") boolean dynamic(Object value); }");

        NavigatorTestCompiler.Result result = compile(sources);
        String paths = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(paths.contains(".text"), paths);
        assertTrue(paths.contains("NodeWalker.tryGetInObject("), paths);
        String mapping = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(mapping.contains(".text"), mapping);
        assertTrue(mapping.contains("NodeWalker.getInObject("), mapping);
        String check = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(check.contains("private static final class SchemaPlan"), check);
        assertTrue(check.contains(".text"), check);

        RuntimeOnlyExternalProvider.Node value = new RuntimeOnlyExternalProvider.Node("declared");
        assertNotNull(org.sjf4j.external.ExternalRegistry.resolve(value.getClass()));
        assertEquals("runtime:declared", org.sjf4j.Nodes.getInObject(value, "text"));
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Object navigator = instance(loader, "Paths");
            assertEquals("declared", call(navigator, "typed", value.getClass(), value));
            assertEquals("runtime:declared", call(navigator, "dynamic", Object.class, value));
            Object mapper = instance(loader, "Mapper");
            assertEquals("declared", field(call(mapper, "typed", value.getClass(), value), "text"));
            assertEquals("runtime:declared", field(call(mapper, "dynamic", Object.class, value), "text"));
            Object validator = instance(loader, "Check");
            assertEquals(true, call(validator, "typed", value.getClass(), value));
            assertEquals(true, call(validator, "dynamic", Object.class, value));
            assertFalse(org.sjf4j.schema.JsonSchema.fromJson(typedSchema).formulate().isValid(value));
            assertTrue(org.sjf4j.schema.JsonSchema.fromJson(dynamicSchema).formulate().isValid(value));
        }
    }

    private static NavigatorTestCompiler.Result compile(Map<String, String> sources) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        return result;
    }

    private static Object instance(ClassLoader loader, String name) throws Exception {
        return loader.loadClass("fixture." + name + "_Impl").getConstructor().newInstance();
    }

    private static Object call(Object owner, String method, Class<?> type, Object value) throws Exception {
        return owner.getClass().getMethod(method, type).invoke(owner, value);
    }

    private static Object field(Object owner, String name) throws Exception {
        return owner.getClass().getField(name).get(owner);
    }
}
