package org.sjf4j.backend.jackson3.binding;

import tools.jackson.core.io.SerializedString;

/** Prepared string value for repeated writes, such as enum constants. */
public final class Jackson3CompiledString {
    public final SerializedString serialized;

    /**
     * Prepares a non-null string value.
     * @param value the string value
     */
    public Jackson3CompiledString(String value) {
        this.serialized = new SerializedString(value);
    }
}
