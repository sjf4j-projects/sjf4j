package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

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
                "package fixture; import org.sjf4j.annotation.binding.*; "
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
                "package fixture; import org.sjf4j.annotation.binding.*; "
                        + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                        + "@Read Model read(String json); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("conflicting @OneOf on creator parameter and field"),
                result.diagnostics());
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
