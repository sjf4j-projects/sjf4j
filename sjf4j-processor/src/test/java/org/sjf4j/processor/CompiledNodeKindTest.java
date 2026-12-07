package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.processor.type.CompiledNodeKind;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CompiledNodeKindTest {

    @Test
    void sharedRepresentationsRetainRuntimeJsonSemantics() {
        for (CompiledNodeKind kind : CompiledNodeKind.values()) {
            if (kind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) continue;
            NodeKind runtime = NodeKind.valueOf(kind.name());
            assertEquals(runtime.jsonType(), kind.jsonType(), kind.name());
            assertEquals(runtime.isNumber(), kind.isNumber(), kind.name());
            assertEquals(runtime.isString(), kind.isString(), kind.name());
            assertEquals(runtime.isBoolean(), kind.isBoolean(), kind.name());
            assertEquals(runtime.isValueCodec(), kind.isValueCodec(), kind.name());
            assertEquals(runtime.isOptional(), kind.isOptional(), kind.name());
            assertEquals(runtime.isValue(), kind.isValue(), kind.name());
            assertEquals(runtime.isObject(), kind.isObject(), kind.name());
            assertEquals(runtime.isArray(), kind.isArray(), kind.name());
            assertEquals(runtime.isRaw(), kind.isRaw(), kind.name());
        }
    }

    @Test
    void dynamicRepresentationHasNoStaticShape() {
        CompiledNodeKind kind = CompiledNodeKind.COMPILE_TIME_UNKNOWN;
        assertEquals(JsonType.UNKNOWN, kind.jsonType());
        assertFalse(kind.isValue());
        assertFalse(kind.isObject());
        assertFalse(kind.isArray());
        assertFalse(kind.isRaw());
        assertFalse(kind.isValueCodec());
        assertFalse(kind.isOptional());
    }
}
