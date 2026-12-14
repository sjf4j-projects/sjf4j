package org.sjf4j.patch;

/**
 * Diff strategy controlling array element matching. {@link #MYERS} is the default
 * used by {@link Patches#diff(Object, Object)}.
 */
public enum DiffStrategy {
    /** Compare corresponding indexes, then append or remove the tail. */
    INDEXED,
    /** Align equal elements using a bounded Myers edit search. */
    MYERS
}
