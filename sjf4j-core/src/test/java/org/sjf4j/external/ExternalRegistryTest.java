package org.sjf4j.external;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.Nodes;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalRegistry;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalRegistryTest {
    @Test
    void classifiesDiscoveredHierarchyWithoutPojoAnalysis() {
        TestExternalNode object = new TestExternalNode(JsonType.OBJECT);
        TestExternalChildNode array = new TestExternalChildNode(JsonType.ARRAY);

        assertEquals(NodeKind.OBJECT_EXTERNAL, NodeKind.of(object));
        assertEquals(NodeKind.ARRAY_EXTERNAL, NodeKind.of(array));
        assertEquals(JsonType.OBJECT, JsonType.of(object));
        assertEquals(JsonType.ARRAY, JsonType.of(array));

        TypeInfo typeInfo = TypeRegistry.registerTypeInfo(TestExternalChildNode.class);
        assertSame(TestExternalChildNodeProvider.ADAPTER, typeInfo.externalNode);
        assertNull(typeInfo.pojoInfo);
        assertThrowsExactly(BindingException.class, () -> TypeRegistry.requireRegisteredPojoInfo(TestExternalChildNode.class));
    }

    @Test
    void mapsExternalScalarTypes() {
        assertEquals(NodeKind.VALUE_STRING_EXTERNAL, NodeKind.of(new TestExternalNode(JsonType.STRING)));
        assertEquals(NodeKind.VALUE_NUMBER_EXTERNAL, NodeKind.of(new TestExternalNode(JsonType.NUMBER)));
        assertEquals(NodeKind.VALUE_BOOLEAN_EXTERNAL, NodeKind.of(new TestExternalNode(JsonType.BOOLEAN)));
        assertEquals(NodeKind.VALUE_NULL, NodeKind.of(new TestExternalNode(JsonType.NULL)));
        assertEquals(NodeKind.UNKNOWN, NodeKind.of(new TestExternalNode(JsonType.UNKNOWN)));
    }

    @Test
    void resolvesStaticExternalTypeWhenAdapterProvidesIt() {
        assertEquals(JsonType.ARRAY, JsonType.rawOf(TestExternalArrayNode.class));
        assertEquals(JsonType.OBJECT, JsonType.rawOf(TestExternalObjectNode.class));
    }

    @Test
    void computesAbsentValueInExternalObject() {
        TestExternalObjectNode object = new TestExternalObjectNode();
        TestExternalNode value = new TestExternalNode(JsonType.STRING);
        TestExternalNode created = new TestExternalNode(JsonType.STRING);
        object.values.put("present", value);

        assertSame(value, Nodes.computeIfAbsentInObject(object, "present", key -> {
            throw new AssertionError("mapping function should not be called for a present value");
        }));
        assertSame(created, Nodes.computeIfAbsentInObject(object, "missing", key -> created));
        assertSame(created, object.values.get("missing"));
        assertNull(Nodes.computeIfAbsentInObject(object, "nullResult", key -> null));
        assertFalse(object.values.containsKey("nullResult"));
    }

    @Test
    void distinguishesMissingAndNativeNullWithoutPresenceOverride() {
        ExternalNode<TestExternalNode> adapter = new TestExternalAdapter();
        TestExternalObjectNode object = new TestExternalObjectNode();
        assertNull(adapter.putInObject(object, "nil", null));
        TestExternalNode nil = adapter.getInObject(object, "nil");
        assertEquals(JsonType.NULL, adapter.jsonType(nil));
        assertNull(adapter.getInObject(object, "missing"));
        assertTrue(adapter.containsInObject(object, "nil"));
        assertFalse(adapter.containsInObject(object, "missing"));
        org.sjf4j.node.NodeWalker.Access access = new org.sjf4j.node.NodeWalker.Access();
        adapter.getAccessInObject(object, "nil", access);
        assertTrue(access.present);
        assertSame(nil, access.node);
        adapter.getAccessInObject(object, "missing", access);
        assertFalse(access.present);
        assertNull(access.node);
        assertThrowsExactly(NodeException.class, () -> adapter.getInObject(nil, "x"));
        assertThrowsExactly(NodeException.class, () -> adapter.putInObject(object, "x", "raw"));
    }

    @Test
    void resolvesMostSpecificDiscoveredRootType() {
        assertSame(TestExternalNodeProvider.ADAPTER, ExternalRegistry.resolve(TestExternalNode.class));
        assertSame(TestExternalChildNodeProvider.ADAPTER, ExternalRegistry.resolve(TestExternalChildNode.class));
    }

    @Test
    void unavailableProviderDoesNotPreventOtherProviders() {
        assertSame(TestExternalNodeProvider.ADAPTER, ExternalRegistry.resolve(TestExternalNode.class));
    }

    @Test
    void unsupportedOperationsFailFastByDefault() {
        ExternalNode<TestExternalNode> adapter = new ExternalNode<TestExternalNode>() {
            @Override
            public Class<TestExternalNode> nodeType() {
                return TestExternalNode.class;
            }

            @Override
            public JsonType jsonType(TestExternalNode node) {
                return node.getJsonType();
            }
        };
        NodeException exception = assertThrowsExactly(NodeException.class,
                () -> adapter.getInObject(new TestExternalNode(JsonType.OBJECT), "key"));

        assertEquals("unsupported external node operation 'getInObject'", exception.getMessage());
    }

    @Test
    void defaultCopyReusesScalarsButRejectsNonScalarExternalNodes() {
        ExternalNode<TestExternalNode> adapter = new TestExternalAdapter();

        for (JsonType type : new JsonType[]{
                JsonType.NULL, JsonType.STRING, JsonType.NUMBER, JsonType.BOOLEAN}) {
            TestExternalNode scalar = new TestExternalNode(type);
            assertSame(scalar, adapter.copy(scalar));
        }

        for (JsonType type : new JsonType[]{
                JsonType.OBJECT, JsonType.ARRAY, JsonType.UNKNOWN}) {
            TestExternalNode container = new TestExternalNode(type);
            NodeException exception = assertThrowsExactly(NodeException.class,
                    () -> adapter.copy(container));
            assertEquals("unsupported external node operation 'copy'", exception.getMessage());
        }

        assertThrowsExactly(NodeException.class,
                () -> Nodes.copy(new TestExternalObjectNode()));
    }

    static class TestExternalNode {
        private final JsonType jsonType;
        final Map<String, TestExternalNode> values = new LinkedHashMap<>();

        TestExternalNode(JsonType jsonType) {
            this.jsonType = jsonType;
        }

        public JsonType getJsonType() {
            return jsonType;
        }
    }

    static final class TestExternalChildNode extends TestExternalNode {
        TestExternalChildNode(JsonType jsonType) {
            super(jsonType);
        }
    }

    static final class TestExternalArrayNode extends TestExternalNode {
        TestExternalArrayNode() {
            super(JsonType.ARRAY);
        }
    }

    static final class TestExternalObjectNode extends TestExternalNode {
        TestExternalObjectNode() {
            super(JsonType.OBJECT);
        }
    }

    static final class TestExternalAdapter implements ExternalNode<TestExternalNode> {
        @Override
        public Class<TestExternalNode> nodeType() {
            return TestExternalNode.class;
        }

        @Override
        public JsonType jsonType(TestExternalNode node) {
            return node.getJsonType();
        }

        @Override
        public JsonType jsonTypeOfClass(Class<?> nodeType) {
            if (TestExternalArrayNode.class.isAssignableFrom(nodeType)) return JsonType.ARRAY;
            if (TestExternalObjectNode.class.isAssignableFrom(nodeType)) return JsonType.OBJECT;
            return JsonType.UNKNOWN;
        }

        @Override
        public TestExternalNode getInObject(TestExternalNode node, String key) {
            if (node.getJsonType() != JsonType.OBJECT) throw new NodeException("expected object node");
            return node.values.get(key);
        }

        @Override
        public TestExternalNode putInObject(TestExternalNode node, String key, Object value) {
            if (node.getJsonType() != JsonType.OBJECT) throw new NodeException("expected object node");
            if (value == null) value = new TestExternalNode(JsonType.NULL);
            if (!(value instanceof TestExternalNode)) throw new NodeException("expected native node");
            return node.values.put(key, (TestExternalNode) value);
        }
    }

    static final class TestExternalChildNodeAdapter implements ExternalNode<TestExternalChildNode> {
        @Override
        public Class<TestExternalChildNode> nodeType() {
            return TestExternalChildNode.class;
        }

        @Override
        public JsonType jsonType(TestExternalChildNode node) {
            return node.getJsonType();
        }
    }
}
