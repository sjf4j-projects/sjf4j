package org.sjf4j.meta;

import org.sjf4j.NodeKind;
import org.sjf4j.exception.BindingException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.value.ValueSet;

/**
 * Cached classification and metadata for a Java type.
 *
 * <p>Value codecs may have a default and named variants. At most one of the
 * polymorphic, container, and object-binding metadata fields is populated.
 * Native Optional wrappers carry only their fixed representation kind;
 * all other metadata fields are null. Registered-node dispatch can therefore
 * check codecs, external nodes and POJOs before Optional wrappers.</p>
 */
public final class TypeInfo {
    public final Class<?> clazz;
    /** Fixed wrapper kind for a native Optional class; null for all other types. */
    public final NodeKind optionalKind;
    public final ValueSet valueSet;
    public final OneOfInfo oneOfInfo;
    public final ContainerInfo containerInfo;
    public final PojoInfo pojoInfo;
    public final ExternalNode<Object, Object> externalNode;

    /** Shared marker for classes without metadata, not for native Optional wrappers. */
    public static final TypeInfo NONE = new TypeInfo(Object.class,
            null, null, null, null, null);

    /**
     * Creates type metadata for the supplied classification, including an
     * external node classifier when applicable.
     */
    public TypeInfo(Class<?> clazz, ValueSet valueSet,
                    OneOfInfo oneOfInfo, ContainerInfo containerInfo, PojoInfo pojoInfo,
                    ExternalNode<?, ?> externalNode) {
        this(clazz, valueSet, oneOfInfo, containerInfo, pojoInfo, externalNode, null);
    }

    /** Fixed metadata for a native Optional wrapper. */
    TypeInfo(Class<?> clazz, NodeKind optionalKind) {
        this(clazz, null, null, null, null, null, optionalKind);
    }

    @SuppressWarnings("unchecked")
    private TypeInfo(Class<?> clazz, ValueSet valueSet,
                     OneOfInfo oneOfInfo, ContainerInfo containerInfo, PojoInfo pojoInfo,
                     ExternalNode<?, ?> externalNode, NodeKind optionalKind) {
        this.clazz = clazz;
        this.optionalKind = optionalKind;
        this.valueSet = valueSet;
        this.oneOfInfo = oneOfInfo;
        this.containerInfo = containerInfo;
        this.pojoInfo = pojoInfo;
        this.externalNode = (ExternalNode<Object, Object>) externalNode;
    }

    /** Returns whether this is the shared marker for a type without metadata. */
    public boolean isNone() {
        return this == NONE;
    }

    /** Classifies a managed node using its already resolved runtime metadata. */
    public NodeKind nodeKind(Object node) {
        if (valueSet != null) {
            NodeKind kind = valueSet.defaultInfo.kind;
            if (kind == NodeKind.UNKNOWN) {
                throw new IllegalStateException("unsupported ValueCodec raw JSON type");
            }
            return kind;
        }
        if (oneOfInfo != null) return NodeKind.UNKNOWN;
        if (externalNode != null) return externalNode.nodeKind(node);
        if (pojoInfo != null) return NodeKind.OBJECT_POJO;
        return optionalKind != null ? optionalKind : NodeKind.UNKNOWN;
    }

    /** Returns the default or named codec for this value type. */
    public ValueInfo getValueInfo(String valueFormat) {
        return valueSet == null ? null : valueSet.findFormat(valueFormat);
    }

    /** Returns the requested codec or fails with the type and format. */
    public ValueInfo requireValueInfo(String valueFormat) {
        if (valueSet == null) {
            throw new BindingException("no ValueCodec registered for type '" + clazz.getName() + "'");
        }
        return valueSet.requireFormat(valueFormat);
    }

}
