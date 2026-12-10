package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.Nodes;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorUniqueItemsTest {
    static final String UNIQUE = "{\"uniqueItems\":true}";

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(UNIQUE) boolean ints(int[] value);
        @ValidJsonSchema(UNIQUE) boolean longs(long[] value);
        @ValidJsonSchema(UNIQUE) boolean bytes(byte[] value);
        @ValidJsonSchema(UNIQUE) boolean shorts(short[] value);
        @ValidJsonSchema(UNIQUE) boolean chars(char[] value);
        @ValidJsonSchema(UNIQUE) boolean booleans(boolean[] value);
        @ValidJsonSchema(UNIQUE) boolean doubles(double[] value);
        @ValidJsonSchema(UNIQUE) boolean floats(float[] value);
        @ValidJsonSchema(UNIQUE) boolean dynamic(Object value);
        @ValidJsonSchema(UNIQUE) void requireInts(int[] value);
    }

    @Test
    void nativeArraysAgreeWithJsonEquality() {
        Checks v = CompiledInstances.create(Checks.class);
        assertTrue(v.ints(null));
        assertTrue(v.ints(new int[]{}));
        assertTrue(v.ints(new int[]{0}));
        assertFalse(v.ints(new int[]{0, 0}));
        assertTrue(v.ints(new int[]{Integer.MIN_VALUE, 0, Integer.MAX_VALUE}));
        assertFalse(v.longs(new long[]{Long.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE}));
        assertTrue(v.booleans(new boolean[]{false, true}));
        assertTrue(v.booleans(new boolean[]{}));
        assertFalse(v.booleans(new boolean[]{true, true}));
        assertFalse(v.booleans(new boolean[]{true, false, true}));

        // Force the hash-table path, including collisions and the zero sentinel.
        int[] ints = {0, Integer.MIN_VALUE, Integer.MAX_VALUE, 32, 64, 96, 128, 160, 192};
        assertTrue(v.ints(ints));
        int[] copy = ints.clone();
        copy[8] = 0;
        assertFalse(v.ints(copy));
        assertArrayEquals(new int[]{0, Integer.MIN_VALUE, Integer.MAX_VALUE, 32, 64, 96, 128, 160, 192}, ints);
        long[] longs = {0, 1, 1L << 32, 2, 2L << 32, -1, Long.MIN_VALUE, Long.MAX_VALUE, 3};
        assertTrue(v.longs(longs));
        longs[8] = 1L << 32;
        assertFalse(v.longs(longs));

        assertTrue(v.bytes(new byte[]{0, -128, 127, 1, 2, 3, 4, 5, 6}));
        assertFalse(v.bytes(new byte[]{0, -128, 127, 1, 2, 3, 4, 5, 0}));
        assertTrue(v.shorts(new short[]{0, -32768, 32767, 1, 2, 3, 4, 5, 6}));
        assertFalse(v.shorts(new short[]{0, -32768, 32767, 1, 2, 3, 4, 5, -32768}));
        assertTrue(v.chars(new char[]{0, 65535, 1, 2, 3, 4, 5, 6, 7}));
        assertFalse(v.chars(new char[]{0, 65535, 1, 2, 3, 4, 5, 6, 0}));
    }

    @Test
    void randomizedNativeArraysMatchGenericImplementation() {
        Checks v = CompiledInstances.create(Checks.class);
        Random random = new Random(9535);
        for (int size : new int[]{0, 1, 2, 7, 8, 9, 16, 65, 1024}) {
            for (int trial = 0; trial < 20; trial++) {
                int[] ints = new int[size];
                long[] longs = new long[size];
                for (int i = 0; i < size; i++) {
                    ints[i] = trial % 2 == 0 ? random.nextInt() : random.nextInt(17) - 8;
                    longs[i] = trial % 2 == 0 ? random.nextLong() : random.nextInt(17) - 8;
                }
                assertEquals(!Nodes.hasDuplicateInArray(ints), v.ints(ints));
                assertEquals(!Nodes.hasDuplicateInArray(longs), v.longs(longs));
            }
        }
    }

    @Test
    void genericEqualityAndDiagnosticRemainUnchanged() {
        Checks v = CompiledInstances.create(Checks.class);
        assertFalse(v.doubles(new double[]{-0.0, 0.0}));
        assertFalse(v.floats(new float[]{-0.0f, 0.0f}));
        assertFalse(v.dynamic(Arrays.asList(1, 1.0)));
        assertFalse(v.dynamic(Arrays.asList(Optional.empty(), null)));
        assertFalse(v.dynamic(List.of(List.of(1), List.of(1L))));
        List<Object> nested = new ArrayList<>();
        nested.add(new int[]{1, 2});
        nested.add(List.of(1L, 2.0));
        assertFalse(v.dynamic(nested));
        ValidationException ex = assertThrows(ValidationException.class, () -> v.requireInts(new int[]{1, 1}));
        assertEquals("uniqueItems", ex.getResult().getLastError().getKeyword());
        assertEquals("", ex.getResult().getLastError().getInstancePs().rootedPointerExpr());
        assertEquals("/uniqueItems", ex.getResult().getLastError().getKeywordPs().rootedPointerExpr());
    }
}
