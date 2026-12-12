package org.sjf4j.external;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.NodeKind;
import org.sjf4j.Nodes;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalRegistry;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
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
    void externalKindsIdentifyOnlyExternalRepresentations() {
        for (NodeKind kind : NodeKind.values()) {
            assertEquals(kind.name().endsWith("_EXTERNAL"), kind.isExternal(), kind.name());
        }
    }

    @Test
    void defaultEqualityAndHashPreserveHeterogeneousChildren() {
        TestExternalObjectNode left = new TestExternalObjectNode();
        TestExternalObjectNode right = new TestExternalObjectNode();
        TestExternalArrayNode array = new TestExternalArrayNode();
        array.elements.addAll(Arrays.asList(1, null, "x"));
        left.values.put("items", array);
        left.values.put("nil", null);
        right.values.put("nil", new TestExternalNode(JsonType.NULL));
        right.values.put("items", Arrays.asList(1L, null, "x"));

        assertTrue(Nodes.equals(left, right));
        assertEquals(Nodes.hash(left), Nodes.hash(right));
        assertTrue(Nodes.equals(left, right.values));
        assertEquals(Nodes.hash(left), Nodes.hash(right.values));
        right.values.remove("nil");
        right.values.put("missing", null);
        assertFalse(Nodes.equals(left, right));

        TestExternalArrayNode equal = new TestExternalArrayNode();
        equal.elements.addAll(Arrays.asList(1.0, null, "x"));
        assertTrue(Nodes.equals(array, equal));
        assertEquals(Nodes.hash(array), Nodes.hash(equal));
        equal.elements.set(2, "y");
        assertFalse(Nodes.equals(array, equal));
    }

    @Test
    void classifiesDiscoveredHierarchyWithoutPojoAnalysis() {
        TestExternalNode object = new TestExternalNode(JsonType.OBJECT);
        TestExternalChildNode array = new TestExternalChildNode(JsonType.ARRAY);

        assertEquals(NodeKind.OBJECT_EXTERNAL, NodeKind.of(object));
        assertEquals(NodeKind.ARRAY_EXTERNAL, NodeKind.of(array));
        assertEquals(JsonType.OBJECT, JsonType.of(object));
        assertEquals(JsonType.ARRAY, JsonType.of(array));

        TypeInfo typeInfo = TypeRegistry.registerTypeInfo(TestExternalChildNode.class);
        assertSame(TestExternalNodeProvider.ADAPTER, typeInfo.externalNode);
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
        object.values.put("present", "value");

        assertEquals("value", Nodes.computeIfAbsentInObject(object, "present", key -> {
            throw new AssertionError("mapping function should not be called for a present value");
        }));
        assertEquals("created", Nodes.computeIfAbsentInObject(object, "missing", key -> "created"));
        assertEquals("created", object.values.get("missing"));
        assertNull(Nodes.computeIfAbsentInObject(object, "nullResult", key -> null));
        assertFalse(object.values.containsKey("nullResult"));
    }

    @Test
    void heterogeneousContainersPreserveJavaNullAndPresence() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("name", "value");
        source.put("nil", null);
        source.put("items", java.util.Arrays.asList(1, null));

        TestExternalNode node = (TestExternalNode) NodeMapper.convert(
                source, TestExternalNode.class, false, NodeConfig.DEFAULT);
        assertEquals(source, node.values);
        assertSame(source.get("items"), node.values.get("items"));
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForGetInObject(node, "nil", access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.accessForGetInObject(node, "missing", access);
        assertFalse(access.present);
        assertNull(access.node);

        TestExternalNode array = (TestExternalNode) NodeMapper.convert(
                java.util.Arrays.asList(1, null), TestExternalNode.class, false, NodeConfig.DEFAULT);
        NodeWalker.accessForGetInArray(array, -1, access);
        assertTrue(access.present);
        assertNull(access.node);
        NodeWalker.accessForGetInArray(array, 2, access);
        assertFalse(access.present);
        assertNull(access.node);

        assertEquals("{\"name\":\"value\",\"nil\":null,\"items\":[1,null]}",
                new SimpleJsonBinder(NodeConfig.DEFAULT).writeNodeAsString(node));
        assertEquals("{\"name\":\"value\",\"items\":[1,null]}",
                new SimpleJsonBinder(NodeConfig.OMIT_NULLS).writeNodeAsString(node));
        assertEquals("[1,null]", new SimpleJsonBinder(NodeConfig.OMIT_NULLS).writeNodeAsString(array));
        assertNull(new SimpleJsonBinder().readNode("null", TestExternalNode.class));
    }

    @Test
    void scalarOnlyAdapterDoesNotRequireContainerOperations() {
        ExternalNode<TestExternalNode, Object> adapter = new ExternalNode<TestExternalNode, Object>() {
            @Override public Class<TestExternalNode> nodeType() { return TestExternalNode.class; }
            @Override public Class<Object> childType() { return Object.class; }
            @Override public JsonType jsonType(TestExternalNode node) { return JsonType.STRING; }
            @Override public String toString(TestExternalNode node) { return "value"; }
        };
        TestExternalNode node = new TestExternalNode(JsonType.STRING);
        assertEquals("value", adapter.toString(node));
        assertThrowsExactly(NodeException.class, () -> adapter.getInObject(node, "key"));
    }

    @Test
    void resolvesUniqueAdapterForSubtypes() {
        assertSame(TestExternalNodeProvider.ADAPTER, ExternalRegistry.resolve(TestExternalNode.class));
        assertSame(TestExternalNodeProvider.ADAPTER, ExternalRegistry.resolve(TestExternalChildNode.class));
    }

    @Test
    void rejectsNativeObntExternalRoots() {
        for (Class<?> root : new Class<?>[]{Object.class, String.class, Boolean.class,
                Integer.class, Number.class, Character.class, Void.class, Enum.class,
                java.util.HashMap.class, ArrayList.class, java.util.HashSet.class,
                org.sjf4j.JsonObject.class, org.sjf4j.JsonArray.class, String[].class,
                java.util.Optional.class, java.util.OptionalInt.class,
                java.util.OptionalLong.class, java.util.OptionalDouble.class}) {
            NodeException error = assertThrowsExactly(NodeException.class,
                    () -> ExternalRegistry.discover(java.util.Collections.singletonList(
                            () -> scalarAdapter(root))));
            assertTrue(error.getMessage().contains("native OBNT type"), error.getMessage());
        }
    }

    @Test
    void rejectsOverlappingAdapterRootsInEitherOrder() {
        ExternalProvider parent = new TestExternalNodeProvider();
        ExternalProvider child = new TestExternalChildNodeProvider();
        assertThrowsExactly(NodeException.class,
                () -> ExternalRegistry.discover(java.util.Arrays.asList(parent, child)));
        assertThrowsExactly(NodeException.class,
                () -> ExternalRegistry.discover(java.util.Arrays.asList(child, parent)));
        assertThrowsExactly(NodeException.class,
                () -> ExternalRegistry.discover(java.util.Arrays.asList(parent, parent)));
    }

    @Test
    void rejectsAmbiguousInterfaceRootsWhenResolvingConcreteClass() {
        Map<Class<?>, ExternalNode<?, ?>> nodes = ExternalRegistry.discover(java.util.Arrays.asList(
                () -> scalarAdapter(Left.class), () -> scalarAdapter(Right.class)));
        assertThrowsExactly(NodeException.class, () -> ExternalRegistry.resolve(nodes, Both.class));
    }

    private interface Left {}
    private interface Right {}
    private static final class Both implements Left, Right {}

    private static <T> ExternalNode<T, Object> scalarAdapter(Class<T> type) {
        return new ExternalNode<T, Object>() {
            @Override public Class<T> nodeType() { return type; }
            @Override public Class<Object> childType() { return Object.class; }
            @Override public JsonType jsonType(T node) { return JsonType.STRING; }
        };
    }

    @Test
    void extractsNativeNullThroughAdapter() {
        TestExternalNode nil = new TestExternalNode(JsonType.NULL);
        assertNull(Nodes.toString(nil));
        assertNull(Nodes.toNumber(nil));
        assertNull(Nodes.toBoolean(nil));
    }

    @Test
    void convertsChildrenToIndependentConcreteType() {
        ExternalNode<StringDocument, String> adapter = stringDocumentAdapter();
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("letter", 'A');
        source.put("nil", null);
        StringDocument result = (StringDocument) NodeMapper.convert(
                source, StringDocument.class, false, NodeConfig.DEFAULT);
        assertEquals("A", adapter.getInObject(result, "letter"));
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForGetInObject(result, "nil", access);
        assertTrue(access.present);
        assertNull(access.node);
    }

    static ExternalNode<StringDocument, String> stringDocumentAdapter() {
        return new ExternalNode<StringDocument, String>() {
            @Override public Class<StringDocument> nodeType() { return StringDocument.class; }
            @Override public Class<String> childType() { return String.class; }
            @Override public JsonType jsonType(StringDocument node) { return JsonType.OBJECT; }
            @Override public StringDocument createObjectNode(Class<?> clazz) { return new StringDocument(); }
            @Override public String putInObject(StringDocument node, String key, Object value) {
                return node.values.put(key, (String) value);
            }
            @Override public String getInObject(StringDocument node, String key) {
                return node.values.get(key);
            }
            @Override public boolean containsInObject(StringDocument node, String key) {
                return node.values.containsKey(key);
            }
        };
    }

    static final class StringDocument {
        final Map<String, String> values = new LinkedHashMap<>();
    }

    @Test
    void unavailableProviderDoesNotPreventOtherProviders() {
        assertSame(TestExternalNodeProvider.ADAPTER, ExternalRegistry.resolve(TestExternalNode.class));
    }

    @Test
    void unsupportedOperationsFailFastByDefault() {
        ExternalNode<TestExternalNode, Object> adapter = new ExternalNode<TestExternalNode, Object>() {
            @Override
            public Class<TestExternalNode> nodeType() {
                return TestExternalNode.class;
            }

            @Override
            public Class<Object> childType() {
                return Object.class;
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
        ExternalNode<TestExternalNode, Object> adapter = new TestExternalAdapter();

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
        final Map<String, Object> values = new LinkedHashMap<>();
        final List<Object> elements = new ArrayList<>();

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

    static final class TestExternalAdapter implements ExternalNode<TestExternalNode, Object> {
        @Override
        public Class<TestExternalNode> nodeType() {
            return TestExternalNode.class;
        }

        @Override
        public Class<Object> childType() {
            return Object.class;
        }

        @Override
        public JsonType jsonType(TestExternalNode node) {
            return node.getJsonType();
        }

        @Override
        public String toString(TestExternalNode node) {
            if (node.getJsonType() == JsonType.NULL) return null;
            throw ExternalNode.unsupported("toString");
        }

        @Override
        public Number toNumber(TestExternalNode node) {
            if (node.getJsonType() == JsonType.NULL) return null;
            throw ExternalNode.unsupported("toNumber");
        }

        @Override
        public Boolean toBoolean(TestExternalNode node) {
            if (node.getJsonType() == JsonType.NULL) return null;
            throw ExternalNode.unsupported("toBoolean");
        }

        @Override
        public JsonType jsonTypeOfClass(Class<?> nodeType) {
            if (TestExternalArrayNode.class.isAssignableFrom(nodeType)) return JsonType.ARRAY;
            if (TestExternalObjectNode.class.isAssignableFrom(nodeType)) return JsonType.OBJECT;
            return JsonType.UNKNOWN;
        }

        @Override
        public TestExternalNode createObjectNode(Class<?> clazz) {
            return new TestExternalObjectNode();
        }

        @Override
        public TestExternalNode createArrayNode(Class<?> clazz) {
            return new TestExternalArrayNode();
        }

        @Override
        public boolean containsInObject(TestExternalNode node, String key) {
            return node.values.containsKey(key);
        }

        @Override
        public int sizeInObject(TestExternalNode node) {
            return node.values.size();
        }

        @Override
        public Set<Map.Entry<String, Object>> entrySetInObject(TestExternalNode node) {
            return node.values.entrySet();
        }

        @Override
        public void forEachObject(TestExternalNode node, BiConsumer<String, ? super Object> consumer) {
            node.values.forEach(consumer);
        }

        @Override
        public boolean anyMatchObject(TestExternalNode node, BiPredicate<String, ? super Object> predicate) {
            for (Map.Entry<String, Object> entry : node.values.entrySet()) {
                if (predicate.test(entry.getKey(), entry.getValue())) return true;
            }
            return false;
        }

        @Override
        public Iterator<Object> iteratorInArray(TestExternalNode node) {
            return node.elements.iterator();
        }

        @Override
        public int sizeInArray(TestExternalNode node) {
            return node.elements.size();
        }

        @Override
        public Object getInArray(TestExternalNode node, int idx) {
            int size = node.elements.size();
            idx = idx < 0 ? size + idx : idx;
            return idx >= 0 && idx < size ? node.elements.get(idx) : null;
        }

        @Override
        public void forEachArray(TestExternalNode node, IdxConsumer<? super Object> consumer) {
            for (int i = 0; i < node.elements.size(); i++) consumer.accept(i, node.elements.get(i));
        }

        @Override
        public void addInArray(TestExternalNode node, Object value) {
            node.elements.add(value);
        }

        @Override
        public Object getInObject(TestExternalNode node, String key) {
            return node.values.get(key);
        }

        @Override
        public Object putInObject(TestExternalNode node, String key, Object value) {
            return node.values.put(key, value);
        }
    }

    static final class TestExternalChildNodeAdapter implements ExternalNode<TestExternalChildNode, Object> {
        @Override
        public Class<TestExternalChildNode> nodeType() {
            return TestExternalChildNode.class;
        }

        @Override
        public Class<Object> childType() {
            return Object.class;
        }

        @Override
        public JsonType jsonType(TestExternalChildNode node) {
            return node.getJsonType();
        }
    }
}
