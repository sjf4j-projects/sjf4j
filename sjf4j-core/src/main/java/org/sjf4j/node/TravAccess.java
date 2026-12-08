package org.sjf4j.node;

import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.Optionals;

import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Query-local access to a bound container. Inherited node/present fields
 * describe the last child read, not the container. Recursive callers use
 * {@link #child()} to preserve the parent binding.
 */
public final class TravAccess extends NodeWalker.Access {
    private Object container;
    private TypeInfo info;
    private TravAccess child;

    /**
     * Binds the underlying container and resolves its metadata once.
     * Only OBJECT and ARRAY results permit container operations; other
     * results do not describe a scalar's full logical classification.
     */
    public JsonType bind(Object node) {
        this.node = null;
        present = false;
        container = null;
        info = null;
        while (node != null) {
            NodeKind kind = NodeKind.plainOf(node.getClass());
            if (kind != NodeKind.UNKNOWN) {
                if (kind == NodeKind.OBJECT_JOJO) {
                    info = TypeRegistry.registerTypeInfo(node.getClass());
                }
                container = node;
                return kind.jsonType();
            }
            TypeInfo ti = TypeRegistry.registerTypeInfo(node.getClass());
            if (ti.valueSet != null || ti.oneOfInfo != null) return JsonType.UNKNOWN;
            if (ti.externalNode != null) {
                container = node;
                info = ti;
                return ti.externalNode.nodeKind(node).jsonType();
            }
            if (ti.pojoInfo != null) {
                container = node;
                info = ti;
                return JsonType.OBJECT;
            }
            if (ti.optionalKind == NodeKind.OPTIONAL) {
                node = Optionals.unwrapAll(node);
                continue;
            }
            return JsonType.UNKNOWN;
        }
        return JsonType.NULL;
    }

    /** Returns a lazily allocated frame reused by sequential child traversals. */
    public TravAccess child() {
        if (child == null) child = new TravAccess();
        return child;
    }

    /** Returns whether the bound array uses an unordered Java Set. */
    public boolean isSet() {
        return container instanceof Set;
    }

    /** Visits members of the bound object. Requires an OBJECT binding. */
    public void forEachObject(BiConsumer<String, Object> consumer) {
        if (info == null || container instanceof JsonObject) {
            NodeWalker.forEachObject(container, consumer);
        } else if (info.externalNode != null) {
            info.externalNode.forEachObject(container, consumer);
        } else {
            NodeWalker._forEachPojo(container, info.pojoInfo, consumer);
        }
    }

    /** Visits elements of the bound array. Requires an ARRAY binding. */
    public void forEachArray(IdxConsumer<Object> consumer) {
        if (info == null || info.externalNode == null) {
            NodeWalker.forEachArray(container, consumer);
        } else {
            info.externalNode.forEachArray(container, consumer);
        }
    }

    /** Reads a member and its presence. Requires an OBJECT binding. */
    public void accessInObject(String key) {
        if (info == null || (info.externalNode == null && info.pojoInfo == null)) {
            NodeWalker.getAccessInObject(container, key, this);
            return;
        }
        node = null;
        present = false;
        if (info.externalNode != null) {
            info.externalNode.getAccessInObject(container, key, this);
        } else {
            NodeWalker._accessPojo(container, key, this, info.pojoInfo);
        }
    }

    /** Reads an element and its presence. Requires an ARRAY binding. */
    public void accessInArray(int idx) {
        if (info == null || info.externalNode == null) {
            NodeWalker.getAccessInArray(container, idx, this);
            return;
        }
        node = null;
        present = false;
        info.externalNode.getAccessInArray(container, idx, this);
    }

    /** Returns the bound array's size. Requires an ARRAY binding. */
    public int sizeInArray() {
        return info != null && info.externalNode != null
                ? info.externalNode.sizeInArray(container) : NodeWalker.sizeInArray(container);
    }

    /** Reads an element without presence metadata. Requires an ARRAY binding. */
    public Object getInArray(int idx) {
        return info != null && info.externalNode != null
                ? info.externalNode.getInArray(container, idx) : NodeWalker.getInArray(container, idx);
    }
}
