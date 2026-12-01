package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.value.ValueRegistry;

import java.net.URLClassLoader;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Runtime/compiled mapping contracts for registered and annotated logical values. */
class CompiledMapperValueCodecTest {

    private static final String UUID_TEXT = "123e4567-e89b-12d3-a456-426614174000";

    @Test
    void builtinCodecsMapPropertiesContainersAndRootValues() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Source.java",
                "package fixture; import java.util.List; "
                + "public class Source { public String id; public String when; "
                + "public List<String> ids; }");
        sources.put("fixture/Target.java",
                "package fixture; import java.util.List; import java.util.UUID; "
                + "import java.time.Instant; public class Target { "
                + "public UUID id; public Instant when; public List<UUID> ids; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import java.util.UUID; "
                + "@CompiledMapper public interface Mapper { "
                + "Target map(Source source); Source reverse(Target source); "
                + "UUID decode(String raw); String encode(UUID value); }");

        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertFalse(generated.contains("NodeMapper.to("), generated);
        assertTrue(generated.contains("ValueCodec.UUID_CODEC.rawToValue("), generated);
        assertTrue(generated.contains("ValueCodec.UUID_CODEC.valueToRaw("), generated);
        assertFalse(generated.contains("org.sjf4j.Nodes."), generated);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> sourceClass = loader.loadClass("fixture.Source");
            Class<?> targetClass = loader.loadClass("fixture.Target");
            Class<?> mapperClass = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = mapperClass.getConstructor().newInstance();
            Object source = sourceClass.getConstructor().newInstance();
            sourceClass.getField("id").set(source, UUID_TEXT);
            sourceClass.getField("when").set(source, "2024-01-01T10:00:00Z");
            sourceClass.getField("ids").set(source, List.of(UUID_TEXT));

            Object target = mapperClass.getMethod("map", sourceClass).invoke(mapper, source);
            assertEquals(UUID.fromString(UUID_TEXT), targetClass.getField("id").get(target));
            assertEquals(Instant.parse("2024-01-01T10:00:00Z"),
                    targetClass.getField("when").get(target));
            assertEquals(List.of(UUID.fromString(UUID_TEXT)),
                    targetClass.getField("ids").get(target));

            Object reversed = mapperClass.getMethod("reverse", targetClass).invoke(mapper, target);
            assertEquals(UUID_TEXT, sourceClass.getField("id").get(reversed));
            assertEquals("2024-01-01T10:00:00Z", sourceClass.getField("when").get(reversed));
            assertEquals(List.of(UUID_TEXT), sourceClass.getField("ids").get(reversed));

            assertEquals(UUID.fromString(UUID_TEXT),
                    mapperClass.getMethod("decode", String.class).invoke(mapper, UUID_TEXT));
            assertEquals(UUID_TEXT, mapperClass.getMethod("encode", UUID.class)
                    .invoke(mapper, UUID.fromString(UUID_TEXT)));
            assertNull(mapperClass.getMethod("decode", String.class).invoke(mapper, new Object[]{null}));
            assertNull(mapperClass.getMethod("encode", UUID.class).invoke(mapper, new Object[]{null}));
        }
    }

    @Test
    void classpathExtensionsAreScopedPerMapperInterface() throws Exception {
        String model = "package fixture; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "public class Target { public ClasspathRegistries.Money money; }";
        String source = "package fixture; "
                + "public class Source { public String money; }";
        String mapper = "package fixture; "
                + "import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "%s public interface Mapper { "
                + "Target map(Source source); Source reverse(Target source); }";

        Map<String, String> fixture = new LinkedHashMap<>();
        fixture.put("fixture/Target.java", model);
        fixture.put("fixture/Source.java", source);
        fixture.put("fixture/Mapper.java", String.format(mapper, "@CompiledMapper"));
        NavigatorTestCompiler.Result missing =
                NavigatorTestCompiler.compile(fixture, CodegenProcessor.class);
        assertFalse(missing.success, "Classpath codecs must be inherited");

        fixture.put("fixture/Mapper.java", String.format(mapper,
                "@CompiledMapper").replace("interface Mapper", "interface Mapper extends ClasspathRegistries.Third"));
        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(fixture, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String generated = compiled.generatedSource("fixture/Mapper_Impl.java");
        assertFalse(generated.contains("NodeMapper.to("), generated);
        assertTrue(generated.contains("ClasspathRegistries.Third.MONEY.rawToValue("), generated);
        assertTrue(generated.contains("ClasspathRegistries.Third.MONEY.valueToRaw("), generated);
        assertFalse(generated.contains("org.sjf4j.Nodes."), generated);

        // Registry visibility is a compile-time contract. Do not register the
        // shared ClasspathRegistries.Third globally here: other test fixtures
        // explicitly verify that registration is performed once at startup.
    }

    @Test
    void inheritedCodecExecutesWithoutRuntimeRegistration() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java",
                "package fixture; public final class Token { "
                + "public final String text; public Token(String text) { this.text = text; } }");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface Codecs { @NodeValue "
                + "public static final ValueCodec<Token, String> TOKEN = "
                + "new ValueCodec.SimpleValueCodec<>(Token.class, String.class, "
                + "v -> v.text, Token::new); }");
        sources.put("fixture/Source.java",
                "package fixture; public class Source { public String token; }");
        sources.put("fixture/Target.java",
                "package fixture; public class Target { public Token token; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper extends Codecs { Target map(Source source); }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {

            Class<?> sourceType = loader.loadClass("fixture.Source");
            Class<?> targetType = loader.loadClass("fixture.Target");
            Class<?> tokenType = loader.loadClass("fixture.Token");
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object source = sourceType.getConstructor().newInstance();
            sourceType.getField("token").set(source, "local");
            Object target = mapperType.getMethod("map", sourceType)
                    .invoke(mapperType.getConstructor().newInstance(), source);
            Object token = targetType.getField("token").get(target);
            assertEquals("local", tokenType.getField("text").get(token));
            sourceType.getField("token").set(source, null);
            Object nullTarget = mapperType.getMethod("map", sourceType)
                    .invoke(mapperType.getConstructor().newInstance(), source);
            assertNull(targetType.getField("token").get(nullTarget));
            assertNull(ValueRegistry.resolve(tokenType));
        }
    }

    @Test
    void annotatedMapAndListValuesRemainLogicalLeaves() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/MapValue.java",
                "package fixture; import java.util.Map; "
                + "import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class MapValue { "
                + "public final Map<String,Object> raw; "
                + "@RawToValue public MapValue(Map<String,Object> raw) { this.raw = raw; } "
                + "@ValueToRaw public Map<String,Object> raw() { return raw; } }");
        sources.put("fixture/ListValue.java",
                "package fixture; import java.util.List; "
                + "import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class ListValue { "
                + "public final List<Object> raw; "
                + "@RawToValue public ListValue(List<Object> raw) { this.raw = raw; } "
                + "@ValueToRaw public List<Object> raw() { return raw; } }");
        sources.put("fixture/Source.java",
                "package fixture; import java.util.*; "
                + "public class Source { public Map<String,Object> object; "
                + "public List<Object> array; }");
        sources.put("fixture/Target.java",
                "package fixture; public class Target { "
                + "public MapValue object; public ListValue array; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper { "
                + "Target map(Source source); Source reverse(Target source); "
                + "java.util.Map<String,Object> encodeMap(MapValue value); "
                + "java.util.List<Object> encodeList(ListValue value); "
                + "MapValue decodeMap(java.util.Map<String,Object> raw); "
                + "ListValue decodeList(java.util.List<Object> raw); }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String generated = compiled.generatedSource("fixture/Mapper_Impl.java");
        assertFalse(generated.contains("NodeMapper.convertToRaw("), generated);
        assertTrue(generated.contains("ValueRegistry.analyzeByAnnotation("), generated);
        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Class<?> sourceType = loader.loadClass("fixture.Source");
            Class<?> targetType = loader.loadClass("fixture.Target");
            Class<?> mapValueType = loader.loadClass("fixture.MapValue");
            Class<?> listValueType = loader.loadClass("fixture.ListValue");
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object instance = mapperType.getConstructor().newInstance();
            Object source = sourceType.getConstructor().newInstance();
            Map<String, Object> rawMap = Map.of("nested", List.of(1, 2));
            List<Object> rawList = List.of("x", Map.of("y", 3));
            sourceType.getField("object").set(source, rawMap);
            sourceType.getField("array").set(source, rawList);

            Object target = mapperType.getMethod("map", sourceType).invoke(instance, source);
            assertEquals(rawMap, mapValueType.getField("raw")
                    .get(targetType.getField("object").get(target)));
            assertEquals(rawList, listValueType.getField("raw")
                    .get(targetType.getField("array").get(target)));

            Object reverse = mapperType.getMethod("reverse", targetType).invoke(instance, target);
            assertEquals(rawMap, sourceType.getField("object").get(reverse));
            assertEquals(rawList, sourceType.getField("array").get(reverse));

            assertEquals(rawMap, mapperType.getMethod("encodeMap", mapValueType)
                    .invoke(instance, targetType.getField("object").get(target)));
            assertEquals(rawList, mapperType.getMethod("encodeList", listValueType)
                    .invoke(instance, targetType.getField("array").get(target)));
            Object decodedMap = mapperType.getMethod("decodeMap", Map.class)
                    .invoke(instance, rawMap);
            Object decodedList = mapperType.getMethod("decodeList", List.class)
                    .invoke(instance, rawList);
            assertEquals(rawMap, mapValueType.getField("raw").get(decodedMap));
            assertEquals(rawList, listValueType.getField("raw").get(decodedList));
        }
    }

    @Test
    void codecRootUpdateIsRejectedInsteadOfBeingSilent() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java",
                "package fixture; import java.util.UUID; "
                + "import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper { "
                + "void update(UUID target, String raw); }"
        ), CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("root ValueCodec update is not supported"),
                result.diagnostics());
    }

    @Test
    void rejectsIncompatibleCodecRawTypesAtCompilation() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/LongValue.java",
                "package fixture; import org.sjf4j.annotation.node.*; "
                + "@NodeValue public final class LongValue { "
                + "private final Long raw; "
                + "@RawToValue public LongValue(Long raw) { this.raw = raw; } "
                + "@ValueToRaw public Long raw() { return raw; } }");
        sources.put("fixture/Source.java",
                "package fixture; import java.util.UUID; "
                + "public class Source { public UUID id; }");
        sources.put("fixture/Target.java",
                "package fixture; public class Target { public LongValue id; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper { "
                + "Target map(Source source); }");

        NavigatorTestCompiler.Result mismatch =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(mismatch.success, mismatch.diagnostics());
        assertTrue(mismatch.diagnostics().contains("incompatible ValueCodec raw types"),
                mismatch.diagnostics());
        assertTrue(mismatch.diagnostics().contains("java.lang.String cannot be converted to java.lang.Long"),
                mismatch.diagnostics());

        sources.put("fixture/Source.java",
                "package fixture; public class Source { public String id; }");
        NavigatorTestCompiler.Result stringToLong =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(stringToLong.success, stringToLong.diagnostics());
        assertTrue(stringToLong.diagnostics().contains("incompatible ValueCodec raw types"),
                stringToLong.diagnostics());

        sources.put("fixture/Target.java",
                "package fixture; public class Target { public Integer id; }");
        sources.put("fixture/Source.java",
                "package fixture; import java.util.UUID; "
                + "public class Source { public UUID id; }");
        NavigatorTestCompiler.Result codecToInteger =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(codecToInteger.success, codecToInteger.diagnostics());
        assertTrue(codecToInteger.diagnostics().contains("incompatible ValueCodec raw types"),
                codecToInteger.diagnostics());
    }

    @Test
    void inheritedCodecDoesNotOverrideNativeScalarSemantics() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Codecs.java",
                "package fixture; import java.io.Serializable; "
                + "import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface Codecs { @NodeValue "
                + "public static final ValueCodec<Serializable,String> CODEC = "
                + "new ValueCodec.SimpleValueCodec<>(Serializable.class, String.class, "
                + "Object::toString, raw -> raw); }");
        sources.put("fixture/Source.java",
                "package fixture; public class Source { public String id; }");
        sources.put("fixture/Target.java",
                "package fixture; public class Target { public Integer id; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper extends Codecs { Target map(Source source); }");

        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success,
                "String -> Integer must stay strict even if Serializable has a codec");
        assertTrue(result.diagnostics().contains(
                "cannot map value from java.lang.String to java.lang.Integer"),
                result.diagnostics());
    }

    @Test
    void userMapperMethodsTakePrecedenceOverDiscoveredCodecs() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Source.java",
                "package fixture; public class Source { public String id; }");
        sources.put("fixture/Target.java",
                "package fixture; import java.util.UUID; "
                + "public class Target { public UUID id; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import java.util.UUID; "
                + "import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper { "
                + "default UUID custom(String text) { "
                + "return UUID.fromString(\"00000000-0000-0000-0000-000000000007\"); } "
                + "Target map(Source source); }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Class<?> sourceType = loader.loadClass("fixture.Source");
            Class<?> targetType = loader.loadClass("fixture.Target");
            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object source = sourceType.getConstructor().newInstance();
            sourceType.getField("id").set(source, UUID_TEXT);
            Object target = mapperType.getMethod("map", sourceType)
                    .invoke(mapperType.getConstructor().newInstance(), source);
            assertEquals(UUID.fromString("00000000-0000-0000-0000-000000000007"),
                    targetType.getField("id").get(target));
        }
    }

    @Test
    void namedNumericCodecIsAcceptedAlongsideStringDefault() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java",
                "package fixture; public final class Token { "
                + "public final String text; public Token(String text) { this.text = text; } }");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface Codecs { "
                + "@NodeValue public static final ValueCodec<Token,String> TEXT = "
                + "new ValueCodec.SimpleValueCodec<>(Token.class, String.class, "
                + "v -> v.text, raw -> new Token(\"text:\" + raw)); "
                + "@NodeValue(format=\"number\") public static final ValueCodec<Token,Long> NUMBER = "
                + "new ValueCodec.SimpleValueCodec<>(Token.class, Long.class, "
                + "v -> 7L, raw -> new Token(\"number:\" + raw)); }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper extends Codecs { "
                + "Token fromNumber(Long value); Token fromText(String value); }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {


            Class<?> mapperType = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = mapperType.getConstructor().newInstance();
            Object fromNumber = mapperType.getMethod("fromNumber", Long.class).invoke(mapper, 7L);
            Object fromText = mapperType.getMethod("fromText", String.class).invoke(mapper, "abc");
            assertEquals("number:7", fromNumber.getClass().getField("text").get(fromNumber));
            assertEquals("text:abc", fromText.getClass().getField("text").get(fromText));
            assertNull(mapperType.getMethod("fromNumber", Long.class).invoke(mapper, new Object[]{null}));
            assertNull(mapperType.getMethod("fromText", String.class).invoke(mapper, new Object[]{null}));
        }

        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper extends Codecs { Token fromBoolean(Boolean value); }");
        NavigatorTestCompiler.Result incompatible =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(incompatible.success, incompatible.diagnostics());
        assertTrue(incompatible.diagnostics().contains("incompatible ValueCodec raw types"),
                incompatible.diagnostics());
    }
    @Test
    void independentMappersAndRuntimeUseDifferentCodecs() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Money.java",
                "package fixture; public final class Money { public final long amount; "
                + "public Money(long amount) { this.amount = amount; } }");
        sources.put("fixture/TextMapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledMapper public interface TextMapper { "
                + "ValueCodec<Money,String> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, String.class, m -> \"text:\" + m.amount, "
                + "s -> new Money(Long.parseLong(s.substring(5)))); "
                + "String encode(Money value); Money decode(String raw); "
                + "DynamicTarget dynamic(DynamicSource value); }");
        sources.put("fixture/DynamicSource.java",
                "package fixture; public record DynamicSource(Object value) {}");
        sources.put("fixture/DynamicTarget.java",
                "package fixture; public record DynamicTarget(String value) {}");
        sources.put("fixture/NumberMapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledMapper public interface NumberMapper { "
                + "ValueCodec<Money,Long> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, Long.class, m -> m.amount, Money::new); "
                + "Long encode(Money value); Money decode(Long raw); }");
        sources.put("fixture/RuntimeCodecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "public interface RuntimeCodecs { "
                + "ValueCodec<Money,String> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, String.class, m -> \"runtime:\" + m.amount, "
                + "s -> new Money(Long.parseLong(s.substring(8)))); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/TextMapper_Impl.java");
        assertTrue(generated.contains("NodeMapper.toString("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> moneyType = loader.loadClass("fixture.Money");
            Class<?> textType = loader.loadClass("fixture.TextMapper_Impl");
            Class<?> numberType = loader.loadClass("fixture.NumberMapper_Impl");
            Object text = textType.getConstructor().newInstance();
            Object number = numberType.getConstructor().newInstance();
            Object money = moneyType.getConstructor(long.class).newInstance(42L);
            assertNull(ValueRegistry.resolve(moneyType));
            assertEquals("text:42", textType.getMethod("encode", moneyType).invoke(text, money));
            assertEquals(42L, numberType.getMethod("encode", moneyType).invoke(number, money));
            Object decoded = numberType.getMethod("decode", Long.class).invoke(number, 42L);
            assertEquals(42L, moneyType.getField("amount").getLong(decoded));

            ValueRegistry.register((org.sjf4j.value.ValueCodec<?, ?>) loader.loadClass("fixture.RuntimeCodecs")
                    .getField("MONEY").get(null), "", false);
            Class<?> dynamicSourceType = loader.loadClass("fixture.DynamicSource");
            Object dynamicSource = dynamicSourceType.getConstructor(Object.class).newInstance(money);
            Object dynamicTarget = textType.getMethod("dynamic", dynamicSourceType).invoke(text, dynamicSource);
            assertEquals("runtime:42", dynamicTarget.getClass().getMethod("value").invoke(dynamicTarget));
            assertEquals("text:42", textType.getMethod("encode", moneyType).invoke(text, money));
            assertEquals(42L, numberType.getMethod("encode", moneyType).invoke(number, money));
            assertEquals(42L, moneyType.getField("amount").getLong(
                    textType.getMethod("decode", String.class).invoke(text, "text:42")));
        }
    }

    @Test
    void mapsBetweenTwoLocalCodecsUsingTheirRawTypes() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Left.java",
                "package fixture; public record Left(Long raw) {}");
        sources.put("fixture/Right.java",
                "package fixture; public record Right(Long raw) {}");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledMapper public interface Mapper { "
                + "ValueCodec<Left,Long> LEFT = new ValueCodec.SimpleValueCodec<>("
                + "Left.class, Long.class, Left::raw, Left::new); "
                + "ValueCodec<Right,Long> RIGHT = new ValueCodec.SimpleValueCodec<>("
                + "Right.class, Long.class, Right::raw, Right::new); "
                + "Right convert(Left value); Integer narrow(Left value); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("Mapper.LEFT.valueToRaw("), generated);
        assertTrue(generated.contains("Mapper.RIGHT.rawToValue("), generated);
        assertFalse(generated.contains("NodeMapper.to("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> left = loader.loadClass("fixture.Left");
            Class<?> mapper = loader.loadClass("fixture.Mapper_Impl");
            Object instance = mapper.getConstructor().newInstance();
            Object input = left.getConstructor(Long.class).newInstance(7L);
            Object right = mapper.getMethod("convert", left).invoke(instance, input);
            assertEquals(7L, right.getClass().getMethod("raw").invoke(right));
            assertEquals(7, mapper.getMethod("narrow", left).invoke(instance, input));
        }
    }

    @Test
    void inheritedCodecCanEncodeButCannotDecodeSubtype() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Parent.java",
                "package fixture; public class Parent { public final String text; "
                + "public Parent(String text) { this.text = text; } }");
        sources.put("fixture/Child.java",
                "package fixture; public final class Child extends Parent { "
                + "public Child(String text) { super(text); } }");
        String mapper = "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledMapper public interface Mapper { "
                + "ValueCodec<Parent,String> PARENT = new ValueCodec.SimpleValueCodec<>("
                + "Parent.class, String.class, p -> p.text, Parent::new); ";
        sources.put("fixture/Mapper.java", mapper + "String encode(Child value); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Mapper_Impl.java").contains("Mapper.PARENT.valueToRaw("));
        sources.put("fixture/Mapper.java", mapper + "Child decode(String raw); }");
        NavigatorTestCompiler.Result invalid = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(invalid.success, invalid.diagnostics());
        assertTrue(invalid.diagnostics().contains("cannot decode a ValueCodec into subtype"), invalid.diagnostics());
    }

    @Test
    void rejectsRawClassIncompatibleWithSelectedSameShapeCodec() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java", "package fixture; public final class Token {}");
        sources.put("fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "import org.sjf4j.annotation.node.*; import org.sjf4j.value.ValueCodec; "
                + "@CompiledMapper public interface Mapper { "
                + "@NodeValue(format=\"long\",defaultCodec=true) ValueCodec<Token,Long> LONG = null; "
                + "@NodeValue(format=\"int\") ValueCodec<Token,Integer> INT = null; "
                + "Token decode(Integer raw); }");
        NavigatorTestCompiler.Result invalid = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(invalid.success, invalid.diagnostics());
        assertTrue(invalid.diagnostics().contains("incompatible ValueCodec raw types"), invalid.diagnostics());
        sources.put("fixture/Mapper.java", sources.get("fixture/Mapper.java").replace("decode(Integer raw)", "decode(Long raw)"));
        NavigatorTestCompiler.Result valid = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(valid.success, valid.diagnostics());
        assertTrue(valid.generatedSource("fixture/Mapper_Impl.java").contains("Mapper.LONG.rawToValue("));
    }


    @Test
    void preservesDirectCodecAndDynamicConversionBoundaries() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                        + "import java.util.UUID; @CompiledMapper public interface Mapper { "
                        + "UUID decode(String raw); UUID dynamic(Object raw); "
                        + "String encode(UUID value); "
                        + "record Source(Integer number, Character character) {} "
                        + "record Target(Long number, String character) {} "
                        + "Target scalars(Source source); }"), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("ValueCodec.UUID_CODEC.rawToValue("), generated);
        assertTrue(generated.contains("ValueCodec.UUID_CODEC.valueToRaw("), generated);
        assertTrue(generated.contains("NodeMapper.to("), generated);
        assertTrue(generated.contains("Numbers.to("), generated);
        assertTrue(generated.contains("java.lang.String.valueOf("), generated);
        assertFalse(generated.contains("CodecPlan"), generated);
        assertFalse(generated.contains("ScalarPlan"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Mapper_Impl");
            Object mapper = type.getConstructor().newInstance();
            UUID uuid = UUID.fromString(UUID_TEXT);
            assertEquals(uuid, type.getMethod("decode", String.class).invoke(mapper, UUID_TEXT));
            assertEquals(uuid, type.getMethod("dynamic", Object.class).invoke(mapper, UUID_TEXT));
            assertEquals(UUID_TEXT, type.getMethod("encode", UUID.class).invoke(mapper, uuid));
            Class<?> source = loader.loadClass("fixture.Mapper$Source");
            Class<?> target = loader.loadClass("fixture.Mapper$Target");
            Object input = source.getConstructor(Integer.class, Character.class).newInstance(7, 'x');
            Object expected = target.getConstructor(Long.class, String.class).newInstance(7L, "x");
            assertEquals(expected, type.getMethod("scalars", source).invoke(mapper, input));
        }
    }
}
