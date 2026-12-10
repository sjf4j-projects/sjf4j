package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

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
                "package fixture; import org.sjf4j.annotation.binding.*; "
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
        assertTrue(paths.contains("PathSupport.codecValue("), paths);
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
}
