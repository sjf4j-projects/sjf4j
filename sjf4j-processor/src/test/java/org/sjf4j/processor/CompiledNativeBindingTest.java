package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompiledNativeBindingTest {

    @ParameterizedTest
    @ValueSource(strings = {"JACKSON2", "JACKSON3", "FASTJSON2", "GSON"})
    void mixedCodecAndContainerGraphUsesNativeBinding(String backend) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java", """
                    package fixture;
                    import java.util.*;
                    import java.time.*;
                    import java.math.BigDecimal;
                    public class Model {
                        public UUID id;
                        public LocalDate day;
                        public OffsetDateTime time;
                        public BigDecimal amount;
                        public Status status;
                        public Map<String, UUID> ids;
                        public int[] counts;
                        public Set<String> tags;
                        public Optional<UUID> optional;
                        public Model child;
                        public enum Status { NEW, ACTIVE }
                    }
                    """,
                "fixture/Binder.java", """
                    package fixture;
                    import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                    @CompiledBinder(backend=Backend.%s) public interface Binder {
                        @Read Model read(byte[] json);
                        @Write byte[] write(Model value);
                    }
                    """.formatted(backend),
                "fixture/Portable.java", """
                    package fixture;
                    import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                    @CompiledBinder(backend=Backend.%s, implementation=Implementation.PORTABLE)
                    public interface Portable extends Binder {}
                    """.formatted(backend)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String nativeSource = result.generatedSource("fixture/Binder_Impl.java");
        String portableSource = result.generatedSource("fixture/Portable_Impl.java");
        boolean gson = backend.equals("GSON");
        assertEquals(!gson, nativeSource.contains("_readModelNative("), nativeSource);
        assertEquals(!gson, nativeSource.contains(".nativeParser()"), nativeSource);
        if (!gson) assertTrue(nativeSource.contains("ValueCodec.UUID_CODEC"), nativeSource);
        boolean jackson = backend.startsWith("JACKSON");
        assertEquals(jackson || gson ? 0 : 1,
                nativeSource.split("\\.nativeGenerator\\(\\)", -1).length - 1, nativeSource);
        assertFalse(portableSource.contains(".nativeParser()"), portableSource);
        assertFalse(portableSource.contains(".nativeGenerator()"), portableSource);
        if (backend.startsWith("JACKSON")) {
            String prefix = backend.equals("JACKSON2") ? "Jackson2" : "Jackson3";
            assertTrue(nativeSource.contains(prefix + "CompiledName"), nativeSource);
            assertTrue(nativeSource.contains(prefix + "CompiledString"), nativeSource);
            assertTrue(nativeSource.contains("generator.beginObject();"), nativeSource);
            assertTrue(nativeSource.contains("generator.writeEncodedString("), nativeSource);
            assertFalse(nativeSource.contains(".serializedName,"), nativeSource);
            assertTrue(portableSource.contains(prefix + "CompiledName"), portableSource);
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> modelType = loader.loadClass("fixture.Model");
            Class<?> nativeType = loader.loadClass("fixture.Binder_Impl");
            Class<?> portableType = loader.loadClass("fixture.Portable_Impl");
            Object nativeBinder = nativeType.getConstructor().newInstance();
            Object portableBinder = portableType.getConstructor().newInstance();
            String id = "123e4567-e89b-12d3-a456-426614174000";
            byte[] input = ("""
                    {"id":"%s","day":"2024-05-01","time":"2024-05-01T10:20:30+02:00",
                    "amount":1.250,"status":"ACTIVE","ids":{"a":"%s","b":null},
                    "counts":[1,2],"tags":["a","b"],"optional":"%s",
                    "child":{"id":"%s"}}
                    """.formatted(id, id, id, id)).getBytes(StandardCharsets.UTF_8);
            Object value = nativeType.getMethod("read", byte[].class).invoke(nativeBinder, input);
            assertEquals(UUID.fromString(id), modelType.getField("id").get(value));
            assertEquals(LocalDate.parse("2024-05-01"), modelType.getField("day").get(value));
            assertEquals(OffsetDateTime.parse("2024-05-01T10:20:30+02:00"), modelType.getField("time").get(value));
            assertEquals(new BigDecimal("1.250"), modelType.getField("amount").get(value));
            assertArrayEquals(new int[]{1, 2}, (int[]) modelType.getField("counts").get(value));
            byte[] actual = (byte[]) nativeType.getMethod("write", modelType).invoke(nativeBinder, value);
            Object expectedValue = portableType.getMethod("read", byte[].class).invoke(portableBinder, input);
            byte[] expected = (byte[]) portableType.getMethod("write", modelType).invoke(portableBinder, expectedValue);
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            assertEquals(mapper.readTree(expected), mapper.readTree(actual), backend);
        }
    }
}
