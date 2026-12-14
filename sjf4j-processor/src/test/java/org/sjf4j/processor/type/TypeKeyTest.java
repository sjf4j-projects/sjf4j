package org.sjf4j.processor.type;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TypeKeyTest {

    @Test
    void separatesCodecFormatAndPatternWithoutDelimiterCollisions() {
        TypePlan.Direction write = TypePlan.Direction.WRITE_TO;
        String type = "fixture.Value";
        TypeKey key = new TypeKey(write, type, "a:b", "c", false);
        TypeKey equal = new TypeKey(write, type, "a:b", "c", false);
        assertEquals(key, equal);
        assertEquals(key.hashCode(), equal.hashCode());
        assertNotEquals(key, new TypeKey(write, type, "a", "b:c", false));
        assertNotEquals(new TypeKey(write, type, null, null, false),
                new TypeKey(write, type, "null", null, false));
        assertNotEquals(new TypeKey(write, type, null, null, false),
                new TypeKey(write, type, null, "null", false));
    }

    @Test
    void separatesDirectionTypeAndInlineSubtypePlan() {
        String type = "fixture.Value";
        TypePlan.Direction write = TypePlan.Direction.WRITE_TO;
        TypeKey direct = new TypeKey(write, type, null, null, false);
        assertNotEquals(direct, new TypeKey(TypePlan.Direction.READ_FROM, type, null, null, false));
        assertNotEquals(direct, new TypeKey(write, "fixture.Other", null, null, false));
        assertNotEquals(direct, new TypeKey(write, type, null, null, true));
    }
}
