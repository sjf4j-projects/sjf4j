package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.io.SerializedString;

import java.io.IOException;

/** Shared native member writes for compiled Jackson 2 binders. */
public final class Jackson2NativeWriteSupport {
    private Jackson2NativeWriteSupport() {}

    /** Writes a prepared string member, including JSON null. */
    public static void writeStringMemberIncludeNulls(JsonGenerator generator, SerializedString name,
                                                     String value) throws IOException {
        generator.writeFieldName(name);
        generator.writeString(value);
    }

    /** Writes a prepared string member only when the value is non-null. */
    public static void writeStringMemberOmitNulls(JsonGenerator generator, SerializedString name,
                                                  String value) throws IOException {
        if (value != null) {
            generator.writeFieldName(name);
            generator.writeString(value);
        }
    }
}
