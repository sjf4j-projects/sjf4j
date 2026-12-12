package org.sjf4j.processor.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScalarPlanCompilerTest {
    @Test
    void lowersNormalizedEvaluatorParametersWithoutReadingSchemaJson() {
        SchemaPlan plan = JsonSchema.fromJson("{\"type\":[\"string\",\"integer\"],"
                + "\"const\":null,\"enum\":[null,1,\"a\"],"
                + "\"minLength\":1,\"maxLength\":4,\"pattern\":\"^a\",\"format\":\"email\","
                + "\"minimum\":1,\"exclusiveMaximum\":10,\"multipleOf\":0.5}").formulate();

        List<SchemaCheck> checks = new ScalarCompiler(reason -> fail(reason)).compile(plan, SchemaValue.dynamic());
        assertNotNull(checks);
        assertEquals(5, checks.size());
        assertEquals(Arrays.asList("string", "integer"), ((SchemaCheck.TypeCheck) checks.get(0)).types);
        assertEquals(1, ((SchemaCheck.LiteralCheck) checks.get(1)).values.size());
        assertNull(((SchemaCheck.LiteralCheck) checks.get(1)).values.get(0));
        assertEquals(3, ((SchemaCheck.LiteralCheck) checks.get(2)).values.size());
        SchemaCheck.StringCheck string = (SchemaCheck.StringCheck) ((SchemaCheck.ShapeGuard) checks.get(3)).child;
        assertEquals(Integer.valueOf(1), string.minLength);
        assertEquals(Integer.valueOf(4), string.maxLength);
        assertEquals("^a", string.pattern);
        assertEquals("email", string.format);
        assertEquals("/pattern", string.patternDiagnostic.keywordPointer);
        SchemaCheck.NumberCheck number = (SchemaCheck.NumberCheck) ((SchemaCheck.ShapeGuard) checks.get(4)).child;
        assertEquals(2, number.bounds.size());
        assertEquals("exclusiveMaximum", number.bounds.get(1).keyword);
        assertEquals("0.5", number.multipleOf.toString());
    }

    @Test
    void exposesDefensiveEvaluatorTypeAndLiteralArrays() {
        SchemaPlan plan = JsonSchema.fromJson("{\"type\":[\"string\",\"null\"],\"enum\":[\"a\",null]}").formulate();
        Evaluator[] evaluators = plan.evaluators();
        Evaluator.TypeEvaluator type = (Evaluator.TypeEvaluator) evaluators[0];
        evaluators[0] = null;
        assertSame(type, plan.evaluators()[0]);
        String[] types = type.types();
        types[0] = "number";
        assertArrayEquals(new String[]{"string", "null"}, type.types());
        Evaluator.EnumEvaluator enumeration = (Evaluator.EnumEvaluator) evaluators[1];
        Object[] copy = enumeration.enumValues();
        copy[0] = "b";
        assertArrayEquals(new Object[]{"a", null}, enumeration.enumValues());
        assertTrue(plan.isValid("a"));
        assertFalse(plan.isValid("b"));
    }

    @Test
    void singleTypeAlsoReturnsIndependentArray() {
        SchemaPlan plan = JsonSchema.fromJson("{\"type\":\"string\"}").formulate();
        Evaluator.TypeEvaluator type = (Evaluator.TypeEvaluator) plan.evaluators()[0];
        String[] types = type.types();
        types[0] = "number";
        assertArrayEquals(new String[]{"string"}, type.types());
        assertTrue(plan.isValid("a"));
        assertFalse(plan.isValid(1));
    }

    @Test
    void emptyEnumLowersToConstantReject() {
        SchemaPlan plan = JsonSchema.fromJson("{\"type\":\"string\",\"enum\":[]}").formulate();
        List<SchemaCheck> checks = new ScalarCompiler(reason -> fail(reason)).compile(plan, SchemaValue.dynamic());
        assertEquals(1, checks.size());
        assertEquals(SchemaCheck.Kind.REJECT, checks.get(0).kind);
        assertEquals("/enum", checks.get(0).diagnostic.keywordPointer);
    }
}
