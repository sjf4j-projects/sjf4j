package org.sjf4j.processor;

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
