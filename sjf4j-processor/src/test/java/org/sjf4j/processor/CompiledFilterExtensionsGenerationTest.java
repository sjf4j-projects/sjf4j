package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.net.URLClassLoader;

import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueRegistry;

import static org.junit.jupiter.api.Assertions.*;

class CompiledFilterExtensionsGenerationTest {
    @Test
    void compilesRegexMembershipAndFunctionCallsWithoutFilterExprEvaluation() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Item.java", "package fixture; public record Item("
                + "String name, java.util.List<String> tags, int age) {}");
        sources.put("fixture/Root.java", "package fixture; public record Root("
                + "java.util.List<Item> items) {}");
        sources.put("fixture/Paths.java", "package fixture; import java.util.List;"
                + "import org.sjf4j.annotation.path.*;"
                + "@CompiledNavigator public interface Paths {"
                + "@FindByPath(\"$.items[?(@.name =~ /al/i)].name\") "
                + "List<String> regex(Root root);"
                + "@FindByPath(\"$.items[?(@.name in ['Alice', 'Bob'])].name\") "
                + "List<String> members(Root root);"
                + "@FindByPath(\"$.items[?(@.name nin ['Alice'])].name\") "
                + "List<String> nonMembers(Root root);"
                + "@FindByPath(\"$.items[?(@.name in [null])].name\") "
                + "List<String> singletonNull(Root root);"
                + "@FindByPath(\"$.items[?(length(@.tags) >= 2)].name\") "
                + "List<String> length(Root root);"
                + "@FindByPath(\"$.items[?(match(@.name, '^A.*'))].name\") "
                + "List<String> match(Root root);"
                + "@FindByPath(\"$.items[?(search(@.name, 'li'))].name\") "
                + "List<String> search(Root root);"
                + "@FindByPath(\"$.items[?(value(@.age) > 18)].name\") "
                + "List<String> value(Root root);"
                + "}");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String generated = compiled.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains("FILTER_REGEX"), generated);
        assertTrue(generated.contains("RegexEngine.DEFAULT.create("), generated);
        assertTrue(generated.contains("FunctionRegistry.compileRegex("), generated);
        assertTrue(generated.contains(".matches(text)"), generated);
        assertTrue(generated.contains(".find(text)"), generated);
        assertFalse(generated.contains("Pattern.compile("), generated);
        assertFalse(generated.contains("FunctionRegistry.invoke(\"match\""), generated);
        assertFalse(generated.contains("FunctionRegistry.invoke(\"search\""), generated);
        assertTrue(generated.contains("FILTER_ARRAY"), generated);
        assertTrue(generated.contains("Collections.unmodifiableList("), generated);
        assertTrue(generated.contains("Arrays.asList(new Object[] {null})"), generated);
        assertTrue(generated.contains("FunctionRegistry.invoke("), generated);
        assertTrue(generated.contains("FILTER_NO_ARGS"), generated);
        assertTrue(generated.contains("FilterExpr.compare("), generated);
        assertFalse(generated.contains(".evalTruth("), generated);
        assertFalse(generated.contains("FIND_FILTER"), generated);
    }

    @Test
    void defaultGuardRejectsStaticPatternsDuringProcessing() throws Exception {
        String source = "package fixture; import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface Paths { "
                + "@FindByPath(\"$[?@ =~ /(a+)+/]\") java.util.List<Object> find(Object root); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                java.util.Map.of("fixture/Paths.java", source), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("nested unbounded quantifiers"), result.diagnostics());
        source = source.replace("interface Paths {", "interface Paths { "
                + "org.sjf4j.regex.RegexEngine ENGINE = org.sjf4j.regex.RegexEngine.JDK_ENGINE;");
        result = NavigatorTestCompiler.compile(
                java.util.Map.of("fixture/Paths.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
    }

    @Test
    void multipleEngineFieldsAreRejected() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Paths.java", "package fixture;"
                + "import org.sjf4j.annotation.path.*;"
                + "import org.sjf4j.regex.RegexEngine;"
                + "@CompiledNavigator public interface Paths {"
                + "RegexEngine FIRST = RegexEngine.JDK_ENGINE;"
                + "RegexEngine SECOND = RegexEngine.JDK_ENGINE;"
                + "@GetByPath(\"$.name\") String name(java.util.Map<String,Object> root);"
                + "}");
        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(compiled.success, compiled.diagnostics());
        assertTrue(compiled.diagnostics().contains("multiple RegexEngine fields"), compiled.diagnostics());
    }

    @Test
    void inheritsRegexEngineThroughDiamond() throws Exception {
        String source = "package fixture; import org.sjf4j.annotation.path.*; "
                + "import org.sjf4j.regex.RegexEngine; "
                + "interface Base { RegexEngine ENGINE = RegexEngine.JDK_ENGINE; } "
                + "interface Left extends Base {} interface Right extends Base {} "
                + "@CompiledNavigator public interface Paths extends Left, Right { "
                + "@FindByPath(\"$[?@ =~ /(a+)+/]\") java.util.List<Object> find(Object root); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Paths.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Paths_Impl.java").contains("Paths.ENGINE"));
    }
    @Test
    void localScalarCodecsFilterWithoutRuntimeRegistration() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tag.java",
                "package fixture; public record Tag(String text) {}");
        sources.put("fixture/Item.java",
                "package fixture; public record Item(Tag tag, Object dynamic) {}");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "public interface Codecs { ValueCodec<Tag,String> TAG = new ValueCodec.SimpleValueCodec<>("
                + "Tag.class, String.class, t -> \"X\" + t.text(), Tag::new); }");
        sources.put("fixture/Paths.java",
                "package fixture; import org.sjf4j.annotation.path.*; import java.util.List; "
                + "@CompiledNavigator public interface Paths extends Codecs { "
                + "@FindByPath(\"$[?(@.tag == 'Xab')].tag\") List<Tag> equal(List<Item> root); "
                + "@FindByPath(\"$[?(@.tag =~ /^X/)].tag\") List<Tag> regex(List<Item> root); "
                + "@FindByPath(\"$[?(length(@.tag) == 3)].tag\") List<Tag> length(List<Item> root); "
                + "@FindByPath(\"$[?(@.tag == null)].tag\") List<Tag> nullValue(List<Item> root); "
                + "@FindByPath(\"$[?(@.tag)].tag\") List<Tag> exists(List<Item> root); "
                + "@FindByPath(\"$[?(@.tag.text)].tag\") List<Tag> nested(List<Item> root); "
                + "@FindByPath(\"$[?(@ == 'Xab')]\") List<Tag> current(List<Tag> root); "
                + "@FindByPath(\"$[?(@.dynamic == 'Rab')].tag\") List<Tag> dynamic(List<Item> root); "
                + "@GetByPath(\"$.tag\") Tag get(Item item); "
                + "@FindByPath(\"$.*\") List<Object> wildcard(Tag tag); }");
        sources.put("fixture/Other.java",
                "package fixture; import org.sjf4j.annotation.path.*; import java.util.List; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledNavigator public interface Other { "
                + "ValueCodec<Tag,String> TAG = new ValueCodec.SimpleValueCodec<>("
                + "Tag.class, String.class, t -> \"Y\" + t.text(), Tag::new); "
                + "@FindByPath(\"$[?(@ == 'Yab')]\") List<Tag> select(List<Tag> root); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains("Codecs.TAG.valueToRaw("), generated);
        assertTrue(generated.contains("FilterExpr.compare("), generated);
        assertFalse(generated.contains("TypeRegistry"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tag = loader.loadClass("fixture.Tag");
            Class<?> item = loader.loadClass("fixture.Item");
            Class<?> paths = loader.loadClass("fixture.Paths_Impl");
            Class<?> other = loader.loadClass("fixture.Other_Impl");
            Object nav = paths.getConstructor().newInstance();
            Object another = other.getConstructor().newInstance();
            Object ab = tag.getConstructor(String.class).newInstance("ab");
            Object emptyTag = tag.getConstructor(String.class).newInstance("");
            Object row = item.getConstructor(tag, Object.class).newInstance(ab, ab);
            Object nullableRow = item.getConstructor(tag, Object.class).newInstance(emptyTag, null);
            Object nullRow = item.getConstructor(tag, Object.class).newInstance(null, null);
            List<?> items = List.of(row, nullableRow, nullRow);
            assertNull(ValueRegistry.resolve(tag));
            assertEquals(List.of(ab), paths.getMethod("equal", List.class).invoke(nav, items));
            assertEquals(List.of(ab, emptyTag), paths.getMethod("regex", List.class).invoke(nav, items));
            assertEquals(List.of(ab), paths.getMethod("length", List.class).invoke(nav, items));
            assertEquals(java.util.Collections.singletonList(null),
                    paths.getMethod("nullValue", List.class).invoke(nav, items));
            assertEquals(java.util.Arrays.asList(ab, emptyTag, null),
                    paths.getMethod("exists", List.class).invoke(nav, items));
            assertEquals(List.of(), paths.getMethod("nested", List.class).invoke(nav, items));
            assertEquals(List.of(ab), paths.getMethod("current", List.class).invoke(nav, List.of(ab)));
            assertEquals(List.of(ab), other.getMethod("select", List.class).invoke(another, List.of(ab)));
            assertSame(ab, paths.getMethod("get", item).invoke(nav, row));
            assertEquals(List.of(), paths.getMethod("wildcard", tag).invoke(nav, ab));
            assertNull(ValueRegistry.resolve(tag));

            // The dynamic Object operand deliberately uses the Runtime registry.
            @SuppressWarnings({"rawtypes", "unchecked"})
            ValueCodec<?, ?> runtime = new ValueCodec.SimpleValueCodec((Class) tag, String.class,
                    v -> "Rab", v -> ab);
            ValueRegistry.register(runtime, "", false);
            assertEquals(List.of(ab), paths.getMethod("dynamic", List.class).invoke(nav, items));
            assertEquals(List.of(ab), paths.getMethod("equal", List.class).invoke(nav, items));
            assertEquals(List.of(ab), other.getMethod("select", List.class).invoke(another, List.of(ab)));
        }
    }

    @Test
    void codecLeafCannotBeTraversedByGet() throws Exception {
        String source = "package fixture; import org.sjf4j.annotation.path.*; "
                + "import org.sjf4j.value.ValueCodec; "
                + "record Tag(String text) {} "
                + "@CompiledNavigator public interface Paths { "
                + "ValueCodec<Tag,String> TAG = new ValueCodec.SimpleValueCodec<>("
                + "Tag.class, String.class, Tag::text, Tag::new); "
                + "@GetByPath(\"$.text\") String get(Tag tag); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Paths.java", source), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("cannot traverse logical value type"), result.diagnostics());
    }


    @Test
    void containerCodecRawShapeDoesNotEnablePathTraversal() throws Exception {
        for (String raw : new String[]{"Map<String,Object>", "List<Object>"}) {
            String selector = raw.startsWith("Map") ? "$.raw" : "$[0]";
            String source = "package fixture; import java.util.*; "
                    + "import org.sjf4j.annotation.node.*; import org.sjf4j.annotation.path.*; "
                    + "@NodeValue final class Encoded { public final " + raw + " raw; "
                    + "@RawToValue public Encoded(" + raw + " raw) { this.raw=raw; } "
                    + "@ValueToRaw public " + raw + " raw() { return raw; } } "
                    + "@CompiledNavigator public interface Paths { @GetByPath(\"" + selector
                    + "\") Object get(Encoded value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                    Map.of("fixture/Paths.java", source), CodegenProcessor.class);
            assertFalse(result.success, result.diagnostics());
            assertTrue(result.diagnostics().contains("cannot traverse logical value type"), result.diagnostics());
        }
    }

}
