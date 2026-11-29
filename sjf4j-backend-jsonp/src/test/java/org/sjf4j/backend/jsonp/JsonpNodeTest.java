package org.sjf4j.backend.jsonp;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.Nodes;
import org.sjf4j.NodeConfig;
import org.sjf4j.backend.jsonp.external.JsonpExternalProvider;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.BindingException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalRegistry;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.node.NodeWalker;

import java.io.File;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonpNodeTest {
    @Test
    void preservesNativeNullInStructureButNotScalarFactory() throws Exception {
        ExternalNode<JsonValue, JsonValue> adapter = node();
        assertSame(JsonValue.class, adapter.childType());
        JsonValue root = value("{\"nil\":null,\"items\":[null]}");
        JsonValue nil = adapter.getInObject(root, "nil");
        JsonValue items = adapter.getInObject(root, "items");
        assertSame(JsonValue.NULL, nil);
        assertNull(adapter.getInObject(root, "missing"));
        assertTrue(adapter.containsInObject(root, "nil"));
        assertFalse(adapter.containsInObject(root, "missing"));
        assertSame(nil, adapter.getInArray(items, -1));
        assertNull(adapter.getInArray(items, 1));
        Iterator<JsonValue> iterator = adapter.iteratorInArray(items);
        assertSame(nil, iterator.next());
        assertFalse(iterator.hasNext());
        adapter.forEachArray(items, (int index, JsonValue child) -> assertSame(nil, child));
        adapter.forEachObject(root, (String key, JsonValue child) -> assertNotNull(child));
        assertThrows(NodeException.class, () -> adapter.createValueNode(null));
        assertNull(adapter.toString(nil));
        assertNull(adapter.toNumber(nil));
        assertNull(adapter.toBoolean(nil));
    }


    @Test
    void providerIsDiscoveredAndClassifiesJsonpNodes() {
        ExternalNode<JsonValue, JsonValue> node = node();

        assertSame(JsonValue.class, node.nodeType());
        assertEquals(JsonType.OBJECT, node.jsonTypeOfClass(JsonObject.class));
        assertEquals(JsonType.ARRAY, node.jsonTypeOfClass(JsonArray.class));
        assertEquals(JsonType.STRING, node.jsonTypeOfClass(JsonString.class));
        assertEquals(JsonType.NUMBER, node.jsonTypeOfClass(JsonNumber.class));
        assertEquals(JsonType.UNKNOWN, node.jsonTypeOfClass(JsonValue.class));
        assertEquals(JsonType.OBJECT, node.jsonType(value("{}")));
        assertEquals(JsonType.ARRAY, node.jsonType(value("[]")));
        assertEquals(JsonType.STRING, node.jsonType(value("\"text\"")));
        assertEquals(JsonType.NUMBER, node.jsonType(value("12")));
        assertEquals(JsonType.BOOLEAN, node.jsonType(JsonValue.TRUE));
        assertEquals(JsonType.NULL, node.jsonType(JsonValue.NULL));
    }

    @Test
    void nodesPreferMapAndListInterfacesForJsonpCollections() {
        JsonObject object = value("{\"nil\":null,\"value\":7}").asJsonObject();
        JsonArray array = value("[1,2]").asJsonArray();

        assertEquals(NodeKind.OBJECT_MAP, NodeKind.of(object));
        assertEquals(NodeKind.ARRAY_LIST, NodeKind.of(array));
        assertEquals(JsonType.OBJECT, JsonType.of(object));
        assertEquals(JsonType.ARRAY, JsonType.of(array));

        assertSame(JsonValue.NULL, Nodes.getInObject(object, "nil"));
        assertEquals(2, Nodes.sizeInArray(array));
        assertEquals(2, ((JsonNumber) Nodes.getInArray(array, -1)).intValue());

        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.getAccessInObject(object, "nil", access);
        assertTrue(access.present);
        assertSame(JsonValue.NULL, access.node);

        // Mutable operations follow Map/List's normal behavior: JSON-P
        // containers are immutable and throw UnsupportedOperationException.
        assertThrows(UnsupportedOperationException.class,
                () -> Nodes.putInObject(object, "value", JsonValue.TRUE));
        assertThrows(UnsupportedOperationException.class,
                () -> Nodes.addInArray(array, JsonValue.TRUE));

        // Mapping/copy may use JSON-P builders without changing Map/List
        // classification. Shallow copies share their nested JSON values.
        JsonObject objectCopy = Nodes.copy(object);
        JsonArray arrayCopy = Nodes.copy(array);
        assertNotSame(object, objectCopy);
        assertNotSame(array, arrayCopy);
        assertEquals(object, objectCopy);
        assertEquals(array, arrayCopy);
        assertSame(object.get("value"), objectCopy.get("value"));
        assertSame(array.get(0), arrayCopy.get(0));

        JsonObject mappedObject = (JsonObject) NodeMapper.convert(
                java.util.Collections.singletonMap("value", 7), JsonObject.class, false, NodeConfig.DEFAULT);
        JsonArray mappedArray = (JsonArray) NodeMapper.convert(
                Arrays.asList(1, 2), JsonArray.class, false, NodeConfig.DEFAULT);
        assertEquals(7, mappedObject.getInt("value"));
        assertEquals(2, mappedArray.getInt(1));

        // Node factories still require directly mutable containers; builder
        // conversion is a mapping capability, not an empty-node factory.
        assertThrows(BindingException.class, () -> Nodes.createObjectNode(JsonObject.class));
        assertThrows(BindingException.class, () -> Nodes.createArrayNode(JsonArray.class));
    }

    @Test
    void registryPreservesJavaContainerClassificationWithMappingAdapter() {
        JsonObject object = value("{\"n\":1}").asJsonObject();
        JsonArray array = value("[1]").asJsonArray();
        assertNotNull(TypeRegistry.registerTypeInfo(object.getClass()).containerInfo);
        assertNotNull(TypeRegistry.registerTypeInfo(array.getClass()).containerInfo);
        assertNotNull(TypeRegistry.registerTypeInfo(JsonObject.class).containerInfo);
        assertNotNull(TypeRegistry.registerTypeInfo(JsonArray.class).containerInfo);
        assertNotNull(TypeRegistry.registerTypeInfo(JsonObject.class).containerInfo.externalNode);
        assertNotNull(TypeRegistry.registerTypeInfo(JsonArray.class).containerInfo.externalNode);
        // The adapter lives in ContainerInfo, not the top-level TypeInfo.
        assertNull(TypeRegistry.registerTypeInfo(object.getClass()).externalNode);
        assertNull(TypeRegistry.registerTypeInfo(array.getClass()).externalNode);

        // A JSON-P scalar does not implement Map/List and remains external.
        assertNotNull(TypeRegistry.registerTypeInfo(object.get("n").getClass()).externalNode);
    }

    @Test
    void rawOfClassifiesJsonpNodes() {
        JsonObject object = value("{}").asJsonObject();
        JsonArray array = value("[]").asJsonArray();
        JsonString string = (JsonString) value("\"text\"");
        JsonNumber number = (JsonNumber) value("12");

        assertEquals(JsonType.OBJECT, JsonType.rawOf(object.getClass()));
        assertEquals(JsonType.ARRAY, JsonType.rawOf(array.getClass()));
        assertEquals(JsonType.STRING, JsonType.rawOf(string.getClass()));
        assertEquals(JsonType.NUMBER, JsonType.rawOf(number.getClass()));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void providerIsDiscoverableWithoutJsonp() throws Exception {
        URL coreClasses = ExternalNode.class.getProtectionDomain().getCodeSource().getLocation();
        URL integrationClasses = JsonpExternalProvider.class.getProtectionDomain().getCodeSource().getLocation();
        URL integrationResources = resourceRoot(JsonpExternalProvider.class.getResource(
                "/META-INF/services/org.sjf4j.external.ExternalProvider"));

        try (URLClassLoader loader = new URLClassLoader(
                new URL[] { coreClasses, integrationClasses, integrationResources }, null)) {
            assertThrows(ClassNotFoundException.class,
                    () -> Class.forName("jakarta.json.JsonValue", false, loader));
            Class providerType = Class.forName("org.sjf4j.external.ExternalProvider", true, loader);
            ServiceLoader providers = ServiceLoader.load(providerType, loader);
            Object provider = providers.iterator().next();

            assertEquals("org.sjf4j.backend.jsonp.external.JsonpExternalProvider", provider.getClass().getName());
            assertNull(providerType.getMethod("externalNode").invoke(provider));
        }
    }

    @Test
    void traversesJsonpObjectsAndArraysReadOnly() {
        ExternalNode<JsonValue, JsonValue> node = node();
        JsonObject object = value("{\"name\":\"value\",\"nil\":null,\"items\":[true,2]}").asJsonObject();
        JsonArray array = object.getJsonArray("items");

        ArrayList<String> properties = new ArrayList<>();
        node.forEachObject(object, (key, item) -> properties.add(key + ':' + item));
        assertEquals(Arrays.asList("name:\"value\"", "nil:null", "items:[true,2]"), properties);
        assertTrue(node.anyMatchObject(object, (key, item) -> key.equals("name") &&
                ((JsonString) item).getString().equals("value")));
        assertEquals(3, node.sizeInObject(object));
        assertTrue(node.containsInObject(object, "nil"));
        assertSame(JsonValue.NULL, node.getInObject(object, "nil"));

        Set<String> keys = node.keySetInObject(object);
        Set<Map.Entry<String, Object>> entries = node.entrySetInObject(object);
        assertTrue(keys.contains("name"));
        assertEquals(3, entries.size());
        assertEquals("name", entries.iterator().next().getKey());
        assertThrows(UnsupportedOperationException.class,
                () -> entries.iterator().next().setValue(JsonValue.TRUE));
        Iterator<String> keyIterator = keys.iterator();
        keyIterator.next();
        assertThrows(UnsupportedOperationException.class, keyIterator::remove);

        ArrayList<String> elements = new ArrayList<>();
        node.forEachArray(array, (index, item) -> elements.add(index + ":" + item));
        assertEquals(Arrays.asList("0:true", "1:2"), elements);
        assertTrue(node.anyMatchInArray(array, (index, item) -> index == 1 &&
                ((jakarta.json.JsonNumber) item).intValue() == 2));
        assertEquals(2, node.sizeInArray(array));
        Iterator<JsonValue> iterator = node.iteratorInArray(array);
        assertSame(JsonValue.TRUE, iterator.next());
        assertEquals(2, ((jakarta.json.JsonNumber) iterator.next()).intValue());
        assertFalse(iterator.hasNext());
    }

    @Test
    void readsAccessMetadataAndNegativeArrayIndexes() {
        ExternalNode<JsonValue, JsonValue> node = node();
        JsonObject object = value("{\"nil\":null,\"items\":[true,2]}").asJsonObject();
        JsonArray array = object.getJsonArray("items");
        NodeWalker.Access access = new NodeWalker.Access();

        node.getAccessInObject(object, "nil", access);
        assertTrue(access.present);
        assertSame(JsonValue.NULL, access.node);
        node.getAccessInObject(object, "missing", access);
        assertFalse(access.present);
        assertNull(access.node);

        assertSame(array.get(1), node.getInArray(array, -1));
        assertSame(array.get(0), node.getInArray(array, -2));
        assertNull(node.getInArray(array, -3));
        assertNull(node.getInArray(array, 2));
        node.getAccessInArray(array, -1, access);
        assertTrue(access.present);
        assertSame(array.get(1), access.node);
        node.getAccessInArray(array, 2, access);
        assertFalse(access.present);
        assertNull(access.node);
    }

    @Test
    void shallowCopiesContainersAndSharesValues() {
        ExternalNode<JsonValue, JsonValue> node = node();
        JsonObject object = value("{\"child\":{}}").asJsonObject();
        JsonArray array = value("[[]]").asJsonArray();

        JsonObject objectCopy = (JsonObject) node.copy(object);
        JsonArray arrayCopy = (JsonArray) node.copy(array);
        assertFalse(objectCopy == object);
        assertSame(object.get("child"), objectCopy.get("child"));
        assertFalse(arrayCopy == array);
        assertSame(array.get(0), arrayCopy.get(0));
        assertSame(JsonValue.NULL, node.copy(JsonValue.NULL));
        JsonValue scalar = value("\"value\"");
        assertSame(scalar, node.copy(scalar));
    }

    @Test
    void rejectsAllWritesAndFactories() {
        ExternalNode<JsonValue, JsonValue> node = node();
        JsonObject object = value("{}").asJsonObject();
        JsonArray array = value("[true]").asJsonArray();
        NodeWalker.Access access = new NodeWalker.Access();

        assertUnsupported(() -> node.replaceAllInObject(object, (key, item) -> item));
        assertUnsupported(() -> node.removeIfInObject(object, (key, item) -> true));
        assertUnsupported(() -> node.putAccessInObject(object, "key", access));
        assertUnsupported(() -> node.putAccessInArray(array, 0, access));
        assertUnsupported(() -> node.putInObject(object, "key", JsonValue.TRUE));
        assertUnsupported(() -> node.setInArray(array, 0, JsonValue.FALSE));
        assertUnsupported(() -> node.addInArray(array, JsonValue.FALSE));
        assertUnsupported(() -> node.addInArray(array, 0, JsonValue.FALSE));
        assertUnsupported(() -> node.removeInObject(object, "key"));
        assertUnsupported(() -> node.removeInArray(array, 0));
        assertUnsupported(() -> node.createObjectNode(JsonObject.class));
        assertUnsupported(() -> node.createArrayNode(JsonArray.class));
    }

    @SuppressWarnings("unchecked")
    private static ExternalNode<JsonValue, JsonValue> node() {
        ExternalNode<?, ?> discovered = ExternalRegistry.resolve(JsonObject.class);
        assertNotNull(discovered);
        return (ExternalNode<JsonValue, JsonValue>) discovered;
    }

    private static JsonValue value(String json) {
        try (jakarta.json.JsonReader reader = Json.createReader(new StringReader(json))) {
            return reader.readValue();
        }
    }

    private static void assertUnsupported(Runnable operation) {
        assertThrows(NodeException.class, operation::run);
    }

    private static URL resourceRoot(URL resource) throws Exception {
        assertNotNull(resource);
        File root = new File(resource.toURI());
        for (int i = 0; i < 3; i++) {
            root = root.getParentFile();
        }
        return root.toURI().toURL();
    }
}
