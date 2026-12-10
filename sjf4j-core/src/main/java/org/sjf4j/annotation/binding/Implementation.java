package org.sjf4j.annotation.binding;

/** Selects the generated binding implementation without changing the backend. */
public enum Implementation {

    /** Prefer backend-native instructions where supported, otherwise use portable operations. */
    NATIVE_FIRST,

    /** Use the common StreamingParser and StreamingGenerator operation contracts. */
    PORTABLE

}
