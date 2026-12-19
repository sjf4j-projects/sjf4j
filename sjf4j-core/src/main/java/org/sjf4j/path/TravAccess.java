package org.sjf4j.path;

import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.IdxConsumer;
import org.sjf4j.util.Optionals;

import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Reusable, query-local read access to a bound container.
 * <p>
 * Call {@link #bind(Object)} before container operations. The inherited
 * {@link #node} and {@link #present} fields describe the last child read,
 * independently of the bound container. The write metadata is not populated.
 * Recursive callers can reuse these read fields, but must use {@link #child()}
 * before binding another container while the parent binding is still needed.
 * Instances are mutable and not thread-safe.
 */
public final class TravAccess extends NodeWalker.Access {
    private Object container;
    private TypeInfo info;
    private TravAccess child;

    /**
     * Binds the underlying container, transparently unwrapping Optional
     * owners, and resets the child-read result.
     * <p>
     * Only {@link JsonType#OBJECT} and {@link JsonType#ARRAY} permit
     * container operations. Other results indicate a non-traversable value
     * and must not be used as a substitute for {@link JsonType#of(Object)}.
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

    /**
     * Returns the lazily allocated child frame. Sequential child traversals
     * reuse this instance; rebinding it does not change the parent binding.
     */
    public TravAccess child() {
        if (child == null) child = new TravAccess();
        return child;
    }

    /** Returns whether the bound array supports indexed access. Requires an ARRAY binding. */
    public boolean isIndexed() {
        return !(container instanceof Set);
    }

    /** Visits members of the bound object. Requires an OBJECT binding. */
    public void forEachObject(BiConsumer<String, Object> consumer) {
        if (info == null || container instanceof JsonObject) {
            NodeWalker.forEachObject(container, consumer);
        } else if (info.externalNode != null) {
            info.externalNode.forEachObject(container, consumer);
        } else if (info.pojoInfo.optionalProperties.length == 0) {
            for (PropertyInfo propertyInfo : info.pojoInfo.gettableProperties) {
                consumer.accept(propertyInfo.name, propertyInfo.invokeGetter(container));
            }
        } else {
            for (PropertyInfo propertyInfo : info.pojoInfo.gettableProperties) {
                Object value = propertyInfo.invokeGetter(container);
                if (propertyInfo.isPresent(value)) consumer.accept(propertyInfo.name, value);
            }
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

    /**
     * Reads a member into {@link #node} and {@link #present}, preserving
     * stored wrappers and distinguishing present-null from missing.
     * Requires an OBJECT binding.
     */
    public void accessInObject(String key) {
        TypeInfo ti = info;
        if (ti == null || (ti.externalNode == null && ti.pojoInfo == null)) {
            NodeWalker.accessForGetInObject(container, key, this);
            return;
        }
        ExternalNode<Object, Object> external = ti.externalNode;
        if (external != null) {
            Object child = external.getInObject(container, key);
            node = child;
            present = child != null || external.containsInObject(container, key);
        } else {
            node = null;
            present = false;
            PropertyInfo property = ti.pojoInfo.getPropertyNoAlias(key);
            if (property != null && property.gettable) {
                node = property.invokeGetter(container);
                present = property.isPresent(node);
            } else if (ti.pojoInfo.isJojo) {
                JsonObject jo = (JsonObject) container;
                node = jo.getNode(key);
                present = node != null || jo.containsKey(key);
            }
        }
    }

    /**
     * Reads an element into {@link #node} and {@link #present}.
     * Requires an ARRAY binding that supports indexed access; negative
     * indexes are normalized and out-of-range indexes are absent.
     */
    public void accessInArray(int idx) {
        ExternalNode<Object, Object> external = info == null ? null : info.externalNode;
        if (external == null) {
            NodeWalker.accessForGetInArray(container, idx, this);
            return;
        }
        Object child = external.getInArray(container, idx);
        node = child;
        if (child != null) {
            present = true;
        } else {
            int size = external.sizeInArray(container);
            present = idx >= -size && idx < size;
        }
    }

    /** Returns the bound array's size. Requires an ARRAY binding. */
    public int sizeInArray() {
        return info != null && info.externalNode != null
                ? info.externalNode.sizeInArray(container) : NodeWalker.sizeInArray(container);
    }

    /**
     * Reads an element without changing the read-result fields.
     * Requires an ARRAY binding that supports indexed access.
     */
    public Object getInArray(int idx) {
        return info != null && info.externalNode != null
                ? info.externalNode.getInArray(container, idx) : NodeWalker.getInArray(container, idx);
    }
}
