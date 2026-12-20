package org.sjf4j.processor.access;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.ExternalNodeMetadata;
import org.sjf4j.processor.property.Property;
import org.sjf4j.processor.property.PropertyAccess;
import org.sjf4j.processor.property.PropertyResolver;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.util.Asserts;

import javax.lang.model.type.TypeMirror;

/**
 * Resolves compile-time structural access for OBNT node types.
 */
public final class NodeAccessResolver {

    private final CompilationContext context;
    private final TypeSystem types;
    private final PropertyResolver properties;

    public NodeAccessResolver(CompilationContext context) {
        this.context = Asserts.notNull(context, "context");
        this.types = context.types;
        this.properties = context.properties;
    }

    /** Returns the structural owner type for a transparent read. */
    public TypeMirror readOwnerType(TypeMirror owner) {
        return types.nodeKind(owner).isOptional() ? types.unwrapOptionalType(owner) : owner;
    }

    /**
     * Selects a representation that can be created and assigned through both
     * sides of an intermediate access. A concrete writable Optional may refine
     * a wildcard read type, but the physical wrapper cannot change.
     */
    public TypeMirror ensureCreationType(NodeAccess access) {
        TypeMirror read = access.readType();
        TypeMirror write = access.writeType();
        if (read == null || write == null) return null;
        boolean wrapped = types.nodeKind(read).isOptional();
        if (wrapped != types.nodeKind(write).isOptional() && !types.isObject(write)) return null;
        boolean readAssignable = types.isAssignableBoxedGeneric(read, write);
        boolean writeAssignable = types.isAssignableBoxedGeneric(write, read);
        if (readAssignable && (!wrapped || types.isFullyConcrete(types.optionalConstructionType(read)))) {
            return read;
        }
        if (writeAssignable && (!wrapped || types.isFullyConcrete(types.optionalConstructionType(write)))) {
            return write;
        }
        // Preserve the compatible declaration for the creator's precise diagnostic.
        return readAssignable ? read : writeAssignable ? write : null;
    }

    /**
     * Resolves a statically known object member name.
     *
     * <p>For JOJO types, declared Java properties take precedence over the
     * dynamic JsonObject namespace. A declared read-only or write-only property
     * therefore remains read-only or write-only instead of falling back to a
     * dynamic key.</p>
     */
    public NodeAccess resolveName(TypeMirror owner, String name) {
        if (owner == null || name == null) return null;

        owner = types.concrete(owner);
        CompiledNodeKind kind = types.nodeKind(owner);

        switch (kind) {
            case OBJECT_POJO:
                return property(owner, name);

            case OBJECT_JOJO: {
                Property property = properties.resolve(owner, name);

                return property != null
                        ? property(owner, property)
                        : jsonObject(owner);
            }

            case OBJECT_MAP:
                return map(owner);

            case OBJECT_JSON_OBJECT:
                return jsonObject(owner);

            case COMPILE_TIME_UNKNOWN:
                return resolveUnknownShape(owner);

            default:
                return null;
        }
    }

    /**
     * Resolves an object key whose value is known only at runtime.
     *
     * <p>POJO properties cannot be resolved dynamically. JOJO is supported
     * because its JsonObject namespace remains dynamic.</p>
     */
    public NodeAccess resolveDynamicName(TypeMirror owner) {
        if (owner == null) return null;

        owner = types.concrete(owner);
        CompiledNodeKind kind = types.nodeKind(owner);

        switch (kind) {
            case OBJECT_JOJO:
            case OBJECT_JSON_OBJECT:
                return jsonObject(owner);

            case OBJECT_MAP:
                return map(owner);

            case COMPILE_TIME_UNKNOWN:
                return resolveUnknownShape(owner);

            default:
                return null;
        }
    }

    /**
     * Resolves indexed array access.
     *
     * <p>Set deliberately has no indexed access.</p>
     */
    public NodeAccess resolveIndex(TypeMirror owner) {
        if (owner == null) return null;

        owner = types.concrete(owner);
        CompiledNodeKind kind = types.nodeKind(owner);

        switch (kind) {
            case ARRAY_ARRAY:
                return element(owner, NodeAccess.Kind.ARRAY);

            case ARRAY_LIST:
                return element(owner, NodeAccess.Kind.LIST);

            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return element(owner, NodeAccess.Kind.JSON_ARRAY);

            case COMPILE_TIME_UNKNOWN:
                return resolveUnknownShape(owner);

            default:
                return null;
        }
    }

    /**
     * Resolves append access.
     *
     * <p>Java arrays and Set deliberately do not support append.</p>
     */
    public NodeAccess resolveAppend(TypeMirror owner) {
        if (owner == null) return null;

        owner = types.concrete(owner);
        CompiledNodeKind kind = types.nodeKind(owner);

        switch (kind) {
            case ARRAY_LIST:
                return element(owner, NodeAccess.Kind.LIST);

            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return element(owner, NodeAccess.Kind.JSON_ARRAY);

            case COMPILE_TIME_UNKNOWN:
                return resolveUnknownShape(owner);

            default:
                return null;
        }
    }

    /*
     * --------------------------------------------------------------
     * Property
     * --------------------------------------------------------------
     */

    private NodeAccess property(TypeMirror owner, String name) {
        Property property = properties.resolve(owner, name);

        return property == null
                ? null
                : property(owner, property);
    }

    private NodeAccess property(TypeMirror owner, Property property) {
        PropertyAccess read = property.read();
        PropertyAccess write = property.write();

        return new NodeAccess(
                NodeAccess.Kind.PROPERTY,
                owner,
                property.gettable() ? read.type() : null,
                property.settable() ? write.type() : null,
                property, null);
    }

    /*
     * --------------------------------------------------------------
     * Map
     * --------------------------------------------------------------
     */

    private NodeAccess map(TypeMirror owner) {
        return new NodeAccess(
                NodeAccess.Kind.MAP,
                owner,
                types.mapReadValueType(owner),
                types.mapWriteValueType(owner),
                null, null);
    }

    /*
     * --------------------------------------------------------------
     * JsonObject / JOJO
     * --------------------------------------------------------------
     */

    private NodeAccess jsonObject(TypeMirror owner) {
        TypeMirror valueType = types.objectType();

        return new NodeAccess(
                NodeAccess.Kind.JSON_OBJECT,
                owner,
                valueType,
                valueType,
                null, null);
    }

    /*
     * --------------------------------------------------------------
     * Array Elements
     * --------------------------------------------------------------
     */

    private NodeAccess element(TypeMirror owner, NodeAccess.Kind kind) {
        return new NodeAccess(kind, owner, types.readElementType(owner),
                types.writeElementType(owner), null, null);
    }

    /*
     * --------------------------------------------------------------
     * External / Dynamic Access
     * --------------------------------------------------------------
     */

    private NodeAccess resolveUnknownShape(TypeMirror owner) {
        ExternalNodeMetadata adapter = context.metadata.externalNode(owner);
        return adapter == null ? dynamic(owner) : external(owner, adapter);
    }

    private NodeAccess external(TypeMirror owner, ExternalNodeMetadata adapter) {
        return new NodeAccess(NodeAccess.Kind.EXTERNAL, owner, adapter.childType, adapter.childType,
                null, adapter.reference());
    }

    private NodeAccess dynamic(TypeMirror owner) {
        TypeMirror valueType = types.objectType();

        return new NodeAccess(
                NodeAccess.Kind.DYNAMIC,
                owner,
                valueType,
                valueType,
                null, null);
    }

}
