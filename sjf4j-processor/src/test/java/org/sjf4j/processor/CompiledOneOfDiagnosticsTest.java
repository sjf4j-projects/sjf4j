package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.net.URLClassLoader;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOneOfDiagnosticsTest {

    private static NavigatorTestCompiler.Result compile(String backend, String annotation,
                                                        String fieldType, String extra, boolean write)
            throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Model.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                        + "public class Model { " + annotation + " public " + fieldType + " value; "
                        + "public static class Dog { public String name; } "
                        + "public static class Cat { public int lives; } "
                        + extra + " }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                        + "@CompiledBinder(backend=Backend." + backend + ") public interface Binder { "
                        + (write ? "@Write String write(Model value);" : "@Read Model read(String json);")
                        + " }");
        return NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
    }

    private static void invalid(String annotation, String fieldType, String extra, String diagnostic)
            throws Exception {
        for (String backend : new String[]{"JACKSON2", "SIMPLE"}) {
            NavigatorTestCompiler.Result result = compile(backend, annotation, fieldType, extra, false);
            assertFalse(result.success, backend);
            assertTrue(result.diagnostics().contains(diagnostic), backend + ": " + result.diagnostics());
        }
    }

    @Test
    void rejectsInvalidCasesBeforeSelectingReadStrategy() throws Exception {
        invalid("@OneOf(cases={})", "Object", "", "empty cases");
        invalid("@OneOf(discriminatorKey=\"kind\", discriminatorPath=\"$.kind\","
                        + "cases=@OneOfCase(type=Dog.class,when=\"dog\"))",
                "Object", "", "mutually exclusive");
        invalid("@OneOf(cases=@OneOfCase(type=String.class))", "String", "", "must differ");
        invalid("@OneOf(cases=@OneOfCase(type=Dog.class))", "String", "", "not assignable");
        invalid("@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=String.class,when=\"s\"))",
                "Object", "", "requires a POJO case");
        invalid("@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=Dog.class))",
                "Object", "", "empty when");
        invalid("@OneOf(discriminatorPath=\"$.kind\",cases={@OneOfCase(type=Dog.class,when=\"same\"),"
                        + "@OneOfCase(type=Cat.class,when=\"same\")})",
                "Object", "", "duplicate discriminator value");
        invalid("@OneOf(cases={@OneOfCase(type=Integer.class),@OneOfCase(type=Long.class)})",
                "Object", "", "duplicate raw JsonType NUMBER");
        invalid("@OneOf(scope=OneOf.Scope.ROOT,cases=@OneOfCase(type=Dog.class))",
                "Object", "", "ROOT is unsupported");
        invalid("@OneOf(scope=OneOf.Scope.PARENT,discriminatorPath=\"$.kind\","
                        + "cases=@OneOfCase(type=Dog.class,when=\"dog\"))",
                "Object", "", "PARENT requires a property with discriminatorKey");
    }

    @Test
    void rejectsNestedDeclarationAndDirectParentEvenWithRuntimeFallback() throws Exception {
        String annotation = "@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=Nested.class,when=\"n\"))";
        invalid(annotation, "Object",
                "@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=Child.class,when=\"c\"))"
                        + "public static class Nested {} public static class Child extends Nested {}",
                "case type declares @OneOf");
        String inherited = "public static class Parent { @OneOf(scope=OneOf.Scope.PARENT,"
                + "discriminatorKey=\"foodKind\",cases=@OneOfCase(type=Dog.class,when=\"d\"))"
                + "private Object food; } public static class Nested extends Parent {}";
        invalid(annotation, "Object", inherited, "case type contains a PARENT @OneOf property");
        NavigatorTestCompiler.Result write = compile("SIMPLE", annotation, "Object", inherited, true);
        assertFalse(write.success);
        assertTrue(write.diagnostics().contains("case type contains a PARENT @OneOf property"),
                write.diagnostics());
    }

    @Test
    void validatesParentDeclarationBeforeWholePojoFallback() throws Exception {
        invalid("@OneOf(scope=OneOf.Scope.PARENT,discriminatorKey=\"kind\",cases={})",
                "Object", "", "empty cases");
    }

    @Test
    void rejectsConflictingCreatorAndFieldOneOf() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Model.java",
                "package fixture; import org.sjf4j.annotation.node.*; public class Model { "
                        + "@OneOf(cases=@OneOfCase(type=String.class)) public final Object value; "
                        + "@NodeCreator public Model(@NodeProperty(\"value\") "
                        + "@OneOf(cases=@OneOfCase(type=Integer.class)) Object value) { this.value=value; } }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                        + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                        + "@Read Model read(String json); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("conflicting @OneOf on creator parameter and field"),
                result.diagnostics());
    }

    private static Map<String, String> choice(String annotation) {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Choice.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                        + annotation + " public interface Choice { "
                        + "final class A implements Choice { public String name; } "
                        + "final class B implements Choice { public int count; } }");
        return sources;
    }

    @Test
    void mapperRejectsInvalidDispatchDeclarationsBeforeRuntimeFallback() throws Exception {
        for (String[] invalid : new String[][]{
                {"@OneOf(cases={})", "empty cases"},
                {"@OneOf(cases={@OneOfCase(type=A.class),@OneOfCase(type=B.class)})",
                        "duplicate raw JsonType OBJECT"},
                {"@OneOf(discriminatorKey=\"kind\",cases={@OneOfCase(type=A.class,when=\"a\"),"
                        + "@OneOfCase(type=B.class,when=\"a\")})", "duplicate discriminator value"}
        }) {
            // Qualify nested class names in the type annotation.
            Map<String, String> sources = choice(invalid[0].replace("type=A.class", "type=Choice.A.class")
                    .replace("type=B.class", "type=Choice.B.class"));
            sources.put("fixture/Mapper.java",
                    "package fixture; import org.sjf4j.annotation.mapping.*; "
                            + "@CompiledMapper public interface Mapper { Choice map(java.util.Map<String,Object> raw); }");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains(invalid[1]), result.diagnostics());
        }
    }

    @Test
    void mapperReuseDoesNotConsumeOneOfDeclaration() throws Exception {
        Map<String, String> sources = choice("@OneOf(cases={})");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.*; "
                        + "@CompiledMapper public interface Mapper { Choice copy(Choice value); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertFalse(generated.contains("NodeMapper.to("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> choice = loader.loadClass("fixture.Choice");
            Object value = loader.loadClass("fixture.Choice$A").getConstructor().newInstance();
            Object mapper = loader.loadClass("fixture.Mapper_Impl").getConstructor().newInstance();
            assertSame(value, mapper.getClass().getMethod("copy", choice).invoke(mapper, value));
        }
    }

    @Test
    void validatorDoesNotSpecializeFromInvalidJavaDispatchMetadata() throws Exception {
        Map<String, String> sources = choice("@OneOf(discriminatorKey=\"kind\","
                + "cases={@OneOfCase(type=Choice.A.class,when=\"a\"),"
                + "@OneOfCase(type=Choice.B.class,when=\"a\")})");
        String schema = "{\"oneOf\":[{\"type\":\"object\",\"required\":[\"name\"]},"
                + "{\"type\":\"object\",\"required\":[\"count\"]}]}";
        sources.put("fixture/Validator.java",
                "package fixture; import org.sjf4j.annotation.schema.*; "
                        + "@CompiledValidator public interface Validator { @ValidJsonSchema("
                        + JavaWriter.stringLiteral(schema) + ") boolean valid(Choice value); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Validator_Impl.java");
        assertFalse(generated.contains("getClass() =="), generated);
        assertTrue(generated.contains("matchCount"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> choice = loader.loadClass("fixture.Choice");
            Class<?> subtype = loader.loadClass("fixture.Choice$A");
            Object value = subtype.getConstructor().newInstance();
            subtype.getField("name").set(value, "valid");
            Object validator = loader.loadClass("fixture.Validator_Impl").getConstructor().newInstance();
            assertEquals(true, validator.getClass().getMethod("valid", choice).invoke(validator, value));
        }
    }

    @Test
    void nonFinalSubtypeWithSeveralConstructorsUsesNormalCreatorRules() throws Exception {
        String annotation = "@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=Choice.class,when=\"c\"))";
        NavigatorTestCompiler.Result result = compile("JACKSON2", annotation, "Object",
                "public static class Choice { public int n; public Choice() {} public Choice(int n) { this.n=n; } }",
                false);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(generated.contains("ChoiceContent"), generated);
    }

    @Test
    void keyDispatchPreflightUsesAllResolvedPropertyAliases() throws Exception {
        String annotation = "@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=Choice.class,when=\"c\"))";
        // The setter has a different alias. The getter's alias still belongs
        // to the input property family and conflicts with the discriminator.
        String subtype = "public static class Choice { private String label; "
                + "@NodeProperty(aliases=\"kind\") public String getLabel() { return label; } "
                + "@NodeProperty(aliases=\"other\") public void setLabel(String v) { label=v; } }";
        NavigatorTestCompiler.Result conflict = compile("JACKSON2", annotation, "Object", subtype, false);
        assertTrue(conflict.success, conflict.diagnostics());
        String fallback = conflict.generatedSource("fixture/Binder_Impl.java");
        assertTrue(fallback.contains("OneOfIO.readOneOf"), fallback);
        assertFalse(fallback.contains("ChoiceContent"), fallback);

        NavigatorTestCompiler.Result ordinary = compile("JACKSON2", annotation, "Object",
                subtype.replace("aliases=\"kind\"", "aliases=\"labelAlias\""), false);
        assertTrue(ordinary.success, ordinary.diagnostics());
        String direct = ordinary.generatedSource("fixture/Binder_Impl.java");
        assertTrue(direct.contains("ChoiceContent"), direct);
        assertFalse(direct.contains("OneOfIO.readOneOf"), direct);
    }

    @Test
    void propertyResolverRejectsConflictingCodecOptions() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Bean.java", "package fixture; import org.sjf4j.annotation.node.*; "
                + "public class Bean { private java.time.Instant when; "
                + "@NodeProperty(valueFormat=\"epochMillis\") public java.time.Instant getWhen() { return when; } "
                + "@NodeProperty(valueFormat=\"\") public void setWhen(java.time.Instant v) { when=v; } }");
        sources.put("fixture/Binder.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { @Read Bean read(String json); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("conflicting valueFormat for property 'when'"), result.diagnostics());
    }

    @Test
    void compilesNestedCurrentAndComplexProperties() throws Exception {
        String annotation = "@OneOf(discriminatorKey=\"kind\",cases=@OneOfCase(type=Choice.class,when=\"c\"))";
        NavigatorTestCompiler.Result result = compile("JACKSON2", annotation, "Object",
                "public static class Choice { public java.util.List<String> tags; "
                        + "@OneOf(cases=@OneOfCase(type=String.class)) public Object nested; }", false);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(generated.contains("ChoiceContent"), generated);
        assertTrue(generated.contains("NodeMapper.convert"), generated);
        assertTrue(generated.contains("OneOfIO.convertRawOneOf"), generated);
        assertFalse(generated.contains("OneOfIO.readOneOf"), generated);
    }
}
