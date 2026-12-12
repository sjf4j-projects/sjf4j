package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchemaApplicatorPlanTest {
    @Test
    void exposesBoundReferenceAndReadOnlyChildPlans() {
        SchemaPlan plan = JsonSchema.fromJson("{\"$id\":\"https://example.test/plan\","
                + "\"$defs\":{\"target\":{\"type\":\"integer\"}},"
                + "\"$ref\":\"#/$defs/target\",\"allOf\":[true],\"anyOf\":[false,true],"
                + "\"oneOf\":[false,true],\"if\":true,\"then\":true,\"else\":false,\"not\":false}")
                .formulate();
        int found = 0;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RefEvaluator) {
                SchemaPlan target = ((Evaluator.RefEvaluator) evaluator).target();
                assertEquals("https://example.test/plan#/$defs/target", target.schemaUri().toString());
                assertTrue(target.isValid(1));
                assertFalse(target.isValid("1"));
                found++;
            } else if (evaluator instanceof Evaluator.AllOfEvaluator) {
                Evaluator.AllOfEvaluator all = (Evaluator.AllOfEvaluator) evaluator;
                assertTrue(all.plans().get(0).isValid(null));
                assertThrows(UnsupportedOperationException.class, () -> all.plans().clear());
                found++;
            } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                Evaluator.AnyOfEvaluator any = (Evaluator.AnyOfEvaluator) evaluator;
                assertFalse(any.plans().get(0).isValid(null));
                assertThrows(UnsupportedOperationException.class, () -> any.plans().clear());
                found++;
            } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                Evaluator.OneOfEvaluator one = (Evaluator.OneOfEvaluator) evaluator;
                assertTrue(one.plans().get(1).isValid(null));
                assertThrows(UnsupportedOperationException.class, () -> one.plans().clear());
                found++;
            } else if (evaluator instanceof Evaluator.IfThenElseEvaluator) {
                Evaluator.IfThenElseEvaluator conditional = (Evaluator.IfThenElseEvaluator) evaluator;
                assertTrue(conditional.ifPlan().isValid(null));
                assertTrue(conditional.thenPlan().isValid(null));
                assertFalse(conditional.elsePlan().isValid(null));
                found++;
            } else if (evaluator instanceof Evaluator.NotEvaluator) {
                assertFalse(((Evaluator.NotEvaluator) evaluator).plan().isValid(null));
                found++;
            }
        }
        assertEquals(6, found);
        assertTrue(plan.isValid(1));
        assertFalse(plan.isValid("1"));
    }
}
