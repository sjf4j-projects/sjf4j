package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class ObjectProjectionTest {
    public static class Pojo {
        public String x;
    }

    public static class Jojo extends JsonObject {
        public String x;
    }

    private static SchemaPlan plan(String keywords) {
        return JsonSchema.fromJson("{\"properties\":{\"x\":{\"type\":\"string\"}}" + keywords + "}").formulate();
    }

    @Test
    void declaredNullIsMissing() {
        assertTrue(plan("").isValid(new Pojo()));
        assertFalse(plan(",\"required\":[\"x\"]").isValid(new Pojo()));
        assertTrue(plan(",\"maxProperties\":0").isValid(new Pojo()));
        assertFalse(plan(",\"minProperties\":1").isValid(new Pojo()));
        assertTrue(plan("").isValid(new Jojo()));
        assertFalse(plan("").isValid(Collections.singletonMap("x", null)));
        Pojo value = new Pojo();
        value.x = "value";
        assertTrue(plan(",\"required\":[\"x\"]").isValid(value));
        assertFalse(plan(",\"maxProperties\":0").isValid(value));
    }

    @Test
    void nullableMemberRemainsPresent() {
        SchemaPlan p = JsonSchema.fromJson("{\"properties\":{\"x\":{\"type\":[\"string\",\"null\"]}},\"required\":[\"x\"],\"minProperties\":1}").formulate();
        assertTrue(p.isValid(new Pojo()));
        assertTrue(p.isValid(new Jojo()));
    }

    @Test
    void sameInstanceBranchesSharePresence() {
        SchemaPlan p = JsonSchema.fromJson("{\"allOf\":[{\"properties\":{\"x\":{\"type\":\"string\"}}},{\"maxProperties\":0}]}").formulate();
        assertTrue(p.isValid(new Pojo()));
        assertFalse(p.isValid(Collections.singletonMap("x", null)));
    }
    public static class Nested {
        public Pojo child = new Pojo();
    }

    @Test
    void nestedBranchesSharePresence() {
        SchemaPlan p = JsonSchema.fromJson("{\"allOf\":[{\"properties\":{\"child\":{\"properties\":{\"x\":{\"type\":\"string\"}}}}},{\"properties\":{\"child\":{\"maxProperties\":0}}}]}").formulate();
        assertEquals(Collections.singleton("x"), SchemaNullability.nonNullableNames(p, "child"));
        assertFalse(SchemaNullability.isPathNullable(p, "child", "x"));
        assertTrue(p.isValid(new Nested()));
        assertFalse(p.isValid(Collections.singletonMap("child", Collections.singletonMap("x", null))));
    }

    @Test
    void patternAndAdditionalProperties() {
        SchemaPlan pattern = JsonSchema.fromJson("{\"patternProperties\":{\"^x$\":{\"type\":\"string\"}},\"maxProperties\":0}").formulate();
        SchemaPlan additional = JsonSchema.fromJson("{\"additionalProperties\":{\"type\":\"string\"},\"maxProperties\":0}").formulate();
        for (SchemaPlan p : new SchemaPlan[]{pattern, additional}) {
            assertTrue(p.isValid(new Pojo()));
            assertTrue(p.isValid(new Jojo()));
            assertFalse(p.isValid(Collections.singletonMap("x", null)));
        }
    }

    @Test
    void dynamicDeclaredNullPredicate() {
        assertTrue(SchemaNullability.isDeclaredNull(new Pojo(), "x"));
        assertTrue(SchemaNullability.isDeclaredNull(new Jojo(), "x"));
        assertFalse(SchemaNullability.isDeclaredNull(Collections.singletonMap("x", null), "x"));
        assertFalse(SchemaNullability.isDeclaredNull(new JsonObject(), "x"));
    }
}
