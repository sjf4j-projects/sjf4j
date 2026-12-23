package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.io.SerializedString;

/** Prepared string value for repeated writes, such as enum constants. */
public final class Jackson2CompiledString {
    public final SerializedString serialized;

    /**
     * Prepares a non-null string value.
     * @param value the string value
     */
    public Jackson2CompiledString(String value) {
        this.serialized = new SerializedString(value);
    }
}
