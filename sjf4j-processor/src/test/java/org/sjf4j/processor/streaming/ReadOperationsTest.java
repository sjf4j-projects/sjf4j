package org.sjf4j.processor.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.streaming.ReadOperations.Scalar;

import static org.junit.jupiter.api.Assertions.*;

class ReadOperationsTest {

    @Test
    void logicalScalars() {
        ReadOperations reads = ReadOperations.forBackend(Backend.SIMPLE);
        assertFalse(reads.nativeContainers());
        assertEquals("p.readIntValue()", reads.scalarRead("p", Scalar.INT, true, false));
        assertEquals("p.readInt()", reads.scalarRead("p", Scalar.INT, false, false));
        assertEquals("p.readNumberExact()", reads.scalarRead("p", Scalar.NUMBER, false, true));
        assertEquals("p.readCharValue()", reads.scalarRead("p", Scalar.CHARACTER, true, false));
        assertEquals("p.readString()", reads.scalarRead("p", Scalar.STRING, false, false));
        assertEquals("normal", reads.arrayElementReadExpression(Scalar.STRING, false, "normal"));
    }

    @Test
    void nativeFastPaths() {
        ReadOperations jackson = ReadOperations.forBackend(Backend.JACKSON2);
        assertTrue(jackson.nativeContainers());
        assertEquals("parser.readCurrentString()", jackson.arrayElementReadExpression(Scalar.STRING, false, "normal"));
        assertEquals("normal", jackson.arrayElementReadExpression(Scalar.INT, true, "normal"));
        assertEquals("matcher.matchNext(nativeParser, expectedNameIndex)", jackson.nameMatchExpression("matcher"));
        ReadOperations fastjson2 = ReadOperations.forBackend(Backend.FASTJSON2);
        assertTrue(fastjson2.nativeContainers());
        assertEquals("nativeParser.readInt32Value()", fastjson2.arrayElementReadExpression(Scalar.INT, true, "normal"));
        assertEquals("normal", fastjson2.arrayElementReadExpression(Scalar.INT, false, "normal"));
        assertEquals("normal", fastjson2.arrayElementReadExpression(null, false, "normal"));
        assertEquals("parser.getIntValue()", Jackson3NativeReadOperations.scalarRead(Scalar.INT, true));
    }
}
