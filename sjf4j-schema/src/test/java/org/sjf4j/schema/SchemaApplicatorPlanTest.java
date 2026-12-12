package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchemaApplicatorPlanTest {
    @Test
    void exposesRequiredAndPropertyProofs() {
        SchemaPlan plan = JsonSchema.fromJson("{\"type\":\"object\",\"required\":[\"kind\"],"
                + "\"properties\":{\"kind\":{\"enum\":[\"a\"]}}}").formulate();
        int found = 0;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RequiredEvaluator) {
                Evaluator.RequiredEvaluator required = (Evaluator.RequiredEvaluator) evaluator;
                assertTrue(required.requires("kind"));
                assertFalse(required.requires("missing"));
                found++;
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                Evaluator.PropertiesEvaluator properties = (Evaluator.PropertiesEvaluator) evaluator;
                assertTrue(properties.property("kind").isValid("a"));
                assertFalse(properties.property("kind").isValid("b"));
                assertNull(properties.property("missing"));
                found++;
            }
        }
        assertEquals(2, found);
    }

    @Test
    void absentLocalConstraintsDoNotProveDiscriminator() {
        SchemaPlan plan = JsonSchema.fromJson("{\"dependentRequired\":{\"trigger\":[\"kind\"]},"
                + "\"patternProperties\":{\"^kind$\":{\"const\":\"a\"}}}").formulate();
        int found = 0;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.RequiredEvaluator) {
                assertFalse(((Evaluator.RequiredEvaluator) evaluator).requires("kind"));
                found++;
            } else if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                assertNull(((Evaluator.PropertiesEvaluator) evaluator).property("kind"));
                found++;
            }
        }
        assertEquals(2, found);
    }

    @Test
    void exposesBoundReferenceAndDefensiveChildPlanArrays() {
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
                SchemaPlan[] branches = all.plans();
                SchemaPlan original = branches[0];
                assertTrue(original.isValid(null));
                branches[0] = null;
                assertSame(original, all.plans()[0]);
                found++;
            } else if (evaluator instanceof Evaluator.AnyOfEvaluator) {
                Evaluator.AnyOfEvaluator any = (Evaluator.AnyOfEvaluator) evaluator;
                SchemaPlan[] branches = any.plans();
                SchemaPlan original = branches[0];
                assertFalse(original.isValid(null));
                branches[0] = null;
                assertSame(original, any.plans()[0]);
                found++;
            } else if (evaluator instanceof Evaluator.OneOfEvaluator) {
                Evaluator.OneOfEvaluator one = (Evaluator.OneOfEvaluator) evaluator;
                SchemaPlan[] branches = one.plans();
                SchemaPlan original = branches[1];
                assertTrue(original.isValid(null));
                branches[1] = null;
                assertSame(original, one.plans()[1]);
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
