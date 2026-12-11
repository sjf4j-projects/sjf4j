package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeKind;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.regex.RegexEngine;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilterExprTest {

    @Test
    void missingSentinelIsSharedByRuntimeAndGeneratedHelpers() {
        JsonObject root = JsonObject.of("nil", null);
        NodeWalker.Access access = new NodeWalker.Access();
        FilterExpr.PathExpr absent = new FilterExpr.PathExpr(JsonPath.parse("@.absent"));
        FilterExpr.PathExpr present = new FilterExpr.PathExpr(JsonPath.parse("@.nil"));
        assertSame(NodeWalker.MISSING, absent.eval(root, root, access));
        assertSame(NodeWalker.MISSING, absent.evalValueRaw(root, root, access));
        assertSame(NodeKind.MISSING, access.kind);
        assertSame(NodeWalker.MISSING, PathSupport.value(root, new Object[]{"absent"}, 0, 1, access));
        assertSame(NodeWalker.MISSING, PathSupport.valueRaw(root, new Object[]{"absent"}, 0, access));
        assertSame(root, PathSupport.value(root, new Object[]{"absent"}, 0, 0, access));
        assertSame(null, PathSupport.value(root, new Object[]{"nil", "absent"}, 0, 1, access));
        assertSame(null, PathSupport.value(root, new Object[]{"absent", "nil"}, 1, 2, access));
        assertSame(NodeWalker.MISSING, access.missingValueRaw());
        assertNull(access.node);
        assertFalse(access.present);
        assertEquals(NodeKind.MISSING, access.kind);
        assertSame(null, present.eval(root, root, access));
        assertSame(null, present.evalValueRaw(root, root, access));
        assertSame(NodeKind.VALUE_NULL, access.kind);
        assertSame(null, PathSupport.valueRaw(root, new Object[]{"nil"}, 0, access));
        assertFalse(absent.evalTruth(root, root, access));
        assertTrue(present.evalTruth(root, root, access));
        assertSame(null, JsonPath.parse("$.absent").getNode(root));
        assertFalse(JsonPath.parse("$.absent").contains(root));
        assertTrue(JsonPath.parse("$.nil").contains(root));
    }

    @Test
    void missingValueRawClearsReusedAccessForEverySelector() {
        JsonObject root = JsonObject.of("nil", null, "items", JsonArray.of(1));
        NodeWalker.Access access = new NodeWalker.Access();
        String[] paths = {"@.absent", "@.nil.child", "@.absent.child", "@.items[1]"};
        Object[][] selectors = {{"absent"}, {"nil", "child"}, {"absent", "child"}, {"items", 1}};
        for (int i = 0; i < paths.length; i++) {
            access.node = 42;
            access.kind = NodeKind.VALUE_NUMBER;
            access.present = true;
            assertSame(NodeWalker.MISSING,
                    new FilterExpr.PathExpr(JsonPath.parse(paths[i])).evalValueRaw(root, root, access));
            assertNull(access.node);
            assertSame(NodeKind.MISSING, access.kind);
            assertFalse(access.present);

            access.node = 42;
            access.kind = NodeKind.VALUE_NUMBER;
            access.present = true;
            assertSame(NodeWalker.MISSING, PathSupport.valueRaw(root, selectors[i], 0, access));
            assertNull(access.node);
            assertSame(NodeKind.MISSING, access.kind);
            assertFalse(access.present);
        }
        assertNull(PathSupport.valueRaw(root, new Object[]{"nil"}, 0, access));
        assertSame(NodeKind.VALUE_NULL, access.kind);
        assertTrue(access.present);
    }

    @Test
    void valueRawEvaluationReportsKnownKindsAndPreservesDynamicValues() {
        NodeWalker.Access access = new NodeWalker.Access();
        access.present = true;
        Object object = JsonObject.of("a", 1);
        Object[] literals = {null, "x", 1, true, 'a', NodeKind.UNKNOWN,
                object, Arrays.asList(1), Optional.of(2), Optional.empty(), NodeWalker.MISSING};
        Object[] raw = {null, "x", 1, true, 'a', NodeKind.UNKNOWN,
                object, literals[7], 2, null, NodeWalker.MISSING};
        NodeKind[] kinds = {NodeKind.VALUE_NULL, NodeKind.VALUE_STRING,
                NodeKind.VALUE_NUMBER, NodeKind.VALUE_BOOLEAN, NodeKind.VALUE_STRING_CHARACTER,
                NodeKind.VALUE_STRING_ENUM, NodeKind.OBJECT_JSON_OBJECT, NodeKind.ARRAY_LIST,
                NodeKind.VALUE_NUMBER, NodeKind.VALUE_NULL, NodeKind.MISSING};
        for (int i = 0; i < literals.length; i++) {
            FilterExpr expr = new FilterExpr.LiteralExpr(literals[i]);
            assertSame(literals[i], expr.eval(null, null, access));
            assertEquals(raw[i], expr.evalValueRaw(null, null, access));
            assertEquals(raw[i] == NodeWalker.MISSING ? null : raw[i], access.node);
            assertSame(kinds[i], access.kind);
            assertEquals(raw[i] != NodeWalker.MISSING, access.present);
        }
        FilterExpr custom = (root, current, scratch) -> Optional.of(3);
        assertEquals(3, custom.evalValueRaw(null, null, access));
        assertSame(NodeKind.VALUE_NUMBER, access.kind);

        JsonObject root = JsonObject.of("n", 1);
        for (String expression : Arrays.asList("!false", "@.n == 1", "@.n > 2",
                "@.n == 1 && true", "@.n == 2 || true")) {
            FilterExpr expr = PathSyntax.parseFilter(expression);
            boolean expected = !expression.equals("@.n > 2");
            assertEquals(expected, expr.evalTruth(root, root, access));
            assertEquals(expected, expr.eval(root, root, access));
            assertEquals(expected, expr.evalValueRaw(root, root, access));
            assertEquals(expected, access.node);
            assertSame(NodeKind.VALUE_BOOLEAN, access.kind);
        }
    }

    @Test
    void comparesResolvedMissingSeparatelyFromNullAndUnknown() {
        Object missing = NodeWalker.MISSING;
        assertTrue(FilterExpr.compare(FilterExpr.Op.EQ, missing, NodeKind.MISSING, missing, NodeKind.MISSING));
        assertTrue(FilterExpr.compare(FilterExpr.Op.LE, missing, NodeKind.MISSING, missing, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.GE, missing, null, missing, NodeKind.MISSING));
        assertTrue(FilterExpr.compare(FilterExpr.Op.EQ, missing, null, missing, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.NE, missing, NodeKind.MISSING, missing, NodeKind.MISSING));
        assertFalse(FilterExpr.compare(FilterExpr.Op.GT, missing, NodeKind.MISSING, missing, NodeKind.MISSING));
        assertFalse(FilterExpr.compare(FilterExpr.Op.LT, missing, NodeKind.MISSING, missing, NodeKind.MISSING));
        assertFalse(FilterExpr.compare(FilterExpr.Op.NIN, missing, NodeKind.MISSING, Collections.emptyList(), null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.NIN, null, NodeKind.VALUE_NULL, missing, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, null, NodeKind.VALUE_NULL, missing, NodeKind.MISSING));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, missing, NodeKind.MISSING, null, NodeKind.VALUE_NULL));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, missing, NodeKind.MISSING, new Object(), NodeKind.UNKNOWN));
        assertTrue(FilterExpr.compare(FilterExpr.Op.NE, missing, NodeKind.MISSING, null, NodeKind.VALUE_NULL));
        assertFalse(FilterExpr.truth(missing, NodeKind.MISSING));
    }

    @Test
    void dynamicArrayElementsDistinguishMissingFromPresentNull() {
        JsonObject root = JsonObject.of("nil", null);
        NodeWalker.Access access = new NodeWalker.Access();
        FilterExpr.ArrayExpr missing = new FilterExpr.ArrayExpr(Collections.singletonList(
                new FilterExpr.PathExpr(JsonPath.parse("@.absent"))));
        FilterExpr.ArrayExpr present = new FilterExpr.ArrayExpr(Collections.singletonList(
                new FilterExpr.PathExpr(JsonPath.parse("@.nil"))));
        NodeWalker.Access[] absentValues = (NodeWalker.Access[]) missing.evalValueRaw(root, root, access);
        NodeWalker.Access[] presentValues = (NodeWalker.Access[]) present.evalValueRaw(root, root, access);
        assertSame(NodeKind.MISSING, absentValues[0].kind);
        assertSame(NodeKind.VALUE_NULL, presentValues[0].kind);
        assertFalse(FilterExpr.compare(FilterExpr.Op.IN, null, NodeKind.VALUE_NULL, absentValues, NodeKind.ARRAY_LIST));
        assertTrue(FilterExpr.compare(FilterExpr.Op.IN, null, NodeKind.VALUE_NULL, presentValues, NodeKind.ARRAY_LIST));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, absentValues, NodeKind.ARRAY_LIST, presentValues, NodeKind.ARRAY_LIST));
        assertTrue(FilterExpr.compare(FilterExpr.Op.EQ, absentValues, NodeKind.ARRAY_LIST,
                missing.evalValueRaw(root, root, access), NodeKind.ARRAY_LIST));
    }

    @Test
    void resolvedNumericOrderingMatchesStoredNodeComparison() {
        Number[] numbers = {1, 2L, 1.0f, 2.0, -0.0, 0.0,
                new java.math.BigDecimal("9007199254740993"),
                new java.math.BigInteger("9007199254740992")};
        FilterExpr.Op[] operators = {FilterExpr.Op.GT, FilterExpr.Op.GE,
                FilterExpr.Op.LT, FilterExpr.Op.LE, FilterExpr.Op.EQ, FilterExpr.Op.NE,
                FilterExpr.Op.IN, FilterExpr.Op.NIN};
        for (Number a : numbers) {
            for (Number b : numbers) {
                for (FilterExpr.Op op : operators) {
                    assertEquals(FilterExpr.compare(op, a, null, b, null),
                            FilterExpr.compare(op, a, NodeKind.VALUE_NUMBER, b, NodeKind.VALUE_NUMBER),
                            op + ": " + a + ", " + b);
                }
            }
        }
    }

    @Test
    void kindSensitiveValuesAreNotStructuralOrLogicalNull() {
        Object raw = Collections.singletonMap("x", 1);
        Object equivalent = Collections.singletonMap("x", 1L);
        NodeKind map = NodeKind.VALUE_CODEC_MAP;
        NodeKind text = NodeKind.VALUE_CODEC_STRING;
        NodeKind number = NodeKind.VALUE_CODEC_NUMBER;
        assertTrue(FilterExpr.compare(FilterExpr.Op.EQ, raw, map, equivalent, map));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, raw, map, raw, NodeKind.OBJECT_MAP));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, raw, NodeKind.OBJECT_MAP, raw, map));
        assertTrue(FilterExpr.compare(FilterExpr.Op.EQ, null, text, null, text));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, null, text, null, number));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, null, text, null, NodeKind.VALUE_NULL));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, null, NodeKind.VALUE_NULL, null, text));
        assertTrue(FilterExpr.truth(raw, map));
        assertFalse(FilterExpr.truth(null, text));
        assertFalse(FilterExpr.compare(FilterExpr.Op.GT, raw, map, 0, NodeKind.VALUE_NUMBER));
        assertFalse(FilterExpr.compare(FilterExpr.Op.GT, 0, NodeKind.VALUE_NUMBER, raw, map));
    }

    @Test
    void testTruthAndComparisons() {
        assertFalse(FilterExpr.truth(null, null));
        assertFalse(FilterExpr.truth(NodeWalker.MISSING, null));
        assertTrue(FilterExpr.truth(true, null));
        assertFalse(FilterExpr.truth(false, null));
        assertFalse(FilterExpr.truth(0, null));
        assertTrue(FilterExpr.truth(1, null));
        assertFalse(FilterExpr.truth("", null));
        assertTrue(FilterExpr.truth("x", null));
        assertFalse(FilterExpr.truth(new JsonArray(), null));
        assertTrue(FilterExpr.truth(JsonArray.of(1), null));
        assertTrue(FilterExpr.truth(JsonObject.of("a", 1), null));

        assertTrue(FilterExpr.compare(FilterExpr.Op.GT, 2, null, 1, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.GE, 2, null, 2, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.LT, 1, null, 2, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.LE, 2, null, 2, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.GT, "b", null, "a", null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.GT, "a", null, 1, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.LT, true, null, false, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.EQ, 1, null, 1L, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.GE, "a", null, 1, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.LE, true, null, false, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.EQ, NodeWalker.MISSING, null, null, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.IN, NodeWalker.MISSING, null, Collections.emptyList(), null));
    }

    @Test
    void singularCurrentPathPreservesMissingAndNull() {
        JsonObject root = JsonObject.of("items", JsonArray.of(
                JsonObject.of("age", 2), JsonObject.of(), JsonObject.of("age", null)));
        FilterExpr.PathExpr age = new FilterExpr.PathExpr(JsonPath.parse("@.age"));

        assertEquals(2, age.eval(root, ((JsonArray) root.get("items")).get(0), new NodeWalker.Access()));
        assertSame(NodeWalker.MISSING, age.eval(root, ((JsonArray) root.get("items")).get(1), new NodeWalker.Access()));
        assertEquals(null, age.eval(root, ((JsonArray) root.get("items")).get(2), new NodeWalker.Access()));
        assertEquals(Collections.singletonList(JsonObject.of("age", null)),
                JsonPath.parse("$.items[?(@.age == null)]").find(root));
    }

    @Test
    void queryLocalAccessIsReusableAcrossNestedPredicatesAndMissingValues() {
        JsonObject root = JsonObject.fromJson("{\"threshold\":10,\"items\":["
                + "{\"price\":12,\"active\":true},{\"price\":7,\"active\":true},"
                + "{\"price\":14},{\"price\":null},{},"
                + "{\"price\":20,\"active\":false}]}");
        FilterExpr predicate = PathSyntax.parseFilter(
                "(@.price > $.threshold && @.active) || @.price == null");
        JsonArray items = root.getJsonArray("items");
        NodeWalker.Access scratch = new NodeWalker.Access();

        // Reusing one Access must not retain a preceding item's present flag.
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            assertEquals(predicate.evalTruth(root, item, new NodeWalker.Access()),
                    predicate.evalTruth(root, item, scratch), "item " + i);
        }
        // A custom FilterExpr overriding evalTruth retains its semantics.
        FilterExpr custom = new FilterExpr() {
            @Override
            public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
                return false;
            }

            @Override
            public boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
                return true;
            }
        };
        assertTrue(custom.evalTruth(root, items.get(0), scratch));

        FilterExpr existence = PathSyntax.parseFilter("@.price");
        assertTrue(existence.evalTruth(root, items.get(3), scratch));
        assertFalse(existence.evalTruth(root, items.get(4), scratch));
        assertTrue(existence.evalTruth(root, items.get(0), scratch));
    }

    @Test
    void nonSingularPathsAreAllowedForExistenceButNotComparisons() {
        JsonObject root = JsonObject.fromJson("{\"users\":[{\"age\":1},{\"age\":3}]}");
        assertEquals(Collections.singletonList(root), JsonPath.parse("$[?@.users[?(@.age > 2)]]").find(JsonArray.of(root)));
        NodeException error = assertThrows(NodeException.class,
                () -> JsonPath.parse("$[?(@.users[*].age > 2)]"));
        assertTrue(error.getMessage().contains("@.users[*].age"));
    }

    @Test
    void nonSingularTailFunctionMustReturnScalarForComparison() {
        FunctionRegistry.register(new FunctionRegistry.FunctionDescriptor("arrayForComparison", (target, args) -> JsonArray.of(1)));
        NodeException error = assertThrows(NodeException.class,
                () -> JsonPath.parse("$[?(@..value.arrayForComparison() == 1)]").find(JsonArray.of(JsonObject.of("value", 1))));
        assertTrue(error.getMessage().contains("@..value.arrayForComparison()"));
        assertTrue(error.getMessage().contains("ARRAY"));
    }

    @Test
    void testMatch() {
        Pattern pattern = Pattern.compile("ha");
        assertTrue(FilterExpr.compare(FilterExpr.Op.MATCH, "han", null, pattern, null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.MATCH, JsonArray.of("no", "han"), null, pattern, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.MATCH, JsonArray.of(1, 2), null, pattern, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.MATCH, null, null, pattern, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.MATCH, "han", null, "not-pattern", null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.MATCH, JsonObject.of("a", 1), null, pattern, null));
    }

    @Test
    void testIn() {
        assertTrue(FilterExpr.compare(FilterExpr.Op.IN, "S", null, JsonArray.of("XS", "S", "M"), null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.IN, 1, null, Arrays.asList(1L, 2L), null));
        assertTrue(FilterExpr.compare(FilterExpr.Op.IN, null, null, Collections.singletonList(null), null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.IN, true, null, false, null));
        assertFalse(FilterExpr.compare(FilterExpr.Op.IN, "XL", null, JsonArray.of("XS", "S", "M"), null));
    }

    @Test
    void testExpressionImplementations() {
        FilterExpr.LiteralExpr nullExpr = new FilterExpr.LiteralExpr(null);
        FilterExpr.LiteralExpr stringExpr = new FilterExpr.LiteralExpr("han");
        FilterExpr.LiteralExpr numberExpr = new FilterExpr.LiteralExpr(12);
        FilterExpr.LiteralExpr boolExpr = new FilterExpr.LiteralExpr(true);
        FilterExpr.LiteralExpr otherExpr = new FilterExpr.LiteralExpr(JsonObject.of("a", 1));
        assertEquals("null", nullExpr.toString());
        assertEquals("\"han\"", stringExpr.toString());
        assertEquals("12", numberExpr.toString());
        assertEquals("true", boolExpr.toString());
        assertEquals("J{a=1}", otherExpr.toString());

        JsonObject root = JsonObject.of("name", "root", "child", JsonObject.of("name", "current"));
        FilterExpr.PathExpr rootPath = new FilterExpr.PathExpr(JsonPath.parse("$.name"));
        FilterExpr.PathExpr currentPath = new FilterExpr.PathExpr(JsonPath.parse("@.name"));
        assertEquals("root", rootPath.eval(root, root.getJsonObject("child"), new NodeWalker.Access()));
        assertEquals("current", currentPath.eval(root, root.getJsonObject("child"), new NodeWalker.Access()));
        assertEquals("$.name", rootPath.toString());

        FilterExpr.UnaryExpr truthy = new FilterExpr.UnaryExpr(true, currentPath);
        FilterExpr.UnaryExpr falsy = new FilterExpr.UnaryExpr(false, new FilterExpr.LiteralExpr(false));
        assertEquals(Boolean.TRUE, truthy.eval(root, root.getJsonObject("child"), new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, falsy.eval(root, root.getJsonObject("child"), new NodeWalker.Access()));
        assertEquals("@.name", truthy.toString());
        assertEquals("!false", falsy.toString());

        FilterExpr left = new FilterExpr.LiteralExpr(2);
        FilterExpr right = new FilterExpr.LiteralExpr(1);
        assertEquals(Boolean.FALSE, new FilterExpr.BinaryExpr(left, right, FilterExpr.Op.EQ).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(left, right, FilterExpr.Op.NE).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(left, right, FilterExpr.Op.GT).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(left, right, FilterExpr.Op.GE).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(right, left, FilterExpr.Op.LT).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(right, left, FilterExpr.Op.LE).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(new FilterExpr.LiteralExpr(true), new FilterExpr.LiteralExpr(true), FilterExpr.Op.AND).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(new FilterExpr.LiteralExpr(false), new FilterExpr.LiteralExpr(true), FilterExpr.Op.OR).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(new FilterExpr.LiteralExpr("han"), new FilterExpr.RegexExpr("/ha/", "ha", 0, RegexEngine.JDK_ENGINE), FilterExpr.Op.MATCH).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.FALSE, new FilterExpr.BinaryExpr(new FilterExpr.LiteralExpr("han"), new FilterExpr.LiteralExpr("ha"), FilterExpr.Op.MATCH).eval(root, root, new NodeWalker.Access()));
        assertEquals("(2 > 1)", new FilterExpr.BinaryExpr(left, right, FilterExpr.Op.GT).toString());

        FunctionRegistry.register(new FunctionRegistry.FunctionDescriptor("joinCount", (target, args) -> ((List<?>) target).size()));
        FilterExpr.FunctionExpr functionExpr = new FilterExpr.FunctionExpr("joinCount", Arrays.asList(new FilterExpr.LiteralExpr(Arrays.asList(1, 2, 3))), RegexEngine.JDK_ENGINE);
        assertEquals(3, functionExpr.eval(root, root, new NodeWalker.Access()));

        FilterExpr.RegexExpr regexExpr = new FilterExpr.RegexExpr("/ha/", "ha", 0, RegexEngine.JDK_ENGINE);
        assertSame(regexExpr.eval(root, root, new NodeWalker.Access()), regexExpr.eval(root, root, new NodeWalker.Access()));
        assertEquals("/ha/", regexExpr.toString());

        FilterExpr.ArrayExpr arrayExpr = new FilterExpr.ArrayExpr(Arrays.asList(
                new FilterExpr.LiteralExpr("han"),
                new FilterExpr.LiteralExpr(12),
                new FilterExpr.LiteralExpr(true),
                new FilterExpr.LiteralExpr(null)
        ));
        assertEquals(Arrays.asList("han", 12, true, null), arrayExpr.eval(root, root, new NodeWalker.Access()));
        assertEquals("[\"han\", 12, true, null]", arrayExpr.toString());

        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(
                new FilterExpr.LiteralExpr("han"),
                new FilterExpr.ArrayExpr(Arrays.asList(new FilterExpr.LiteralExpr("ha"), new FilterExpr.LiteralExpr("han"))),
                FilterExpr.Op.IN).eval(root, root, new NodeWalker.Access()));
        assertEquals(Boolean.TRUE, new FilterExpr.BinaryExpr(
                new FilterExpr.LiteralExpr("han"),
                new FilterExpr.ArrayExpr(Arrays.asList(new FilterExpr.LiteralExpr("ha"), new FilterExpr.LiteralExpr("ho"))),
                FilterExpr.Op.NIN).eval(root, root, new NodeWalker.Access()));
    }

    @Test
    void testEscapedStringParsingAndShortCircuit() {
        assertEquals("a'b", PathSyntax.parseFilter("'a\\'b'").eval(null, null, new NodeWalker.Access()));
        assertEquals("a\"b\n", PathSyntax.parseFilter("\"a\\\"b\\n\"").eval(null, null, new NodeWalker.Access()));
        assertEquals("\\'\"\b\f\n\r\tA", PathSyntax.parseFilter("'\\\\\\'\\\"\\b\\f\\n\\r\\t\\u0041'").eval(null, null, new NodeWalker.Access()));
        assertThrows(NodeException.class, () -> PathSyntax.parseFilter("'\\x'"));
        assertThrows(NodeException.class, () -> PathSyntax.parseFilter("'\\u12'"));
        assertThrows(NodeException.class, () -> PathSyntax.parseFilter("'\\uZZZZ'"));
        assertTrue(PathSyntax.parseFilter("'HAN' =~ /ha/imsug").evalTruth(null, null, new NodeWalker.Access()));

        FunctionRegistry.register(new FunctionRegistry.FunctionDescriptor("explodeFilterExpr", (target, args) -> {
            throw new IllegalStateException("boom");
        }));

        assertFalse(PathSyntax.parseFilter("false && explodeFilterExpr()").evalTruth(null, null, new NodeWalker.Access()));
        assertTrue(PathSyntax.parseFilter("true || explodeFilterExpr()").evalTruth(null, null, new NodeWalker.Access()));
    }
}
