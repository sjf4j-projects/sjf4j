package org.sjf4j.util;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeKind;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OptionalSupportTest {
    @Test
    void wrapsAndUnwrapsOneLayer() {
        assertRoundTrip(NodeKind.OPTIONAL, "x", Optional.of("x"), Optional.empty());
        assertRoundTrip(NodeKind.OPTIONAL_INT, 1, OptionalInt.of(1), OptionalInt.empty());
        assertRoundTrip(NodeKind.OPTIONAL_LONG, 2L, OptionalLong.of(2L), OptionalLong.empty());
        assertRoundTrip(NodeKind.OPTIONAL_DOUBLE, 3.5, OptionalDouble.of(3.5), OptionalDouble.empty());
        Optional<String> inner = Optional.empty();
        assertSame(inner, OptionalSupport.unwrap(Optional.of(inner), NodeKind.OPTIONAL));
        assertEquals(Optional.of(inner), OptionalSupport.wrap(inner, NodeKind.OPTIONAL));
        assertThrows(IllegalArgumentException.class, () -> OptionalSupport.wrap("x", NodeKind.VALUE_STRING));
        assertThrows(IllegalArgumentException.class, () -> OptionalSupport.unwrap("x", NodeKind.VALUE_STRING));
    }

    private static void assertRoundTrip(NodeKind kind, Object content, Object present, Object empty) {
        assertEquals(content, OptionalSupport.unwrap(present, kind));
        assertNull(OptionalSupport.unwrap(empty, kind));
        assertEquals(present, OptionalSupport.wrap(content, kind));
        assertEquals(empty, OptionalSupport.wrap(null, kind));
    }

    @Test
    void cachesNativeMetadataWithoutBindingOrAdapters() {
        for (Class<?> clazz : new Class<?>[]{Optional.class, OptionalInt.class, OptionalLong.class, OptionalDouble.class}) {
            TypeInfo info = TypeRegistry.registerTypeInfo(clazz);
            assertFalse(info.isNone());
            assertSame(info, TypeRegistry.registerTypeInfo(clazz));
            assertEquals(NodeKind.plainOf(clazz), info.optionalKind);
            assertNull(info.pojoInfo);
            assertNull(info.containerInfo);
            assertNull(info.valueSet);
            assertNull(info.oneOfInfo);
            assertNull(info.externalNode);
        }
        assertNull(TypeRegistry.registerTypeInfo(String.class).optionalKind);
    }
}
