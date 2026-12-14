package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.NodeConfig;
import org.sjf4j.value.ValueRegistry;

import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Compiled implementations use fixed semantics, independently of runtime and backend configuration. */
class CompiledNodeConfigInjectionTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void compiledMappersAndBindersUseFixedValueFormats() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Token.java",
                "package fixture; public final class Token { "
                + "public final String value; public Token(String value) { this.value = value; } }");
        sources.put("fixture/Codecs.java",
                "package fixture; import org.sjf4j.annotation.node.NodeValue; "
                + "import org.sjf4j.value.ValueCodec; "
                + "public interface Codecs { "
                + "@NodeValue public static final ValueCodec<Token,String> DEFAULT = "
                + "new ValueCodec.SimpleValueCodec<>(Token.class, String.class, "
                + "v -> \"d:\" + v.value, s -> new Token(s.substring(2))); "
                + "@NodeValue(format=\"alternate\") public static final ValueCodec<Token,String> ALTERNATE = "
                + "new ValueCodec.SimpleValueCodec<>(Token.class, String.class, "
                + "v -> \"a:\" + v.value, s -> new Token(s.substring(2))); }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper extends Codecs { "
                + "Token decode(String source); String encode(Token source); }");
        sources.put("fixture/Source.java",
                "package fixture; public class Source { public Token token; }");
        sources.put("fixture/Target.java",
                "package fixture; public class Target { public String token; }");
        sources.put("fixture/Outer.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper(importing={Mapper.class}) public interface Outer { "
                + "Target map(Source source); }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                + "import java.io.IOException; "
                + "@CompiledBinder(backend=Backend.SIMPLE) public interface Binder extends Codecs { "
                + "@Read Token read(String json) throws IOException; "
                + "@Write String write(Token token) throws IOException; "
                + "@Write String writeBean(Bean bean) throws IOException; }");
        sources.put("fixture/Bean.java",
                "package fixture; public class Bean { public String name = \"x\"; public String empty; }");

        NavigatorTestCompiler.Result compiled =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        String mapperSource = compiled.generatedSource("fixture/Mapper_Impl.java");
        String binderSource = compiled.generatedSource("fixture/Binder_Impl.java");
        assertFalse(mapperSource.contains("NodeConfig config)"), mapperSource);
        assertFalse(mapperSource.contains("NodeMapper.to("), mapperSource);
        assertTrue(mapperSource.contains("Codecs.DEFAULT.rawToValue("), mapperSource);
        assertTrue(mapperSource.contains("Codecs.DEFAULT.valueToRaw("), mapperSource);
        String outerSource = compiled.generatedSource("fixture/Outer_Impl.java");
        assertTrue(outerSource.contains("CompiledInstances.create("), outerSource);
        assertFalse(outerSource.contains("CompiledInstances.global("), outerSource);
        assertFalse(binderSource.contains("NodeConfig config)"), binderSource);
        assertFalse(binderSource.contains("config.valueFormat("), binderSource);
        assertFalse(mapperSource.contains("org.sjf4j.Nodes."), mapperSource);
        assertFalse(binderSource.contains("org.sjf4j.Nodes."), binderSource);

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Class<?> tokenClass = loader.loadClass("fixture.Token");
            ValueRegistry.register((org.sjf4j.value.ValueCodec<?, ?>) loader.loadClass("fixture.Codecs")
                    .getField("ALTERNATE").get(null), "alternate", true);

            Class mapperInterface = loader.loadClass("fixture.Mapper");
            Class binderInterface = loader.loadClass("fixture.Binder");
            Object defaultMapper = CompiledInstances.create(mapperInterface);
            Object defaultBinder = CompiledInstances.create(binderInterface);
            assertNotSame(defaultMapper, CompiledInstances.create(mapperInterface));
            assertNotSame(defaultBinder, CompiledInstances.create(binderInterface));

            NodeConfig config = new NodeConfig(Map.of(tokenClass, "alternate"), false);
            Object anotherMapper = CompiledInstances.create(mapperInterface);
            Object configuredBinder = CompiledTestBinders.create(binderInterface, "SIMPLE", config);
            assertNotSame(defaultMapper, anotherMapper);
            assertNotSame(defaultBinder, configuredBinder);
            assertNotSame(anotherMapper, CompiledInstances.create(mapperInterface));

            Object token = tokenClass.getConstructor(String.class).newInstance("hello");
            assertEquals("d:hello", mapperInterface.getMethod("encode", tokenClass)
                    .invoke(defaultMapper, token));
            assertEquals("d:hello", mapperInterface.getMethod("encode", tokenClass)
                    .invoke(anotherMapper, token));

            assertEquals("hello", tokenClass.getField("value").get(
                    mapperInterface.getMethod("decode", String.class).invoke(defaultMapper, "d:hello")));
            assertEquals("hello", tokenClass.getField("value").get(
                    mapperInterface.getMethod("decode", String.class).invoke(anotherMapper, "d:hello")));

            assertEquals("\"d:hello\"", binderInterface.getMethod("write", tokenClass)
                    .invoke(defaultBinder, token));
            assertEquals("\"d:hello\"", binderInterface.getMethod("write", tokenClass)
                    .invoke(configuredBinder, token));
            assertEquals("hello", tokenClass.getField("value").get(
                    binderInterface.getMethod("read", String.class).invoke(configuredBinder, "\"d:hello\"")));

            Class outerInterface = loader.loadClass("fixture.Outer");
            Class<?> sourceClass = loader.loadClass("fixture.Source");
            Class<?> targetClass = loader.loadClass("fixture.Target");
            Object source = sourceClass.getConstructor().newInstance();
            sourceClass.getField("token").set(source, token);
            Object defaultOuter = CompiledInstances.create(outerInterface);
            Object anotherOuter = CompiledInstances.create(outerInterface);
            Object defaultTarget = outerInterface.getMethod("map", sourceClass)
                    .invoke(defaultOuter, source);
            Object alternateTarget = outerInterface.getMethod("map", sourceClass)
                    .invoke(anotherOuter, source);
            assertEquals("d:hello", targetClass.getField("token").get(defaultTarget));
            assertEquals("d:hello", targetClass.getField("token").get(alternateTarget));

            Class<?> beanClass = loader.loadClass("fixture.Bean");
            Object bean = beanClass.getConstructor().newInstance();
            String defaultJson = (String) binderInterface.getMethod("writeBean", beanClass)
                    .invoke(defaultBinder, bean);
            String configuredJson = (String) binderInterface.getMethod("writeBean", beanClass)
                    .invoke(configuredBinder, bean);
            assertTrue(defaultJson.contains("\"empty\":null"), defaultJson);
            assertTrue(configuredJson.contains("\"empty\":null"), configuredJson);
            assertTrue(configuredJson.contains("\"name\":\"x\""), configuredJson);
        }
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void allJsonBackendsIgnoreInjectedDefaultCodecFormatAndNullPolicy() throws Exception {
        String[] backends = {"SIMPLE", "JACKSON2", "JACKSON3", "GSON", "FASTJSON2", "JSONP"};
        for (String backend : backends) {
            NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Bean.java",
                    "package fixture; import java.time.Instant; "
                    + "public class Bean { public Instant when; public String empty; "
                    + "public Address address; }",
                    "fixture/Address.java",
                    "package fixture; public class Address { "
                    + "public String street = \"Main\"; public int zip = 12345; }",
                    "fixture/Binder.java",
                    "package fixture; import java.io.IOException; "
                    + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "@CompiledBinder(backend=Backend." + backend + ") "
                    + "public interface Binder { "
                    + "@Read Bean read(String json) throws IOException; "
                    + "@Write String write(Bean bean) throws IOException; }"
            ), CodegenProcessor.class);
            if (!compiled.success) System.err.println(backend + ": " + compiled.diagnostics());
            assertTrue(compiled.success, backend + ": " + compiled.diagnostics());

            try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
                Class type = loader.loadClass("fixture.Binder");
                Class<?> beanType = loader.loadClass("fixture.Bean");
                Object bean = beanType.getConstructor().newInstance();
                beanType.getField("when").set(bean, java.time.Instant.parse("2024-01-01T10:00:00Z"));
                beanType.getField("address").set(bean,
                        loader.loadClass("fixture.Address").getConstructor().newInstance());

                NodeConfig config = new NodeConfig(
                        Map.of(java.time.Instant.class, "epochMillis"), false);
                Object defaults = CompiledInstances.create(type);
                Object configured = CompiledTestBinders.create(type, backend, config);
                String standard = (String) type.getMethod("write", beanType).invoke(defaults, bean);
                String custom = (String) type.getMethod("write", beanType).invoke(configured, bean);
                assertTrue(standard.contains("2024-01-01T10:00:00Z"), backend + ": " + standard);
                assertTrue(standard.contains("\"street\":\"Main\""), backend + ": " + standard);
                assertTrue(standard.contains("\"empty\":null"), backend + ": " + standard);
                assertTrue(custom.contains("2024-01-01T10:00:00Z"), backend + ": " + custom);
                assertTrue(custom.contains("\"street\":\"Main\""), backend + ": " + custom);
                assertTrue(custom.contains("\"empty\":null"), backend + ": " + custom);

                Object decoded = type.getMethod("read", String.class).invoke(configured, custom);
                assertEquals(java.time.Instant.parse("2024-01-01T10:00:00Z"),
                        beanType.getField("when").get(decoded), backend);
            }
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void navigatorAndJdbcMapperSupportIndependentInstances() throws Exception {
        NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(Map.of(
                "fixture/Paths.java",
                "package fixture; import java.util.Map; "
                + "import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface Paths { "
                + "@GetByPath(\"$.name\") String getName(Map<String, String> source); }",
                "fixture/Row.java",
                "package fixture; public class Row { public String name; }",
                "fixture/Rows.java",
                "package fixture; import java.sql.ResultSet; "
                + "import org.sjf4j.annotation.mapping.Mapping; "
                + "import org.sjf4j.annotation.mapping.jdbc.CompiledJdbcMapper; "
                + "@CompiledJdbcMapper public interface Rows { "
                + "@Mapping(target=\"name\", source=\"name\") "
                + "Row read(ResultSet rs); }"
        ), CodegenProcessor.class);
        assertTrue(compiled.success, compiled.diagnostics());
        assertFalse(compiled.generatedSource("fixture/Paths_Impl.java")
                .contains("NodeConfig config)"));
        assertFalse(compiled.generatedSource("fixture/Rows_Impl.java")
                .contains("NodeConfig config)"));

        try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
            Class pathsType = loader.loadClass("fixture.Paths");
            Class rowsType = loader.loadClass("fixture.Rows");
            Object navigator = CompiledInstances.create(pathsType);
            assertNotSame(navigator, CompiledInstances.create(pathsType));
            assertEquals("Alice", pathsType.getMethod("getName", Map.class)
                    .invoke(navigator, Map.of("name", "Alice")));

            Object jdbcMapper = CompiledInstances.create(rowsType);
            assertNotSame(jdbcMapper, CompiledInstances.create(rowsType));
            java.util.concurrent.atomic.AtomicBoolean advanced =
                    new java.util.concurrent.atomic.AtomicBoolean();
            // Compiled JDBC mapping resolves column indexes through ResultSetMetaData.
            java.sql.ResultSetMetaData metadata = (java.sql.ResultSetMetaData)
                    java.lang.reflect.Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[]{java.sql.ResultSetMetaData.class},
                            (proxy, method, args) -> {
                                if ("getColumnCount".equals(method.getName())) return 1;
                                if ("getColumnLabel".equals(method.getName())) return "name";
                                throw new UnsupportedOperationException(method.getName());
                            });
            java.sql.ResultSet resultSet = (java.sql.ResultSet)
                    java.lang.reflect.Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[]{java.sql.ResultSet.class},
                            (proxy, method, args) -> {
                                if ("next".equals(method.getName())) {
                                    return advanced.compareAndSet(false, true);
                                }
                                if ("getString".equals(method.getName())
                                        || "getObject".equals(method.getName())) return "Alice";
                                if ("wasNull".equals(method.getName())) return false;
                                if ("getMetaData".equals(method.getName())) return metadata;
                                throw new UnsupportedOperationException(method.getName());
                            });
            Object row = rowsType.getMethod("read", java.sql.ResultSet.class)
                    .invoke(jdbcMapper, resultSet);
            assertEquals("Alice", loader.loadClass("fixture.Row").getField("name").get(row));
        }
    }

    @Test
    void createRejectsNullBackend() {
        assertThrows(NullPointerException.class,
                () -> CompiledInstances.create(Runnable.class, null));
    }
}
