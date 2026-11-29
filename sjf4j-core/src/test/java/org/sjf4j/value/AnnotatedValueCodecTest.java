package org.sjf4j.value;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.BindingException;
import org.sjf4j.meta.TypeRegistry;

import java.time.Instant;
import java.time.LocalDate;
import java.lang.reflect.Field;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for explicit codec registration and built-in formats. */
class AnnotatedValueCodecTest {

    static final class Key {
        final String text;
        Key(String text) { this.text = text; }
    }

    static ValueCodec<Key, String> codec(String suffix) {
        return new ValueCodec.SimpleValueCodec<>(Key.class, String.class,
                v -> v.text + suffix, raw -> new Key(raw + suffix));
    }

    public interface KeyCodecs {
        @NodeValue(format = "expanded")
        public static final ValueCodec<Key, String> A_EXPANDED = codec("!");

        @NodeValue(format = "short", defaultCodec = true)
        public static final ValueCodec<Key, String> Z_DEFAULT = codec("");
    }

    @Test
    void discoversBuiltinsAndPreservesDefaultAndNamedFormats() throws IllegalAccessException {
        int annotated = 0;
        for (Field field : ValueCodec.class.getDeclaredFields()) {
            NodeValue annotation = field.getAnnotation(NodeValue.class);
            if (annotation == null) continue;
            annotated++;
            ValueCodec<?, ?> codec = (ValueCodec<?, ?>) field.get(null);
            assertSame(codec, TypeRegistry.requireRegisteredValueInfo(
                    codec.valueClazz(), annotation.format()).codec);
            if (annotation.defaultCodec() || annotation.format().isEmpty()) {
                assertSame(codec, ValueRegistry.resolve(codec.valueClazz()).defaultInfo.codec);
            }
        }
        assertEquals(27, annotated);

        assertEquals(String.class, TypeRegistry.requireRegisteredValueInfo(UUID.class, null).rawClazz);
        assertEquals("standard", TypeRegistry.requireRegisteredValueInfo(UUID.class, null).valueFormat);
        assertSame(ValueCodec.UUID_CODEC, TypeRegistry.requireRegisteredValueInfo(UUID.class, "standard").codec);
        assertThrows(BindingException.class,
                () -> TypeRegistry.requireRegisteredValueInfo(UUID.class, "canonical"));
        assertThrows(BindingException.class,
                () -> TypeRegistry.requireRegisteredValueInfo(UUID.class, ""));
        assertThrows(BindingException.class,
                () -> TypeRegistry.requireRegisteredValueInfo(LocalDate.class, ""));
        assertNotNull(TypeRegistry.requireRegisteredValueInfo(UUID.class, null).streamParser);
        assertNotNull(TypeRegistry.requireRegisteredValueInfo(UUID.class, null).streamGenerator);
        assertEquals(String.class, TypeRegistry.requireRegisteredValueInfo(Instant.class, null).rawClazz);
        assertEquals("iso", TypeRegistry.requireRegisteredValueInfo(Instant.class, null).valueFormat);
        assertEquals("iso", TypeRegistry.requireRegisteredValueInfo(Instant.class, "iso").valueFormat);
        assertEquals("iso", ValueRegistry.resolve(Instant.class).stringInfos[0].valueFormat);
        assertEquals("epochMillis", ValueRegistry.resolve(Instant.class).numberInfos[0].valueFormat);
        assertEquals(Long.class, TypeRegistry.requireRegisteredValueInfo(Instant.class, "epochMillis").rawClazz);
        assertSame(ValueCodec.LOCAL_DATE,
                TypeRegistry.requireRegisteredValueInfo(LocalDate.class, null).codec);
    }

    @Test
    void registersExplicitDefaultAndNamedFormat() {
        ValueRegistry.register(KeyCodecs.Z_DEFAULT, "short", true);
        ValueRegistry.register(KeyCodecs.A_EXPANDED, "expanded", false);

        ValueSet resolved = ValueRegistry.resolve(Key.class);
        assertEquals(2, resolved.stringInfos.length);
        assertEquals("short", resolved.defaultInfo.valueFormat);
        assertEquals("expanded", TypeRegistry.requireRegisteredValueInfo(Key.class, "expanded").valueFormat);
        assertEquals("short", TypeRegistry.requireRegisteredValueInfo(Key.class, "short").valueFormat);
        Sjf4j json = Sjf4j.builder().build();
        assertEquals("abc", json.fromJson("\"abc\"", Key.class).text);
        assertEquals("\"abc\"", json.toJsonString(new Key("abc")));
        assertEquals("a", ((Key) resolved.defaultInfo.rawToValue("a")).text);
        assertEquals("a!", ((Key) TypeRegistry.requireRegisteredValueInfo(Key.class, "expanded")
                .rawToValue("a")).text);
    }

    static final class NamedOnly {
        final String value;
        NamedOnly(String value) { this.value = value; }
    }

    public interface NamedOnlyCodecs {
        @NodeValue(format = "zzz")
        public static final ValueCodec<NamedOnly, String> B_ZZZ =
                new ValueCodec.SimpleValueCodec<>(NamedOnly.class, String.class,
                        x -> x.value, NamedOnly::new);

        @NodeValue(format = "aaa")
        public static final ValueCodec<NamedOnly, String> A_AAA =
                new ValueCodec.SimpleValueCodec<>(NamedOnly.class, String.class,
                        x -> x.value, NamedOnly::new);
    }

    public interface NamedOnlyPreferred {
        @NodeValue(format = "preferred", defaultCodec = true)
        public static final ValueCodec<NamedOnly, String> PREFERRED =
                new ValueCodec.SimpleValueCodec<>(NamedOnly.class, String.class,
                        x -> x.value, NamedOnly::new);
    }

    @Test
    void namedOnlyFormatsHaveStableOrder() {
        ValueRegistry.register(NamedOnlyCodecs.A_AAA, "aaa", false);
        ValueRegistry.register(NamedOnlyCodecs.B_ZZZ, "zzz", false);
        assertEquals("aaa", ValueRegistry.resolve(NamedOnly.class).stringInfos[0].valueFormat);
        assertEquals("zzz", ValueRegistry.resolve(NamedOnly.class).stringInfos[1].valueFormat);
        ValueRegistry.register(NamedOnlyPreferred.PREFERRED, "preferred", true);
        assertEquals("preferred", ValueRegistry.resolve(NamedOnly.class).defaultInfo.valueFormat);
    }

    @Test
    void rejectsDuplicateFormats() {
        ValueRegistry.register(codecForDuplicate(), "same", false);
        assertThrows(BindingException.class,
                () -> ValueRegistry.register(codecForDuplicate(), "same", false));
    }

    static final class Duplicate {
        final String value;
        Duplicate(String value) { this.value = value; }
    }

    private static ValueCodec<Duplicate, String> codecForDuplicate() {
        return new ValueCodec.SimpleValueCodec<>(Duplicate.class, String.class,
                value -> value.value, Duplicate::new);
    }
    @Test
    void localMetadataDoesNotRegisterAndValidatesDeclaration() {
        ValueInfo info = ValueInfo.ofCodec("standard", UUID.class, String.class, ValueCodec.UUID_CODEC);
        assertSame(ValueCodec.UUID_CODEC, info.codec);
        assertThrows(BindingException.class, () ->
                ValueInfo.ofCodec("", UUID.class, Long.class, ValueCodec.UUID_CODEC));
        assertThrows(BindingException.class, () ->
                ValueInfo.ofCodec("", UUID.class, String.class, null));
        assertThrows(BindingException.class, () -> info.withPattern("yyyy"));
        ValueInfo patterned = ValueInfo.ofCodec("iso", LocalDate.class, String.class, ValueCodec.LOCAL_DATE)
                .withPattern("yyyy/MM/dd");
        assertEquals("2024/01/02", patterned.valueToRaw(LocalDate.of(2024, 1, 2)));
        ValueCodec<Duplicate, Object> unsupported = new ValueCodec.SimpleValueCodec<>(
                Duplicate.class, Object.class, value -> value.value, raw -> new Duplicate(raw.toString()));
        assertThrows(BindingException.class, () ->
                ValueInfo.ofCodec("", Duplicate.class, Object.class, unsupported));
    }

}
