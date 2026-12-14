package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.sjf4j.value.ValueRegistry;

import java.net.URLClassLoader;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Integration coverage for discovered codecs in compiled read/write generation. */
class CompiledValueCodecDiscoveryTest {

    private static final String[] JSON_BACKENDS = {
            "SIMPLE", "JACKSON2", "JACKSON3", "GSON", "FASTJSON2", "JSONP"
    };

    private static final String UUID_TEXT = "123e4567-e89b-12d3-a456-426614174000";

    @Test
    void builtinCodecsReadAndWriteWithFormatsAcrossBackends() throws Exception {
        for (String backend : JSON_BACKENDS) {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Bean.java",
                    "package fixture; "
                    + "import org.sjf4j.annotation.node.NodeProperty; "
                    + "import java.time.Instant; import java.time.LocalDate; "
                    + "import java.util.UUID; import java.util.List; "
                    + "public class Bean { "
                    + " @NodeProperty(valueFormat=\"epochMillis\") public Instant when; "
                    + " @NodeProperty(valuePattern=\"yyyy/MM/dd\") public LocalDate day; "
                    + " public UUID id; "
                    + " public List<UUID> ids; "
                    + "}");
            sources.put("fixture/Binder.java",
                    "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "import java.io.IOException; "
                    + "@CompiledBinder(backend=Backend." + backend + ") public interface Binder { "
                    + " @Read Bean read(String json) throws IOException; "
                    + " @Write String write(Bean value) throws IOException; "
                    + "}");
            NavigatorTestCompiler.Result compiled =
                    NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(compiled.success, backend + ": " + compiled.diagnostics());

            String generated = compiled.generatedSource("fixture/Binder_Impl.java");
            assertFalse(generated.contains("requireRegisteredValueInfo"), backend + ": " + generated);
            assertTrue(generated.contains("ValueCodec.UUID_CODEC"), backend + ": " + generated);
            assertFalse(generated.contains("TypeRegistry.registerTypeInfo("),
                    backend + ": compiled codecs must not resolve global metadata");
            assertFalse(generated.contains("config.valueFormat("),
                    backend + ": codec initialization must not depend on injected configuration");
            assertTrue(generated.contains("epochMillis"), backend + ": " + generated);
            assertTrue(generated.contains("yyyy/MM/dd"), backend + ": " + generated);

            try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
                Class<?> beanType = loader.loadClass("fixture.Bean");
                Class<?> binderType = loader.loadClass("fixture.Binder_Impl");
                Object binder = binderType.getConstructor().newInstance();
                String json = "{\"when\":1704103200000,\"day\":\"2024/01/01\","
                        + "\"id\":\"" + UUID_TEXT + "\",\"ids\":[\"" + UUID_TEXT + "\"]}";
                Object bean = binderType.getMethod("read", String.class).invoke(binder, json);
                assertEquals(Instant.parse("2024-01-01T10:00:00Z"), beanType.getField("when").get(bean), backend);
                assertEquals(LocalDate.of(2024, 1, 1), beanType.getField("day").get(bean), backend);
                assertEquals(UUID.fromString(UUID_TEXT), beanType.getField("id").get(bean), backend);
                String result = (String) binderType.getMethod("write", beanType).invoke(binder, bean);
                assertEquals(new ObjectMapper().readTree(json),
                        new ObjectMapper().readTree(result),
                        backend + " output: " + result);
            }
        }
    }

    @Test
    void inheritedCodecCompilesAndRunsWithoutRuntimeRegistration() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Money.java",
                "package fixture; public final class Money { "
                + " public final String value; public Money(String value) { this.value=value; } }");
        sources.put("fixture/AppCodecs.java",
                "package fixture; import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface AppCodecs { "
                + "public static final ValueCodec<Money, String> MONEY = "
                + " new ValueCodec.SimpleValueCodec<>(Money.class, String.class, "
                + " x -> x.value, Money::new); }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import java.io.IOException; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder extends AppCodecs { "
                + " @Read Money read(String json) throws IOException; "
                + " @Write String write(Money value) throws IOException; }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String generated = compiled.generatedSource("fixture/Binder_Impl.java");
        assertTrue(generated.contains("readValueCodec"), generated);
        assertFalse(generated.contains("requireRegisteredValueInfo"), generated);
        assertTrue(generated.contains("AppCodecs.MONEY"), generated);

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {

            Class<?> binderType = loader.loadClass("fixture.Binder_Impl");
            Class<?> moneyType = loader.loadClass("fixture.Money");
            assertNull(ValueRegistry.resolve(moneyType), "Compiled codec must not register globally");
            Object binder = binderType.getConstructor().newInstance();
            Object value = binderType.getMethod("read", String.class).invoke(binder, "\"42.50\"");
            assertEquals("42.50", moneyType.getField("value").get(value));
            assertEquals("\"42.50\"", binderType.getMethod("write", moneyType).invoke(binder, value));
        }
    }

    @Test
    void factoryMethodsAreNotDiscovered() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Money.java",
                "package fixture; public final class Money { public String value; }");
        sources.put("fixture/AppCodecs.java",
                "package fixture; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface AppCodecs { "
                + "static ValueCodec<Money, String> money() { "
                + "return new ValueCodec.SimpleValueCodec<>(Money.class, String.class, "
                + "x -> x.value, raw -> new Money()); } }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder extends AppCodecs {}");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
    }

    @Test
    void classpathCodecRequiresInheritanceButNotRuntimeRegistration() throws Exception {
        String base = "package fixture; "
                + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "import java.io.IOException; ";
        String body = "public interface Binder { "
                + " @Read ClasspathRegistries.Money read(String json) throws IOException; "
                + " @Write String write(ClasspathRegistries.Money value) throws IOException; }";

        NavigatorTestCompiler.Result missing = NavigatorTestCompiler.compile(
                Map.of("fixture/Binder.java", base + "@CompiledBinder(backend=Backend.SIMPLE) " + body), CodegenProcessor.class);
        assertFalse(missing.success, "without registry, Money must not become a ValueCodec");

        NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(
                Map.of("fixture/Binder.java", base
                        + "@CompiledBinder(backend=Backend.SIMPLE) " + body.replace("interface Binder",
                        "interface Binder extends ClasspathRegistries.Third, ClasspathRegistries.First")),
                CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        assertTrue(compiled.generatedSource("fixture/Binder_Impl.java")
                        .contains("readValueCodec"), compiled.generatedSource("fixture/Binder_Impl.java"));

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Class<?> binderType = loader.loadClass("fixture.Binder_Impl");
            Object binder = binderType.getConstructor().newInstance();
            ClasspathRegistries.Money read =
                    (ClasspathRegistries.Money) binderType.getMethod("read", String.class)
                            .invoke(binder, "\"123\"");
            assertEquals("123", read.text);
            assertEquals("\"123\"", binderType.getMethod("write", ClasspathRegistries.Money.class)
                    .invoke(binder, read));
        }
    }

    @Test
    void explicitClasspathRegistryFormatIsVisibleToBindingCompiler() throws Exception {
        NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(Map.of(
                "fixture/Bean.java",
                "package fixture; import org.sjf4j.annotation.node.NodeProperty; "
                + "import java.time.Instant; public class Bean { "
                + "@NodeProperty(valueFormat=\"alpha\") "
                + "public Instant when; }",
                "fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "import java.io.IOException; "
                + "import org.sjf4j.processor.ClasspathRegistries; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder extends ClasspathRegistries.First, ClasspathRegistries.Second { "
                + "@Read Bean read(String source) throws IOException; }"),
                CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String generated = compiled.generatedSource("fixture/Binder_Impl.java");
        assertTrue(generated.contains("alpha"), generated);
        assertTrue(generated.contains("readValueCodec"), generated);
    }
    @Test
    void independentBindersKeepLocalCodecsAndDynamicFallbackUsesRuntime() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Money.java",
                "package fixture; public final class Money { "
                + "public final long amount; public Money(long amount) { this.amount = amount; } }");
        sources.put("fixture/TextBinder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface TextBinder { "
                + "ValueCodec<Money,String> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, String.class, m -> Long.toString(m.amount), "
                + "s -> new Money(Long.parseLong(s))); "
                + "@Read Money read(String json); @Write String write(Money value); "
                + "@Write String dynamic(Object value); }");
        sources.put("fixture/NumberBinder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import org.sjf4j.value.ValueCodec; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface NumberBinder { "
                + "ValueCodec<Money,Long> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, Long.class, m -> m.amount, Money::new); "
                + "@Read Money read(String json); @Write String write(Money value); }");
        sources.put("fixture/RuntimeCodecs.java",
                "package fixture; import org.sjf4j.value.ValueCodec; "
                + "public interface RuntimeCodecs { "
                + "ValueCodec<Money,String> MONEY = new ValueCodec.SimpleValueCodec<>("
                + "Money.class, String.class, m -> \"runtime:\" + m.amount, "
                + "s -> new Money(Long.parseLong(s.substring(8)))); }");

        NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        for (String name : new String[]{"TextBinder", "NumberBinder"}) {
            String generated = compiled.generatedSource("fixture/" + name + "_Impl.java");
            assertTrue(generated.contains(name + ".MONEY"), generated);
            assertFalse(generated.contains("requireRegisteredValueInfo"), generated);
        }

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Class<?> moneyType = loader.loadClass("fixture.Money");
            Class<?> textType = loader.loadClass("fixture.TextBinder_Impl");
            Class<?> numberType = loader.loadClass("fixture.NumberBinder_Impl");
            Object text = textType.getConstructor().newInstance();
            Object number = numberType.getConstructor().newInstance();

            Object money = textType.getMethod("read", String.class).invoke(text, "\"42\"");
            Object fromNumber = numberType.getMethod("read", String.class).invoke(number, "42");
            assertEquals(42L, moneyType.getField("amount").getLong(money));
            assertEquals(42L, moneyType.getField("amount").getLong(fromNumber));
            assertEquals("\"42\"", textType.getMethod("write", moneyType).invoke(text, money));
            assertEquals("42", numberType.getMethod("write", moneyType).invoke(number, money));
            assertNull(ValueRegistry.resolve(moneyType));

            ValueRegistry.register((org.sjf4j.value.ValueCodec<?, ?>) loader.loadClass("fixture.RuntimeCodecs")
                    .getField("MONEY").get(null), "", false);
            assertEquals("\"runtime:42\"", textType.getMethod("dynamic", Object.class).invoke(text, money));
            // Even a new compiled instance ignores a conflicting Runtime registration.
            assertEquals("\"42\"", textType.getMethod("write", moneyType)
                    .invoke(textType.getConstructor().newInstance(), money));
            assertEquals("42", numberType.getMethod("write", moneyType)
                    .invoke(numberType.getConstructor().newInstance(), money));
        }
    }

    @Test
    void localFormatsSelectByInputShape() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder { "
                + "@Read java.time.Instant read(String json); "
                + "@Write String write(java.time.Instant value); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(generated.contains("ValueCodec.INSTANT_STR"), generated);
        assertTrue(generated.contains("ValueCodec.INSTANT_EPOCH_MILLIS"), generated);
        assertFalse(generated.contains("TypeRegistry"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> binderType = loader.loadClass("fixture.Binder_Impl");
            Object binder = binderType.getConstructor().newInstance();
            Instant expected = Instant.ofEpochMilli(1704103200000L);
            assertEquals(expected, binderType.getMethod("read", String.class)
                    .invoke(binder, "1704103200000"));
            assertEquals(expected, binderType.getMethod("read", String.class)
                    .invoke(binder, "\"" + expected + "\""));
            assertEquals("\"" + expected + "\"", binderType.getMethod("write", Instant.class)
                    .invoke(binder, expected));
        }
    }

}
