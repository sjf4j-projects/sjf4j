package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;

import java.net.URLClassLoader;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class CompiledConstructionValidationTest {

    private static NavigatorTestCompiler.Result compile(String declarations, String method) throws Exception {
        return NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java", "package fixture; import java.util.*; "
                        + "import org.sjf4j.annotation.mapping.*; "
                        + "@CompiledMapper public interface Mapper { "
                        + declarations + method + " }"), CodegenProcessor.class);
    }

    @Test
    void incompatibleDefaultImplementationsFailBeforeEmission() throws Exception {
        for (String method : List.of(
                "SortedSet<String> map(List<String> source);",
                "SortedMap<String,Long> map(Map<String,Integer> source);",
                "CustomList<String> map(List<String> source);")) {
            NavigatorTestCompiler.Result result = compile(
                    "interface CustomList<T> extends List<T> {} ", method);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("default container implementation"), result.diagnostics());
            assertTrue(result.diagnostics().contains("is not assignable to target type"), result.diagnostics());
        }
    }

    @Test
    void concreteContainersRequireAccessibleNoArgsConstruction() throws Exception {
        for (String constructor : List.of("private Target() {}", "public Target(int capacity) {}")) {
            NavigatorTestCompiler.Result result = compile(
                    "class Target extends ArrayList<String> { " + constructor + " } ",
                    "Target map(List<String> source);");
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("must have an accessible no-arg constructor"),
                    result.diagnostics());
        }
    }

    @Test
    void existingSortedMapDoesNotNeedDefaultImplementation() throws Exception {
        NavigatorTestCompiler.Result result = compile("",
                "void update(SortedMap<String,Long> target, Map<String,Integer> source);");
        assertTrue(result.success, result.diagnostics());
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = impl.getConstructor().newInstance();
            SortedMap<String, Long> target = new TreeMap<>();
            impl.getMethod("update", SortedMap.class, Map.class)
                    .invoke(mapper, target, Map.of("x", 2));
            assertEquals(Map.of("x", 2L), target);
        }
    }

    @Test
    void checkedCreatorExceptionsRespectGeneratedInvocationBoundary() throws Exception {
        String declarations = "record Source(String name) {} "
                + "class Target { public String name; public Target() throws java.io.IOException {} } ";
        NavigatorTestCompiler.Result rejected = compile(declarations, "Target map(Source source);");
        assertFalse(rejected.success, rejected.diagnostics());
        assertTrue(rejected.diagnostics().contains("creator declares unsupported checked exception java.io.IOException"),
                rejected.diagnostics());
        NavigatorTestCompiler.Result accepted = compile(declarations,
                "Target map(Source source) throws java.io.IOException;");
        assertTrue(accepted.success, accepted.diagnostics());

        NavigatorTestCompiler.Result nested = compile(declarations
                        + "record From(Source child) {} record To(Target child) {} ",
                "To map(From source) throws java.io.IOException;");
        assertFalse(nested.success, nested.diagnostics());
        assertTrue(nested.diagnostics().contains("creator declares unsupported checked exception java.io.IOException"),
                nested.diagnostics());
    }

    @Test
    void ensureRejectsCheckedConstructorBeforeEmission() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java", "package fixture; import org.sjf4j.annotation.path.*; "
                        + "@CompiledNavigator public interface Paths { "
                        + "class Root { public Child child; } "
                        + "class Child { public String name; public Child() throws java.io.IOException {} } "
                        + "@EnsurePutByPath(\"$.child.name\") String put(Root root, String value); }"),
                CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("creator declares unsupported checked exception java.io.IOException"),
                result.diagnostics());
    }

    @Test
    void binderRejectsCreatorOutsideHelperThrowsBoundary() throws Exception {
        String prefix = "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                + "@Read Target read(String json); "
                + "class Target { public String name; public Target() throws ";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", prefix + "java.sql.SQLException {} } }"), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("creator declares unsupported checked exception java.sql.SQLException"),
                result.diagnostics());
        NavigatorTestCompiler.Result accepted = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", prefix + "java.io.IOException {} } }"), CodegenProcessor.class);
        assertTrue(accepted.success, accepted.diagnostics());
    }

    @Test
    void rejectsNonStaticInnerPojoBeforeEmission() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Outer.java", "package fixture; public class Outer { "
                        + "public class Target { public String name; public Target() {} } }",
                "fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                        + "@CompiledMapper public interface Mapper { "
                        + "record Source(String name) {} Outer.Target map(Source source); }"),
                CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("is a non-static inner class"), result.diagnostics());
    }
}
