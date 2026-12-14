package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.path.JsonPath;

import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** M05/M06/X16/X17: codec projection is operation-specific, not a Binder format rule. */
class CompiledSemanticsCodecTest {

    @Test
    void multipleRawShapesAndExplicitPropertyFormat() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java",
                "package fixture; public record Token(long value) {}");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; import org.sjf4j.annotation.node.NodeValue; "
                        + "public interface Codecs { "
                        + "@NodeValue ValueCodec<Token,String> TEXT = new ValueCodec.SimpleValueCodec<>("
                        + "Token.class,String.class,t -> \"t\"+t.value(),s -> new Token(Long.parseLong(s.substring(1)))); "
                        + "@NodeValue(format=\"number\") ValueCodec<Token,Long> NUMBER = new ValueCodec.SimpleValueCodec<>("
                        + "Token.class,Long.class,Token::value,Token::new); }");
        sources.put("fixture/Item.java",
                "package fixture; import org.sjf4j.annotation.node.NodeProperty; "
                        + "public final class Item { @NodeProperty(valueFormat=\"number\") public Token token; }");
        sources.put("fixture/View.java",
                "package fixture; public final class View { public String token; }");
        sources.put("fixture/Binding.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                        + "@CompiledBinder(backend=Backend.JACKSON2) public interface Binding extends Codecs { "
                        + "@Read Item read(String json); @Read Token token(String json); @Write String write(Item value); }");
        sources.put("fixture/Paths.java",
                "package fixture; import org.sjf4j.annotation.path.*; import java.util.List; "
                        + "@CompiledNavigator public interface Paths extends Codecs { "
                        + "@FindByPath(\"$[?(@.token == 42)].token\") List<Token> select(List<Item> items); "
                         + "@FindByPath(\"$[?(@.token == 't42')].token\") List<Token> defaultText(List<Item> items); "
                         + "@FindByPath(\"$[?(@ == 't42')]\") List<Token> defaultCodec(List<Token> tokens); "
                        + "@GetByPath(\"$.token\") Token get(Item item); }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.*; "
                        + "@CompiledMapper public interface Mapper extends Codecs { View map(Item item); }");
        String tokenSchema = "{\"type\":\"string\",\"minLength\":3}";
        String itemSchema = "{\"type\":\"object\",\"properties\":{\"token\":{\"type\":\"number\",\"minimum\":40}}}";
        sources.put("fixture/Check.java",
                "package fixture; import org.sjf4j.annotation.schema.*; "
                        + "@CompiledValidator public interface Check extends Codecs { "
                        + "@ValidJsonSchema(" + JavaWriter.stringLiteral(tokenSchema) + ") boolean token(Token value); "
                        + "@ValidJsonSchema(" + JavaWriter.stringLiteral(itemSchema) + ") boolean item(Item value); }");

        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String binding = result.generatedSource("fixture/Binding_Impl.java");
        assertTrue(binding.contains("Codecs.TEXT"), binding);
        assertTrue(binding.contains("Codecs.NUMBER"), binding);
        String paths = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(paths.contains("Codecs.TEXT.valueToRaw("), paths);
        assertTrue(paths.contains("Codecs.NUMBER"), paths);
        assertTrue(paths.contains("NodeMapper.toValueRaw("), paths);
        assertFalse(paths.contains(".evalTruth("), paths);
        String mapping = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(mapping.contains("Codecs.TEXT.valueToRaw("), mapping);
        assertFalse(mapping.contains("Codecs.NUMBER.valueToRaw("), mapping);
        String check = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(check.contains("Codecs.TEXT"), check);
        assertTrue(check.contains("Codecs.NUMBER"), check);
        assertFalse(check.contains("private static final class SchemaPlan"), check);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> token = loader.loadClass("fixture.Token");
            Class<?> item = loader.loadClass("fixture.Item");
            Class<?> binderType = loader.loadClass("fixture.Binding_Impl");
            Object binder = binderType.getConstructor().newInstance();
            Object a = binderType.getMethod("token", String.class).invoke(binder, "\"t42\"");
            Object b = binderType.getMethod("token", String.class).invoke(binder, "42");
            assertEquals(a, b);
            Object row = binderType.getMethod("read", String.class).invoke(binder, "{\"token\":42}");
            assertEquals(a, item.getField("token").get(row));
            assertEquals("{\"token\":42}", binderType.getMethod("write", item).invoke(binder, row));

            Class<?> pathsType = loader.loadClass("fixture.Paths_Impl");
            Object navigator = pathsType.getConstructor().newInstance();
            assertEquals(List.of(a), pathsType.getMethod("select", List.class).invoke(navigator, List.of(row)));
            assertEquals(List.of(), pathsType.getMethod("defaultText", List.class).invoke(navigator, List.of(row)));
            assertEquals(List.of(a), pathsType.getMethod("defaultCodec", List.class).invoke(navigator, List.of(a)));
            assertSame(item.getField("token").get(row), pathsType.getMethod("get", item).invoke(navigator, row));

            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object view = mapperType.getMethod("map", item).invoke(mapperType.getConstructor().newInstance(), row);
            assertEquals("t42", view.getClass().getField("token").get(view));

            Class<?> checkType = loader.loadClass("fixture.Check_Impl");
            Object validator = checkType.getConstructor().newInstance();
            assertEquals(true, checkType.getMethod("token", token).invoke(validator, a));
            assertEquals(true, checkType.getMethod("item", item).invoke(validator, row));
            Object tooSmall = binderType.getMethod("read", String.class).invoke(binder, "{\"token\":2}");
            assertEquals(false, checkType.getMethod("item", item).invoke(validator, tooSmall));
        }
    }

    @Test
    void kindAwareFiltersMatchRuntimeWithoutEncodedWrappers() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/MapValue.java",
                "package fixture; import java.util.Map; import org.sjf4j.annotation.node.*; "
                        + "@NodeValue public final class MapValue { private final Map<String,Object> raw; "
                        + "public MapValue(Map<String,Object> raw) { this.raw=raw; } "
                        + "@ValueToRaw public Map<String,Object> encode() { return raw; } "
                        + "@RawToValue public static MapValue decode(Map<String,Object> raw) { return new MapValue(raw); } }");
        sources.put("fixture/ListValue.java",
                "package fixture; import java.util.List; import org.sjf4j.annotation.node.*; "
                        + "@NodeValue public final class ListValue { private final List<Object> raw; "
                        + "public ListValue(List<Object> raw) { this.raw=raw; } "
                        + "@ValueToRaw public List<Object> encode() { return raw; } "
                        + "@RawToValue public static ListValue decode(List<Object> raw) { return new ListValue(raw); } }");
        sources.put("fixture/Text.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                        + "@NodeValue public final class Text { private final String raw; "
                        + "public Text(String raw) { this.raw=raw; } "
                        + "@ValueToRaw public String encode() { return raw; } "
                        + "@RawToValue public static Text decode(String raw) { return new Text(raw); } }");
        sources.put("fixture/Row.java",
                "package fixture; import java.util.*; public final class Row { "
                        + "public MapValue map, otherMap; public Map<String,Object> rawMap; "
                        + "public ListValue list; public List<Object> rawList; public List<MapValue> items; "
                        + "public Text text, otherText; public Object dynamic, nil; }");
        String[] predicates = {
                "@.map == @.otherMap", "@.map == @.dynamic.map", "@.map in @.items",
                "value(@.map) == @.otherMap", "@.text == @.otherText", "@.text != @.nil",
                "length(@.map) == null", "count(@.list) == null",
                "length(@.rawMap) == 1", "count(@.rawList) == 1",
                "@.map == @.rawMap", "@.rawMap == @.map", "@.list == @.rawList",
                "@.text == @.nil", "@.nil == @.text", "match(@.text, 'x')", "search(@.text, 'x')"
        };
        StringBuilder pathsSource = new StringBuilder("package fixture; import java.util.List; "
                + "import org.sjf4j.annotation.path.*; @CompiledNavigator public interface Paths { ");
        for (int i = 0; i < predicates.length; i++) {
            String path = "$[?(" + predicates[i] + ")]";
            pathsSource.append("@FindByPath(").append(JavaWriter.stringLiteral(path))
                    .append(") List<Row> find").append(i).append("(List<Row> rows); ");
        }
        sources.put("fixture/Paths.java", pathsSource.append("}").toString());
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(source.contains("access.kind"), source);
        assertTrue(source.contains("FilterExpr.compare("), source);
        assertFalse(source.contains("EncodedValue"), source);
        assertFalse(source.contains("PathSupport.codecRaw("), source);
        assertFalse(source.contains("PathSupport.codecValue("), source);
        assertFalse(source.contains(".evalTruth("), source);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> rowType = loader.loadClass("fixture.Row");
            Class<?> mapType = loader.loadClass("fixture.MapValue");
            Class<?> listType = loader.loadClass("fixture.ListValue");
            Class<?> textType = loader.loadClass("fixture.Text");
            Object row = rowType.getConstructor().newInstance();
            Map<String, Object> rawMap = Map.of("x", 1);
            List<Object> rawList = List.of(1);
            Object map = mapType.getConstructor(Map.class).newInstance(rawMap);
            Object otherMap = mapType.getConstructor(Map.class).newInstance(Map.of("x", 1L));
            rowType.getField("map").set(row, map);
            rowType.getField("otherMap").set(row, otherMap);
            rowType.getField("rawMap").set(row, rawMap);
            rowType.getField("list").set(row, listType.getConstructor(List.class).newInstance(rawList));
            rowType.getField("rawList").set(row, rawList);
            rowType.getField("items").set(row, List.of(otherMap));
            rowType.getField("dynamic").set(row, Map.of("map", otherMap));
            rowType.getField("text").set(row, textType.getConstructor(String.class).newInstance((Object) null));
            rowType.getField("otherText").set(row, textType.getConstructor(String.class).newInstance((Object) null));
            Class<?> paths = loader.loadClass("fixture.Paths_Impl");
            Object navigator = paths.getConstructor().newInstance();
            List<Object> rows = List.of(row);
            for (int i = 0; i < predicates.length; i++) {
                List<Object> expected = i < 10 ? rows : List.of();
                assertEquals(expected, JsonPath.parse("$[?(" + predicates[i] + ")]").find(rows), predicates[i]);
                assertEquals(expected, paths.getMethod("find" + i, List.class).invoke(navigator, rows), predicates[i]);
            }
        }
    }

}
