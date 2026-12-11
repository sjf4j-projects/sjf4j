package org.sjf4j.backend.jackson3.binding;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.io.SerializedString;

import java.io.IOException;

/** Shared native member writes for compiled Jackson 3 binders. */
public final class Jackson3NativeWriteSupport {
    private Jackson3NativeWriteSupport() {}

    /** Writes a prepared string member, including JSON null. */
    public static void writeStringMemberIncludeNulls(JsonGenerator generator, SerializedString name,
                                                     String value) throws IOException {
        generator.writeName(name);
        generator.writeString(value);
    }

    /** Writes a prepared string member only when the value is non-null. */
    public static void writeStringMemberOmitNulls(JsonGenerator generator, SerializedString name,
                                                  String value) throws IOException {
        if (value != null) {
            generator.writeName(name);
            generator.writeString(value);
        }
    }
}
