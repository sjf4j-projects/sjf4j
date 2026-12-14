package org.sjf4j.processor.type.streaming;

import org.sjf4j.processor.type.Scalar;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PortableReadEmitterTest {

    @Test
    void emitsPortableScalarReads() {
        assertEquals("parser.readString()",
                PortableReadEmitter.scalarRead("parser", Scalar.STRING, false, false));
        assertEquals("parser.readCharValue()",
                PortableReadEmitter.scalarRead("parser", Scalar.CHARACTER, true, false));
        assertEquals("parser.readBooleanValue()",
                PortableReadEmitter.scalarRead("parser", Scalar.BOOLEAN, true, false));
        assertEquals("parser.readByte()",
                PortableReadEmitter.scalarRead("parser", Scalar.BYTE, false, false));
        assertEquals("parser.readShortValue()",
                PortableReadEmitter.scalarRead("parser", Scalar.SHORT, true, false));
        assertEquals("parser.readIntValue()",
                PortableReadEmitter.scalarRead("parser", Scalar.INT, true, false));
        assertEquals("parser.readLong()",
                PortableReadEmitter.scalarRead("parser", Scalar.LONG, false, false));
        assertEquals("parser.readFloatValue()",
                PortableReadEmitter.scalarRead("parser", Scalar.FLOAT, true, false));
        assertEquals("parser.readDouble()",
                PortableReadEmitter.scalarRead("parser", Scalar.DOUBLE, false, false));
        assertEquals("parser.readNumberExact()",
                PortableReadEmitter.scalarRead("parser", Scalar.NUMBER, false, true));
        assertEquals("parser.readBigInteger()",
                PortableReadEmitter.scalarRead("parser", Scalar.BIG_INTEGER, false, false));
        assertEquals("parser.readBigDecimal()",
                PortableReadEmitter.scalarRead("parser", Scalar.BIG_DECIMAL, false, false));
    }

    @Test
    void emitsPortableEnumReadsWithSelectedNumberConfig() {
        assertEquals("(example.Status) org.sjf4j.binding.StreamingIO.readEnum("
                        + "parser, example.Status.class, org.sjf4j.NodeConfig.DEFAULT)",
                PortableReadEmitter.enumRead("parser", "example.Status", false));
        assertEquals("(example.Status) org.sjf4j.binding.StreamingIO.readEnum("
                        + "parser, example.Status.class, org.sjf4j.NodeConfig.EXACT_NUMBERS)",
                PortableReadEmitter.enumRead("parser", "example.Status", true));
    }
}
