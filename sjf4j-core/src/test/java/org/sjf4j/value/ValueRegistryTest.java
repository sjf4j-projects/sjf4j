package org.sjf4j.value;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.exception.BindingException;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.value.ValueRegistry;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ValueRegistryTest {

    @NodeValue
    static class ConstructorValue {
        final String value;

        @RawToValue
        ConstructorValue(String value) {
            this.value = value;
        }

        @ValueToRaw
        String encode() {
            return value;
        }
    }

    @NodeValue
    static class MissingValueToRaw {
        @RawToValue
        static MissingValueToRaw decode(String value) {
            return new MissingValueToRaw();
        }
    }

    @Test
    void resolvesRawToValueConstructor() {
        ValueSet infos = ValueRegistry.resolve(ConstructorValue.class);

        assertNotNull(infos);
        assertEquals(1, infos.stringInfos.length);
        assertEquals("value", infos.defaultInfo.valueToRaw(new ConstructorValue("value")));
        assertEquals("value", ((ConstructorValue) infos.defaultInfo.rawToValue("value")).value);
    }

    @Test
    void rejectsObjectRawTypeWhenRegisteringValueInfoDirectly() {
        ValueInfo valueInfo = new ValueInfo(null, ConstructorValue.class, Object.class,
                null, null, null, null);

        assertThrows(BindingException.class, () -> ValueRegistry.register(valueInfo, false));
    }

    @Test
    void rejectsNonWireRawTypes() {
        for (Class<?> raw : new Class<?>[]{
                Character.class, Void.class, Object.class, String[].class
        }) {
            ValueInfo valueInfo = new ValueInfo(null, ConstructorValue.class, raw,
                    null, null, null, null);
            assertThrows(BindingException.class, () -> ValueRegistry.register(valueInfo, false));
        }
    }

    @Test
    void rejectsOptionalCodecsForNativeWrappers() {
        assertThrows(BindingException.class,
                () -> ValueRegistry.register(new OptionalStringCodec(), null, false));

        for (Class<?> type : new Class<?>[]{
                Optional.class, OptionalInt.class, OptionalLong.class, OptionalDouble.class
        }) {
            ValueInfo valueInfo = new ValueInfo(null, type, String.class,
                    null, null, null, null);
            BindingException error = assertThrows(BindingException.class,
                    () -> ValueRegistry.register(valueInfo, false));
            assertEquals("cannot register ValueCodec for native OBNT type '" +
                    type.getName() + "'", error.getMessage());
        }
    }

    @Test
    void missingValueToRawReportsAnnotationFullyQualifiedName() {
        BindingException error = assertThrows(BindingException.class,
                () -> ValueRegistry.resolve(MissingValueToRaw.class));

        assertEquals("missing @" + ValueToRaw.class.getName() + " method in " +
                MissingValueToRaw.class.getName(), error.getMessage());
    }

    static class OptionalStringCodec implements ValueCodec<Optional, String> {
        @Override
        public String valueToRaw(Optional value) {
            return String.valueOf(value.get());
        }

        @Override
        public Optional rawToValue(String raw) {
            return Optional.of(raw);
        }

        @Override
        public Class<Optional> valueClazz() {
            return Optional.class;
        }

        @Override
        public Class<String> rawClazz() {
            return String.class;
        }
    }
}
