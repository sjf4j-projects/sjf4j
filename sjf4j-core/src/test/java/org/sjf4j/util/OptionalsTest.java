package org.sjf4j.util;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeKind;
import org.sjf4j.TypeReference;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OptionalsTest {
    @Test
    void recognizesOnlyNativeOptionalClasses() {
        assertEquals(NodeKind.OPTIONAL, Optionals.kindOf(Optional.class));
        assertEquals(NodeKind.OPTIONAL_INT, Optionals.kindOf(OptionalInt.class));
        assertEquals(NodeKind.OPTIONAL_LONG, Optionals.kindOf(OptionalLong.class));
        assertEquals(NodeKind.OPTIONAL_DOUBLE, Optionals.kindOf(OptionalDouble.class));
        assertNull(Optionals.kindOf(String.class));
        assertNull(Optionals.kindOf(Object.class));
        assertNull(Optionals.kindOf(null));
    }

    @Test
    void wrapsAndUnwrapsOneLayer() {
        assertRoundTrip(NodeKind.OPTIONAL, "x", Optional.of("x"), Optional.empty());
        assertRoundTrip(NodeKind.OPTIONAL_INT, 1, OptionalInt.of(1), OptionalInt.empty());
        assertRoundTrip(NodeKind.OPTIONAL_LONG, 2L, OptionalLong.of(2L), OptionalLong.empty());
        assertRoundTrip(NodeKind.OPTIONAL_DOUBLE, 3.5, OptionalDouble.of(3.5), OptionalDouble.empty());
        Optional<String> inner = Optional.empty();
        assertSame(inner, Optionals.unwrap(Optional.of(inner), NodeKind.OPTIONAL));
        assertEquals(Optional.of(inner), Optionals.wrap(inner, NodeKind.OPTIONAL));
        assertThrows(IllegalArgumentException.class, () -> Optionals.wrap("x", NodeKind.VALUE_STRING));
        assertThrows(IllegalArgumentException.class, () -> Optionals.unwrap("x", NodeKind.VALUE_STRING));
    }

    @Test
    void unwrapsAllLayersOnlyForUnderlyingRepresentationInspection() {
        String value = "value";
        assertSame(value, Optionals.unwrapAll(value));
        assertEquals(7, Optionals.unwrapAll(Optional.of(OptionalInt.of(7))));
        assertEquals(8L, Optionals.unwrapAll(OptionalLong.of(8L)));
        assertEquals(9.5, Optionals.unwrapAll(OptionalDouble.of(9.5)));
        assertNull(Optionals.unwrapAll(Optional.empty()));
        assertNull(Optionals.unwrapAll(OptionalInt.empty()));
        assertNull(Optionals.unwrapAll(Optional.of(Optional.empty())));
    }

    @Test
    void resolvesOptionalContentFromDeclaredType() {
        Type nested = new TypeReference<Optional<List<String>>>() {}.getType();
        assertEquals(new TypeReference<List<String>>() {}.getType(),
                Optionals.contentType(nested, NodeKind.OPTIONAL));
        assertEquals(Object.class, Optionals.contentType(Optional.class, NodeKind.OPTIONAL));
        assertEquals(Object.class, Optionals.contentType(Object.class, NodeKind.OPTIONAL));
        assertEquals(Object.class, Optionals.contentType(null, NodeKind.OPTIONAL));
        assertEquals(Object.class, Optionals.contentType(new TypeReference<List<String>>() {}.getType(),
                NodeKind.OPTIONAL));
        assertEquals(Integer.class, Optionals.contentType(Object.class, NodeKind.OPTIONAL_INT));
        assertEquals(Long.class, Optionals.contentType(Object.class, NodeKind.OPTIONAL_LONG));
        assertEquals(Double.class, Optionals.contentType(Object.class, NodeKind.OPTIONAL_DOUBLE));
    }

    private static void assertRoundTrip(NodeKind kind, Object content, Object present, Object empty) {
        assertEquals(content, Optionals.unwrap(present, kind));
        assertNull(Optionals.unwrap(empty, kind));
        assertEquals(present, Optionals.wrap(content, kind));
        assertEquals(empty, Optionals.wrap(null, kind));
    }
}
