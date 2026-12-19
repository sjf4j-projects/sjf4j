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
}
