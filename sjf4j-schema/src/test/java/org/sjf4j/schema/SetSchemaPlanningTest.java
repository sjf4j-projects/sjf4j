package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SetSchemaPlanningTest {
    @Test
    void plansSubschemasInEncounterOrderWithoutIndexedAccess() {
        ObjectSchema schema = new ObjectSchema();
        schema.put("allOf", Optional.of(new LinkedHashSet<>(Arrays.asList(
                Collections.singletonMap("type", "string"),
                Collections.singletonMap("minLength", 2)))));
        SchemaPlan plan = schema.formulate();
        assertTrue(plan.isValid("ab"));
        assertFalse(plan.isValid("a"));
        assertFalse(plan.isValid(12));

        ObjectSchema tuple = new ObjectSchema();
        tuple.put("prefixItems", new LinkedHashSet<>(Arrays.asList(
                Collections.singletonMap("type", "string"),
                Collections.singletonMap("type", "number"))));
        SchemaPlan tuplePlan = tuple.formulate();
        assertTrue(tuplePlan.isValid(Arrays.asList("a", 1)));
        assertFalse(tuplePlan.isValid(Arrays.asList(1, "a")));
        assertTrue(tuplePlan.isValid(new LinkedHashSet<>(Arrays.asList("a", 1))));
    }
}
