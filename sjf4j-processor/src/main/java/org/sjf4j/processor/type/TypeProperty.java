package org.sjf4j.processor.type;

import org.sjf4j.processor.property.PropertyAccess;
import org.sjf4j.util.Asserts;

/**
 * One compiled POJO property for a read or write binding.
 */
public final class TypeProperty {

    private final String name;
    private final String[] aliases;
    private final PropertyAccess access;
    private final String constantString;
    private final TypePlan value;
    private final int creatorIndex;
    private final int creatorCount;
    private final int pendingIndex;

    TypeProperty(String name, String[] aliases, PropertyAccess access, TypePlan value) {
        this.name = Asserts.notNull(name, "name");
        this.aliases = Asserts.notNull(aliases, "aliases");
        this.access = Asserts.notNull(access, "access");
        this.constantString = null;
        this.value = Asserts.notNull(value, "value");
        this.creatorIndex = -1;
        this.creatorCount = 0;
        this.pendingIndex = -1;
    }

    TypeProperty(String name, String[] aliases, TypePlan value,
                    int creatorIndex, int creatorCount) {
        this.name = Asserts.notNull(name, "name");
        this.aliases = Asserts.notNull(aliases, "aliases");
        this.access = null;
        this.constantString = null;
        this.value = Asserts.notNull(value, "value");
        this.creatorIndex = creatorIndex;
        this.creatorCount = creatorCount;
        this.pendingIndex = -1;
    }

    /** A settable property that must wait until the creator returns. */
    TypeProperty(String name, String[] aliases, PropertyAccess access,
                    TypePlan value, int pendingIndex) {
        this.name = Asserts.notNull(name, "name");
        this.aliases = Asserts.notNull(aliases, "aliases");
        this.access = Asserts.notNull(access, "access");
        this.constantString = null;
        this.value = Asserts.notNull(value, "value");
        this.creatorIndex = -1;
        this.creatorCount = 0;
        this.pendingIndex = pendingIndex;
    }

    /** Inaccessible compile-time String constant on a mapped OneOf subtype. */
    TypeProperty(String name, String constantString, TypePlan value) {
        this.name = Asserts.notNull(name, "name");
        this.aliases = new String[0];
        this.access = null;
        this.constantString = Asserts.notNull(constantString, "constantString");
        this.value = Asserts.notNull(value, "value");
        this.creatorIndex = -1;
        this.creatorCount = 0;
        this.pendingIndex = -1;
    }

    public String constantString() {
        return constantString;
    }

    public int pendingIndex() {
        return pendingIndex;
    }

    public String name() {
        return name;
    }

    public String[] aliases() {
        return aliases;
    }

    public int creatorIndex() {
        return creatorIndex;
    }

    public int creatorCount() {
        return creatorCount;
    }

    public PropertyAccess access() {
        return access;
    }

    public TypePlan value() {
        return value;
    }
}
