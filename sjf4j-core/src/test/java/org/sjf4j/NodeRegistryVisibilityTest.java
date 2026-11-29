package org.sjf4j;

import org.junit.jupiter.api.Test;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueRegistry;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Explicit codec registration works with a package-private interface in another package. */
class NodeRegistryVisibilityTest {

    static final class FieldValue {
        final String value;
        FieldValue(String value) { this.value = value; }
    }

    interface HiddenCodecs {
        ValueCodec<FieldValue, String> FIELD =
                new ValueCodec.SimpleValueCodec<>(
                        FieldValue.class, String.class, value -> value.value, FieldValue::new);

    }

    @Test
    void registersCodecFromPackagePrivateInterface() {
        ValueRegistry.register(HiddenCodecs.FIELD, "", false);
        assertNotNull(ValueRegistry.resolve(FieldValue.class));
    }
}
