package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;

import java.util.Collections;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class OptionalPresenceTest {
    public static class Bean {
        public Optional<String> name;
        public OptionalInt count;
        public OptionalLong total;
        public OptionalDouble ratio;
        public String ordinary;
    }

    public static class Jojo extends JsonObject {
        public Optional<String> name;
    }

    @Test
    void declaredMembersDistinguishMissingAndNull() {
        Bean bean = new Bean();
        assertEquals(Collections.singleton("ordinary"), NodeWalker.keySetInObject(bean));
        assertEquals(1, NodeWalker.sizeInObject(bean));
        assertFalse(NodeWalker.containsInObject(bean, "name"));
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.tryAccessForValueRawInObject(bean, "name", access, NodeConfig.DEFAULT);
        assertFalse(access.present);
        assertEquals(NodeKind.MISSING, access.kind);
        NodeWalker.putInObject(bean, "name", null);
        NodeWalker.putInObject(bean, "count", null);
        NodeWalker.putInObject(bean, "total", null);
        NodeWalker.putInObject(bean, "ratio", null);
        assertEquals(Optional.empty(), bean.name);
        assertEquals(OptionalInt.empty(), bean.count);
        assertEquals(OptionalLong.empty(), bean.total);
        assertEquals(OptionalDouble.empty(), bean.ratio);
        assertEquals(5, NodeWalker.sizeInObject(bean));
        assertTrue(NodeWalker.containsInObject(bean, "name"));
        assertEquals(Optional.empty(), NodeWalker.removeInObject(bean, "name"));
        assertNull(bean.name);
        assertFalse(NodeWalker.containsInObject(bean, "name"));
        assertTrue(NodeWalker.removeIfInObject(bean, (key, value) -> true));
        assertEquals(1, NodeWalker.entrySetInObject(bean).size());
    }

    @Test
    void jojoKeepsDeclaredAndDynamicPresenceSeparate() {
        Jojo jojo = new Jojo();
        jojo.put("dynamic", null);
        assertFalse(jojo.containsKey("name"));
        assertEquals(Collections.singleton("dynamic"), jojo.keySet());
        jojo.put("name", null);
        assertEquals(Optional.empty(), jojo.name);
        assertEquals(2, jojo.size());
        assertEquals(2, jojo.entrySet().size());
        assertTrue(jojo.toMap().containsKey("name"));
        jojo.remove("name");
        assertFalse(jojo.toMap().containsKey("name"));
        assertTrue(jojo.containsKey("dynamic"));
    }
}
