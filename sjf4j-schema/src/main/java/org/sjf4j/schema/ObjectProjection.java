package org.sjf4j.schema;

import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.PojoInfo;

import java.util.BitSet;

/**
 * Presence projection for declared Java object members. Dynamic members are
 * never projected. Indices remain those of the original POJO metadata so
 * evaluated-property tracking can share the same coordinate system.
 *
 * A projection belongs to one instance location and must be shared by all
 * applicator branches at that location.
 */
final class ObjectProjection {
    private final BitSet missing;

    private ObjectProjection(BitSet missing) {
        this.missing = missing;
    }

    static ObjectProjection of(SchemaPlan scope, String[] path, Object node, PojoInfo pojo) {
        SchemaNullability.Projection metadata = scope.nullabilityProjection;
        if (metadata == null && path == null) return null;
        BitSet missing = null;
        int index = 0;
        for (PropertyInfo property : pojo.gettableProperties) {
            if (property.invokeGetter(node) == null
                    && !isNullable(scope, path, metadata, property.name)) {
                if (missing == null) missing = new BitSet();
                missing.set(index);
            }
            index++;
        }
        return missing == null ? null : new ObjectProjection(missing);
    }

    private static boolean isNullable(SchemaPlan scope, String[] path, SchemaNullability.Projection metadata, String name) {
        if (path != null) {
            String[] member = java.util.Arrays.copyOf(path, path.length + 1);
            member[path.length] = name;
            return SchemaNullability.isPathNullable(scope, member);
        }
        Boolean known = metadata.names.get(name);
        return known != null ? known : !metadata.open || SchemaNullability.isPropertyNullable(scope, name);
    }

    boolean contains(int index) {
        return !missing.get(index);
    }

    int size(int originalSize) {
        return originalSize - missing.cardinality();
    }
}
