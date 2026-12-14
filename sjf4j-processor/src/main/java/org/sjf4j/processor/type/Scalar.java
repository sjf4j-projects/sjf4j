package org.sjf4j.processor.type;

/** Scalar operations supported by compiled streaming operations. */
public enum Scalar {
    STRING("String"), CHARACTER("Char"), BOOLEAN("Boolean"), BYTE("Byte"),
    SHORT("Short"), INT("Int"), LONG("Long"), FLOAT("Float"), DOUBLE("Double"),
    NUMBER("Number"), BIG_INTEGER("BigInteger"), BIG_DECIMAL("BigDecimal");

    public final String suffix;

    Scalar(String suffix) {
        this.suffix = suffix;
    }
}
