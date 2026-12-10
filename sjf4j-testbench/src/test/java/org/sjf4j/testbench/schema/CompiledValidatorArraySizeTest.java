package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorArraySizeTest {
    static final String RANGE = "{\"minItems\":2,\"maxItems\":16}";
    static final String COMBINED = "{\"minItems\":2,\"maxItems\":16,\"contains\":true,"
            + "\"minContains\":3,\"maxContains\":10,"
            + "\"prefixItems\":[true,true,true,true,true,true,true,true],\"items\":false}";
    static final String SINGLE = "{\"minItems\":2}";

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(RANGE) boolean range(Object value);
        @ValidJsonSchema(RANGE) boolean rangeList(List<Integer> value);
        @ValidJsonSchema(RANGE) boolean rangeArray(int[] value);
        @ValidJsonSchema(RANGE) boolean rangeSet(Set<Integer> value);
        @ValidJsonSchema(COMBINED) boolean combined(Object value);
        @ValidJsonSchema(COMBINED) boolean combinedList(List<Integer> value);
        @ValidJsonSchema(COMBINED) boolean combinedArray(int[] value);
        @ValidJsonSchema(COMBINED) void requireCombined(Object value);
        @ValidJsonSchema(SINGLE) boolean single(List<Integer> value);
        @ValidJsonSchema("{\"minItems\":0}") boolean vacuous(List<Integer> value);
        @ValidJsonSchema("{\"minItems\":0,\"items\":{\"minimum\":0}}") boolean itemsOnly(List<Integer> value);
        @ValidJsonSchema("{\"minItems\":1,\"contains\":{\"type\":\"integer\"},\"minContains\":1,\"maxContains\":4}")
        boolean foldedContains(int[] value);
        @ValidJsonSchema("{\"minItems\":5,\"maxItems\":2}") void contradictory(Object value);
        @ValidJsonSchema("{\"minItems\":1,\"maxItems\":3,\"prefixItems\":[{\"minimum\":5}],\"items\":false}")
        void prefixThenReject(Object value);
    }

    private static final class CountingList extends ArrayList<Integer> {
        int sizeReads;

        CountingList(int length) {
            for (int i = 0; i < length; i++) add(i);
        }

        @Override public int size() {
            sizeReads++;
            return super.size();
        }
    }

    @Test
    void cardinalityIsReadOnceForCombinedAssertions() {
        Checks v = CompiledInstances.create(Checks.class);
        for (int length : new int[]{0, 1, 2, 3, 8, 9, 10, 11, 16, 17}) {
            boolean range = length >= 2 && length <= 16;
            boolean combined = length >= 3 && length <= 8;
            CountingList dynamic = new CountingList(length);
            assertEquals(range, v.range(dynamic));
            assertEquals(1, dynamic.sizeReads);
            CountingList typed = new CountingList(length);
            assertEquals(range, v.rangeList(typed));
            assertEquals(1, typed.sizeReads);
            CountingList sharedDynamic = new CountingList(length);
            assertEquals(combined, v.combined(sharedDynamic));
            assertEquals(1, sharedDynamic.sizeReads);
            CountingList sharedTyped = new CountingList(length);
            assertEquals(combined, v.combinedList(sharedTyped));
            assertEquals(1, sharedTyped.sizeReads);
            assertEquals(range, v.rangeArray(new int[length]));
            assertEquals(combined, v.combinedArray(new int[length]));
        }
        assertTrue(v.rangeSet(Set.of(1, 2)));
        assertFalse(v.rangeSet(Set.of(1)));
        assertTrue(v.range(null));
        assertTrue(v.rangeArray(null));
        assertTrue(v.range("not an array"));
        assertTrue(v.combined(Optional.of(List.of(1, 2, 3))));
        assertTrue(v.combined(Optional.empty()));
        assertTrue(v.foldedContains(new int[]{1, 2}));
        assertFalse(v.foldedContains(new int[]{1, 2, 3, 4, 5}));
    }

    @Test
    void noUnnecessarySizeRead() {
        Checks v = CompiledInstances.create(Checks.class);
        CountingList list = new CountingList(8);
        assertTrue(v.vacuous(list));
        assertTrue(v.itemsOnly(list));
        assertEquals(0, list.sizeReads);
        assertTrue(v.single(list));
        assertEquals(1, list.sizeReads);
    }

    @Test
    void preservesDiagnosticOrderAndPaths() {
        Checks v = CompiledInstances.create(Checks.class);
        for (int length : new int[]{1, 2, 9, 11, 17}) {
            String keyword = length == 1 ? "minItems" : length == 2 ? "minContains"
                    : length == 9 ? "false" : length == 11 ? "maxContains" : "maxItems";
            CountingList list = new CountingList(length);
            ValidationException ex = assertThrows(ValidationException.class, () -> v.requireCombined(list));
            assertEquals(keyword, ex.getResult().getLastError().getKeyword());
            assertEquals(length == 9 ? "/8" : "", ex.getResult().getLastError().getInstancePs().rootedPointerExpr());
            if (length == 9) assertEquals("/items", ex.getResult().getLastError().getKeywordPs().rootedPointerExpr());
            assertEquals(1, list.sizeReads);
        }
        ValidationException min = assertThrows(ValidationException.class, () -> v.contradictory(List.of(1, 2, 3)));
        assertEquals("minItems", min.getResult().getLastError().getKeyword());
        ValidationException max = assertThrows(ValidationException.class, () -> v.contradictory(List.of(1, 2, 3, 4, 5)));
        assertEquals("maxItems", max.getResult().getLastError().getKeyword());
        ValidationException prefix = assertThrows(ValidationException.class, () -> v.prefixThenReject(List.of(1, 2)));
        assertEquals("/prefixItems/0/minimum", prefix.getResult().getLastError().getKeywordPs().rootedPointerExpr());
    }
}
