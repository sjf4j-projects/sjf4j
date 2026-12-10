package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationException;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.Set;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Each array keyword is independent; only prefixItems/items share their local index scope. */
public class CompiledValidatorArrayItemsTest {
    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"integer\"},{\"type\":\"string\"}],"
                + "\"items\":{\"type\":\"boolean\"}}")
        boolean positionalAndRest(Object value);

        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"integer\"}],\"items\":false}")
        boolean noExtra(Object value);

        @ValidJsonSchema("{\"prefixItems\":[true,false],\"items\":true}")
        boolean booleanPrefixes(Object value);

        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"null\"}]}")
        boolean nullPrefix(Object value);

        @ValidJsonSchema("{\"allOf\":[{\"prefixItems\":[{\"minimum\":3}]}],"
                + "\"items\":{\"minimum\":5}}")
        boolean applicatorDoesNotShiftItems(Object value);

        @ValidJsonSchema("{\"uniqueItems\":true}")
        boolean unique(Object value);

        @ValidJsonSchema("{\"uniqueItems\":false}")
        boolean allowDuplicates(Object value);

        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"string\"}],"
                + "\"uniqueItems\":true,\"items\":false}")
        boolean constrainedUnique(Object value);

        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"integer\"}],\"items\":false}")
        boolean primitiveArray(int[] value);

        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"string\"}],\"items\":false}")
        void requirePrefix(Object value);

        @ValidJsonSchema("{\"prefixItems\":[true,false,false],\"items\":false}")
        void requireBooleanPrefix(Object value);

        @ValidJsonSchema("{\"prefixItems\":[{\"type\":\"integer\"}],\"items\":false}")
        void requirePrimitivePrefix(int[] value);

        @ValidJsonSchema("{\"items\":{\"type\":\"integer\"}}")
        boolean allPrimitiveItems(int[] value);

        @ValidJsonSchema("{\"prefixItems\":[{\"minimum\":2},true,true]}")
        boolean prefixOnly(Object value);

        @ValidJsonSchema("{\"prefixItems\":[{\"minimum\":2},true,true]}")
        boolean prefixOnlyList(List<Integer> value);

        @ValidJsonSchema("{\"prefixItems\":[{\"minimum\":2},true,true]}")
        boolean prefixOnlyArray(int[] value);

        @ValidJsonSchema("{\"prefixItems\":[true,true,{\"minimum\":2},true],\"items\":{\"minimum\":5}}")
        boolean mixedList(List<Integer> value);

        @ValidJsonSchema("{\"prefixItems\":[true,true,{\"minimum\":2},true],\"items\":{\"minimum\":5}}")
        boolean mixedArray(int[] value);

        @ValidJsonSchema("{\"prefixItems\":[true,true,{\"minimum\":2},true],\"items\":{\"minimum\":5}}")
        boolean mixedSet(Set<Integer> value);

        @ValidJsonSchema("{\"prefixItems\":[true,true,{\"minimum\":2},true],\"items\":{\"minimum\":5}}")
        void requireMixed(Object value);

        @ValidJsonSchema("{\"items\":{\"minimum\":5}}")
        void requireHomogeneous(List<Integer> value);

        @ValidJsonSchema("{\"items\":{\"minimum\":5}}")
        void requireHomogeneousArray(int[] value);
    }

    @Test
    void prefixAndItemsUseTheirOwnIndices() {
        Checks v = CompiledInstances.create(Checks.class);
        assertTrue(v.positionalAndRest(List.of(1, "two", true, false)));
        assertTrue(v.positionalAndRest(List.of(1, "two")));
        assertTrue(v.positionalAndRest(List.of(1)));
        assertTrue(v.positionalAndRest(List.of()));
        assertFalse(v.positionalAndRest(List.of("one", "two", true)));
        assertFalse(v.positionalAndRest(List.of(1, false)));
        assertFalse(v.positionalAndRest(List.of(1, "two", 3)));
        assertTrue(v.positionalAndRest("not an array"));
        assertTrue(v.positionalAndRest(null));
        assertTrue(v.positionalAndRest(new Object[]{1, "two", true}));
        assertFalse(v.positionalAndRest(new Object[]{1, "two", 2}));
    }

    @Test
    void booleanAndNullPrefixSchemas() {
        Checks v = CompiledInstances.create(Checks.class);
        assertTrue(v.noExtra(List.of()));
        assertTrue(v.noExtra(List.of(12)));
        assertFalse(v.noExtra(List.of(12, 1)));
        assertFalse(v.noExtra(List.of("12")));

        assertTrue(v.booleanPrefixes(List.of(1)));
        assertFalse(v.booleanPrefixes(List.of(1, 2)));
        assertTrue(v.booleanPrefixes(List.of()));
        assertTrue(v.nullPrefix(Arrays.asList((Object) null, "anything")));
        assertFalse(v.nullPrefix(List.of(1)));

        assertTrue(v.primitiveArray(new int[]{3}));
        assertFalse(v.primitiveArray(new int[]{3, 4}));
        assertTrue(v.primitiveArray(null));
    }

    @Test
    void applicatorPrefixNeverChangesSiblingItemsOffset() {
        Checks v = CompiledInstances.create(Checks.class);
        assertTrue(v.applicatorDoesNotShiftItems(List.of(5, 6)));
        assertFalse(v.applicatorDoesNotShiftItems(List.of(4, 6)));
        assertFalse(v.applicatorDoesNotShiftItems(List.of(6, 4)));
        assertTrue(v.applicatorDoesNotShiftItems(List.of()));
    }

    @Test
    void uniqueItemsUsesJsonStructuralEquality() {
        Checks v = CompiledInstances.create(Checks.class);
        assertTrue(v.unique(List.of(1, 2, 3)));
        assertFalse(v.unique(List.of(1, 2, 1)));
        assertFalse(v.unique(List.of(1, 1.0)));
        assertFalse(v.unique(Arrays.asList(null, null)));
        assertFalse(v.unique(List.of(Map.of("a", 1, "b", 2),
                Map.of("b", 2, "a", 1))));
        assertFalse(v.unique(List.of(List.of(1, 2), List.of(1, 2))));
        assertTrue(v.unique("not an array"));
        assertTrue(v.unique(null));
        assertTrue(v.allowDuplicates(List.of(1, 1, 1)));
        assertTrue(v.constrainedUnique(List.of("ok")));
        assertFalse(v.constrainedUnique(List.of("ok", "ok")));
        assertFalse(v.constrainedUnique(List.of("ok", 1)));
    }

    @Test
    void foldedArrayChecksPreserveFirstRejectedIndex() {
        Checks v = CompiledInstances.create(Checks.class);
        v.requireBooleanPrefix(List.of(1));
        ValidationException prefix = assertThrows(ValidationException.class,
                () -> v.requireBooleanPrefix(List.of(1, 2, 3, 4)));
        assertEquals("/1", prefix.getResult().getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/prefixItems/1", prefix.getResult().getLastError().getKeywordPs().rootedPointerExpr());
        v.requirePrimitivePrefix(new int[]{1});
        ValidationException items = assertThrows(ValidationException.class,
                () -> v.requirePrimitivePrefix(new int[]{1, 2, 3}));
        assertEquals("/1", items.getResult().getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/items", items.getResult().getLastError().getKeywordPs().rootedPointerExpr());
        assertTrue(v.allPrimitiveItems(new int[]{1, 2, 3}));
        assertTrue(v.allPrimitiveItems(null));
    }

    private static final class CountingList extends AbstractList<Integer> {
        private final List<Integer> values;
        private int reads;

        CountingList(Integer... values) { this.values = Arrays.asList(values); }
        @Override public int size() { return values.size(); }
        @Override public Integer get(int index) { reads++; return values.get(index); }
    }

    @Test
    void prefixOnlyDoesNotReadUnusedTail() {
        Checks v = CompiledInstances.create(Checks.class);
        CountingList dynamic = new CountingList(2, 0, 0, 0, 0);
        assertTrue(v.prefixOnly(dynamic));
        assertEquals(1, dynamic.reads);
        CountingList typed = new CountingList(2, 0, 0, 0, 0);
        assertTrue(v.prefixOnlyList(typed));
        assertEquals(1, typed.reads);
        assertTrue(v.prefixOnlyArray(new int[]{2, 0, 0, 0}));
        assertFalse(v.prefixOnlyArray(new int[]{1, 0, 0, 0}));
        assertTrue(v.prefixOnlyArray(new int[]{}));
    }

    @Test
    void suffixStartsAfterEveryDeclaredPrefixIncludingPasses() {
        Checks v = CompiledInstances.create(Checks.class);
        CountingList values = new CountingList(0, 0, 2, 0, 5, 6);
        assertTrue(v.mixedList(values));
        assertEquals(6, values.reads);
        assertTrue(v.mixedList(new LinkedList<>(List.of(0, 0, 2, 0, 5))));
        assertTrue(v.mixedSet(new LinkedHashSet<>(List.of(0, 1, 2, 3, 5, 6))));
        assertTrue(v.mixedArray(new int[]{0, 0, 2, 0, 5}));
        assertTrue(v.mixedArray(new int[]{0, 0}));
        assertFalse(v.mixedArray(new int[]{0, 0, 1, 0, 5}));
        assertFalse(v.mixedArray(new int[]{0, 0, 2, 0, 4}));
        assertFalse(v.mixedList(List.of(0, 0, 2, 0, 4)));
    }

    @Test
    void diagnosticPathsUseActualPrefixAndSuffixIndices() {
        Checks v = CompiledInstances.create(Checks.class);
        ValidationException prefix = assertThrows(ValidationException.class,
                () -> v.requireMixed(List.of(0, 0, 1, 0, 5)));
        assertEquals("/2", prefix.getResult().getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/prefixItems/2/minimum", prefix.getResult().getLastError().getKeywordPs().rootedPointerExpr());
        ValidationException suffix = assertThrows(ValidationException.class,
                () -> v.requireMixed(List.of(0, 0, 2, 0, 5, 4)));
        assertEquals("/5", suffix.getResult().getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/items/minimum", suffix.getResult().getLastError().getKeywordPs().rootedPointerExpr());
        for (ValidationException ex : List.of(
                assertThrows(ValidationException.class, () -> v.requireHomogeneous(List.of(5, 4))),
                assertThrows(ValidationException.class, () -> v.requireHomogeneousArray(new int[]{5, 4})))) {
            assertEquals("/1", ex.getResult().getLastError().getInstancePs().rootedPointerExpr());
        }
    }

    @Test
    void requireValidReportsActualPrefixIndex() {
        Checks v = CompiledInstances.create(Checks.class);
        ValidationException ex = assertThrows(ValidationException.class,
                () -> v.requirePrefix(List.of(1)));
        assertEquals("/0", ex.getResult().getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/prefixItems/0/type",
                ex.getResult().getLastError().getKeywordPs().rootedPointerExpr());
    }
}
