package org.sjf4j.testbench.path.comparison.compiled;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.path.*;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CompiledPathAccessTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @CompiledNavigator
    interface Paths {
        @GetByPath("$.data[0].name") Object get(Object root);
        @PutByPath("$.data[0].name") Object put(Object root, Object value);
        @PutIfParentPresentByPath("$.data[0].name") Object conditional(Object root, Object value);
        @EnsurePutByPath("$.data[0].name") Object ensure(Object root, Object value);
        @EnsurePutByPath("$.data[+].name") Object append(Object root, Object value);
        @EnsurePutIfAbsentByPath("$.data[0].name") Object absent(Object root, Object value);
        @EnsurePutByPath("$.child.name") Object pojo(Object root, Object value);
        @EnsurePutByPath("$.data.name") Object typedExternal(Map<String,JsonNode> root, Object value);
        @EnsurePutByPath("$.groups[0][0].name") Object generic(Object root, Object value);
        @PutIfParentPresentByPath("$.data[0]") Object conditionalIndex(Object root, Object value);
        @PutIfParentPresentByPath("$.data[+]") void conditionalAppend(Object root, Object value);
    }

    private final Paths paths = CompiledInstances.create(Paths.class);
    private final JsonPath path = JsonPath.parse("$.data[0].name");

    @Test
    void registeredExternalReadsAndConditionalWritesRespectShape() throws Exception {
        for (String json : List.of("{}", "{\"data\":null}", "{\"data\":{}}", "{\"data\":5}", "{\"data\":[null]}")) {
            JsonNode root = MAPPER.readTree(json);
            assertEquals(path.getNode(root), paths.get(root));
            assertEquals(path.putIfParentPresent(root, "ignored"), paths.conditional(root, "ignored"));
            assertThrows(NodeException.class, () -> paths.put(root, "invalid"));
        }
        JsonNode wrongParent = MAPPER.readTree("{\"data\":[7]}");
        assertThrows(NodeException.class, () -> paths.conditional(wrongParent, "invalid"));
    }

    @Test
    void dynamicEnsureCreatesNativeExternalContainersAndHandlesJsonNull() throws Exception {
        for (String json : List.of("{}", "{\"data\":null}", "{\"data\":[]}", "{\"data\":[null]}")) {
            ObjectNode runtime = (ObjectNode) MAPPER.readTree(json);
            ObjectNode compiled = runtime.deepCopy();
            path.ensurePut(runtime, TextNode.valueOf("first"));
            paths.ensure(compiled, TextNode.valueOf("first"));
            assertEquals(runtime, compiled);
            assertEquals(path.getNode(runtime), paths.get(compiled));
            ((ObjectNode) compiled.withArray("data").get(0)).putNull("name");
            assertNull(paths.absent(compiled, TextNode.valueOf("second")));
            assertEquals("second", compiled.path("data").path(0).path("name").asText());
            assertEquals(compiled.path("data").path(0).path("name"), paths.absent(compiled, TextNode.valueOf("ignored")));
        }
        ObjectNode compiled = MAPPER.createObjectNode();
        paths.append(compiled, TextNode.valueOf("appended"));
        assertEquals("appended", compiled.path("data").path(0).path("name").asText());
    }

    @Test
    void typedExternalSlotsUseRegisteredFactory() {
        Map<String,JsonNode> root = new LinkedHashMap<>();
        root.put("data", NullNode.instance);
        paths.typedExternal(root, TextNode.valueOf("value"));
        assertEquals("value", root.get("data").path("name").asText());
    }

    public static class Parent {
        public Child child;
    }
    public static class Child {
        public Object name;
    }

    @Test
    void dynamicEnsureUsesPojoWriteMetadataAndDoesNotReplaceExistingChild() {
        Parent root = new Parent();
        paths.pojo(root, "first");
        assertNotNull(root.child);
        Child child = root.child;
        paths.pojo(root, "second");
        assertSame(child, root.child);
        assertEquals("second", child.name);
    }

    public static class GenericParent {
        private int reads;
        private final List<List<Child>> groups = new ArrayList<>();
        public List<List<Child>> getGroups() {
            reads++;
            return groups;
        }
    }

    public static class TypedGroups extends LinkedHashMap<String,List<List<Child>>> {}

    @Test
    void deferredNativeTypesPreserveGenericChildrenWithoutReadingGetterTwice() {
        GenericParent root = new GenericParent();
        root.groups.add(new ArrayList<>());
        paths.generic(root, "first");
        assertEquals(1, root.reads);
        assertEquals("first", root.groups.get(0).get(0).name);
        paths.generic(root, "second");
        assertEquals(2, root.reads);
        assertEquals("second", root.groups.get(0).get(0).name);

        TypedGroups map = new TypedGroups();
        map.put("groups", new ArrayList<>(List.of(new ArrayList<Child>())));
        paths.generic(map, "first");
        assertEquals("first", map.get("groups").get(0).get(0).name);
    }

    @Test
    void dynamicFinalWritesSkipOnlyNullParents() {
        Map<String,Object> root = new LinkedHashMap<>();
        root.put("data", Optional.of(Optional.empty()));
        assertNull(paths.conditionalIndex(root, "ignored"));
        paths.conditionalAppend(root, "ignored");
        root.put("data", List.of(Optional.empty()));
        assertNull(paths.conditional(root, "ignored"));
        assertThrows(NodeException.class, () -> paths.put(root, "invalid"));

        ObjectNode external = MAPPER.createObjectNode();
        external.putNull("data");
        assertNull(paths.conditionalIndex(external, TextNode.valueOf("ignored")));
        paths.conditionalAppend(external, TextNode.valueOf("ignored"));
        assertTrue(external.path("data").isNull());
        external.put("data", 1);
        assertThrows(NodeException.class, () -> paths.conditionalIndex(external, TextNode.valueOf("invalid")));
        assertThrows(NodeException.class, () -> paths.conditionalAppend(external, TextNode.valueOf("invalid")));
    }

    @Test
    void dynamicNullSlotIsReplacedButWrongShapeIsNot() {
        Map<String,Object> root = new LinkedHashMap<>();
        root.put("data", NullNode.instance);
        paths.ensure(root, "first");
        assertEquals("first", path.getNode(root));
        root.put("data", Set.of("wrong"));
        assertThrows(NodeException.class, () -> paths.ensure(root, "invalid"));
        assertEquals(Set.of("wrong"), root.get("data"));
        root.put("data", Optional.of(Optional.of(new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("name","old")))))));
        assertEquals("old", paths.get(root));
        assertEquals("old", paths.put(root, "new"));
        assertEquals("new", path.getNode(root));
    }
}
