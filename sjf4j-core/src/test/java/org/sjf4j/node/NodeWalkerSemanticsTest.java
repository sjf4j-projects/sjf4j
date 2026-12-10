package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.Nodes;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class NodeWalkerSemanticsTest {
    private static final Instant WHEN = Instant.ofEpochMilli(2000);
    private static final NodeConfig EPOCH = new NodeConfig(
            Collections.<Class<?>, String>singletonMap(Instant.class, "epochMillis"));

    @Test
    void configuredFormatChangesShapeAndScalarEquality() {
        assertTrue(NodeWalker.equals(WHEN, WHEN.toString(), NodeConfig.DEFAULT));
        assertFalse(NodeWalker.equals(WHEN, 2000L, NodeConfig.DEFAULT));
        assertTrue(NodeWalker.equals(WHEN, 2000L, EPOCH));
        assertTrue(NodeWalker.equals(2000, WHEN, EPOCH));
        assertFalse(NodeWalker.equals(WHEN, WHEN.toString(), EPOCH));
        assertEquals(NodeWalker.hash(2000, EPOCH), NodeWalker.hash(WHEN, EPOCH));
        assertEquals(NodeWalker.hash(WHEN.toString(), NodeConfig.DEFAULT), Nodes.hash(WHEN));
    }

    @Test
    void configurationPropagatesThroughContainersAndOptionals() {
        Object a = Collections.singletonMap("time", Arrays.asList(Optional.of(WHEN), Optional.empty()));
        Object b = Collections.singletonMap("time", Arrays.asList(2000, null));
        assertTrue(NodeWalker.equals(a, b, EPOCH));
        assertEquals(NodeWalker.hash(a, EPOCH), NodeWalker.hash(b, EPOCH));
        assertFalse(Nodes.equals(a, b));
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(WHEN, 2000L), EPOCH));
        assertFalse(Nodes.hasDuplicateInArray(Arrays.asList(WHEN, 2000L)));
        assertFalse(NodeWalker.equals(Collections.singletonMap("x", null),
                Collections.emptyMap(), NodeConfig.OMIT_NULLS));
    }

    @Test
    void inspectionAndNumericConversionHonorConfiguration() {
        assertEquals("@Instant#2000", NodeWalker.inspect(WHEN, EPOCH));
        assertEquals("@Instant#Long", NodeWalker.shape(WHEN, EPOCH));
        assertEquals(Nodes.inspect(WHEN), NodeWalker.inspect(WHEN, NodeConfig.DEFAULT));
        assertEquals(Nodes.shape(WHEN), NodeWalker.shape(WHEN, NodeConfig.DEFAULT));
        assertEquals(2000L, NodeMapper.toLong(WHEN, EPOCH));
        assertEquals(2000, NodeMapper.toInt(Optional.of(WHEN), EPOCH));
    }
}
