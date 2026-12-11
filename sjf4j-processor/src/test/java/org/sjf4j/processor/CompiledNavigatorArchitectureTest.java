package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Generated-source regression for Navigator compiler and emitter boundaries. */
class CompiledNavigatorArchitectureTest {

    @Test
    void emitsDirectAccessAndPreviouslySelectedEnsureConstructors() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java",
                "package fixture; import java.util.*; public class Model { "
                        + "public List<Map<String,String>> items; "
                        + "public LinkedList<String> names; "
                        + "public Child child; "
                        + "public static class Child { public String name; } }",
                "fixture/Paths.java",
                "package fixture; import org.sjf4j.annotation.path.*; "
                        + "@CompiledNavigator public interface Paths { "
                        + "@GetByPath(\"$.items[0].name\") String get(Model root); "
                        + "@PutByPath(\"$.items[0].name\") String put(Model root, String value); "
                        + "@EnsurePutByPath(\"$.items[+].name\") String append(Model root, String value); "
                        + "@EnsurePutByPath(\"$.names[0]\") String ensureList(Model root, String value); "
                        + "@EnsurePutByPath(\"$.child.name\") String ensureChild(Model root, String value); "
                        + "}"), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String source = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(source.contains("new ArrayList<>()"), source);
        assertTrue(source.contains("new LinkedHashMap<>()"), source);
        assertTrue(source.contains("new LinkedList<>()"), source);
        assertTrue(source.contains("new Model.Child()") || source.contains("new Child()"), source);
        assertTrue(source.contains(".get(\"name\")"), source);
        assertTrue(source.contains(".put(\"name\", value)"), source);
        assertTrue(source.contains(".add("), source);
        assertTrue(source.contains(".name = value"), source);
        assertFalse(source.contains("PathCompiler"), source);
        assertFalse(source.contains("PathPlan"), source);
        assertFalse(source.contains("NodeWalker"), source);
    }

    @Test
    void preservesFindTraversalAndRegexSpecializations() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Item.java",
                "package fixture; public record Item(String name, String pattern) {}",
                "fixture/OpenItem.java",
                "package fixture; public class OpenItem { public String name; }",
                "fixture/Paths.java",
                "package fixture; import java.util.*; import org.sjf4j.annotation.path.*; "
                        + "@CompiledNavigator public interface Paths { "
                        + "@FindByPath(\"$.*\") List<String> values(Map<String,String> root); "
                        + "@FindByPath(\"$[::-1]\") List<String> reverse(List<String> root); "
                        + "@FindByPath(\"$.*\") List<String> array(String[] root); "
                        + "@FindByPath(\"$[?(match(@.name, @.pattern))]\") List<Item> typed(List<Item> root); "
                        + "@FindByPath(\"$[?(match(@.name, 'a'))]\") List<OpenItem> guarded(List<OpenItem> root); "
                        + "@FindByPath(\"$.*\") List<Object> dynamic(Object root); "
                        + "}"), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String source = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(source.contains("root.values()"), source);
        assertTrue(source.contains(".listIterator("), source);
        assertTrue(source.contains("root.length"), source);
        assertTrue(source.contains("FunctionRegistry.compileRegex("), source);
        assertTrue(source.contains(".matches(text)"), source);
        assertTrue(source.contains(".getClass() != OpenItem.class")
                || source.contains(".getClass() != fixture.OpenItem.class"), source);
        assertTrue(source.contains("FunctionRegistry.match("), source);
        assertTrue(source.contains("NodeWalker.forEachObject("), source);
        assertTrue(source.contains("NodeWalker.forEachArray("), source);
        assertFalse(source.contains(".evalTruth("), source);
        assertFalse(source.contains("FindPlan"), source);
        assertFalse(source.contains("FilterPlan"), source);
    }

}
