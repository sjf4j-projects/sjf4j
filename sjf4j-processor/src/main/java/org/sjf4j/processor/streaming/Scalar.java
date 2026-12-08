package org.sjf4j.processor.streaming;

/** Scalar operation independent of a consumer's binding plan. */
public enum Scalar {
    STRING("String"), CHARACTER("Char"), BOOLEAN("Boolean"), BYTE("Byte"),
    SHORT("Short"), INT("Int"), LONG("Long"), FLOAT("Float"), DOUBLE("Double"),
    NUMBER("Number"), BIG_INTEGER("BigInteger"), BIG_DECIMAL("BigDecimal");

    final String suffix;

    Scalar(String suffix) {
        this.suffix = suffix;
    }
}
