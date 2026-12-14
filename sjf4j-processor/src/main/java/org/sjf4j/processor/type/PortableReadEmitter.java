package org.sjf4j.processor.type;

/**
 * Emits backend-independent scalar and enum reads from a portable streaming parser.
 *
 * <p>Backend-specific cursor operations belong to the consuming Compiled feature.
 * This emitter only describes the common {@code StreamingParser} contract.</p>
 */
public final class PortableReadEmitter {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";

    private PortableReadEmitter() {
    }

    public static String scalarRead(String parser, Scalar scalar,
                                    boolean primitive, boolean exactNumbers) {
        String suffix = scalar.suffix;
        switch (scalar) {
            case NUMBER:
                if (exactNumbers) suffix += "Exact";
                break;
            case STRING:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                break;
            default:
                if (primitive) suffix += "Value";
        }
        return parser + ".read" + suffix + "()";
    }

    public static String enumRead(String parser, String enumType, boolean exactNumbers) {
        String config = exactNumbers
                ? "org.sjf4j.NodeConfig.EXACT_NUMBERS"
                : "org.sjf4j.NodeConfig.DEFAULT";
        return "(" + enumType + ") " + STREAMING_IO + ".readEnum("
                + parser + ", " + enumType + ".class, " + config + ")";
    }
}
