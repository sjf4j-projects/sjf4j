package org.sjf4j.processor.type;

import org.sjf4j.JsonArray;
import org.sjf4j.binding.WireValue;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.processor.annotation.NodeAnnotations;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.util.Asserts;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Shared compile-time Java type system for SJF4J processors.
 */
public final class TypeSystem {

    private static final String JACKSON2_NODE = "com.fasterxml.jackson.databind.JsonNode";
    private static final String JACKSON3_NODE = "tools.jackson.databind.JsonNode";
    private static final String GSON_NODE = "com.google.gson.JsonElement";
    private static final String JSONP_NODE = "jakarta.json.JsonValue";

    private final Types typeUtils;
    private final Elements elements;

    private final TypeMirror objectType;
    private final TypeMirror stringType;
    private final TypeMirror characterType;
    private final TypeMirror booleanType;
    private final TypeMirror numberType;
    private final TypeMirror enumType;
    private final TypeMirror voidType;

    private final TypeMirror optionalType;
    private final TypeMirror optionalIntType;
    private final TypeMirror optionalLongType;
    private final TypeMirror optionalDoubleType;

    private final TypeMirror mapType;
    private final TypeMirror listType;
    private final TypeMirror setType;

    private final TypeMirror jsonObjectType;
    private final TypeMirror jsonArrayType;
    
    private final TypeMirror wireValueType;

    private final TypeMirror jackson2NodeType;
    private final TypeMirror jackson3NodeType;
    private final TypeMirror gsonNodeType;
    private final TypeMirror jsonpNodeType;
    
    private final CompiledMetadata metadata;

    public TypeSystem(Types typeUtils, Elements elements, CompiledMetadata metadata) {
        this.metadata = Asserts.notNull(metadata, "metadata");

        this.typeUtils = Asserts.notNull(typeUtils, "typeUtils");
        this.elements = Asserts.notNull(elements, "elements");
        this.objectType = requiredType(Object.class.getName());
        this.stringType = requiredType(String.class.getName());
        this.characterType = requiredType(Character.class.getName());
        this.booleanType = requiredType(Boolean.class.getName());
        this.numberType = requiredType(Number.class.getName());
        this.enumType = requiredType(Enum.class.getName());
        this.voidType = requiredType(Void.class.getName());
        this.optionalType = requiredType(Optional.class.getName());
        this.optionalIntType = requiredType(OptionalInt.class.getName());
        this.optionalLongType = requiredType(OptionalLong.class.getName());
        this.optionalDoubleType = requiredType(OptionalDouble.class.getName());
        this.mapType = requiredType(Map.class.getName());
        this.listType = requiredType(List.class.getName());
        this.setType = requiredType(Set.class.getName());
        this.jsonObjectType = requiredType(JsonObject.class.getName());
        this.jsonArrayType = requiredType(JsonArray.class.getName());
        
        this.wireValueType = requiredType(WireValue.class.getName());

        this.jackson3NodeType = optionalType(JACKSON3_NODE);
        this.jackson2NodeType = optionalType(JACKSON2_NODE);
        this.gsonNodeType = optionalType(GSON_NODE);
        this.jsonpNodeType = optionalType(JSONP_NODE);
    }

    /*
     * --------------------------------------------------------------
     * Node Kind
     * --------------------------------------------------------------
     */

    /**
     * Resolves the OBNT kind in this compiled interface, including local extensions.
     *
     * <p>{@link Object} and supported external JSON representation root types are
     * classified as {@link CompiledNodeKind#COMPILE_TIME_UNKNOWN}: they may hold any
     * OBNT node at runtime, but their concrete node kind is not known statically.
     * OneOf declarations also have an unknown concrete representation.
     * {@link CompiledNodeKind#UNKNOWN} is reserved for types that cannot be classified
     * by the compile-time type system.</p>
     */
    public CompiledNodeKind nodeKind(TypeMirror type) {
        CompiledNodeKind nativeKind = nativeKind(type);
        if (nativeKind != CompiledNodeKind.UNKNOWN) return nativeKind;
        type = concrete(type);
        TypeElement element = typeElement(type);
        if (element == null) return CompiledNodeKind.UNKNOWN;
        if (isObject(type) || isExternalNode(type)) return CompiledNodeKind.COMPILE_TIME_UNKNOWN;

        TypeMirror raw = metadata.codecRawType(type, null);
        if (raw != null) return codecKind(raw);
        if (element.getAnnotation(NodeValue.class) != null || metadata.hasFieldCodec(type)) {
            return CompiledNodeKind.UNKNOWN;
        }
        if (NodeAnnotations.oneOf(type) != null) return CompiledNodeKind.COMPILE_TIME_UNKNOWN;
        return CompiledNodeKind.OBJECT_POJO;
    }

    /** Classifies native representations without consulting extension metadata. */
    private CompiledNodeKind nativeKind(TypeMirror type) {
        if (type == null) return CompiledNodeKind.UNKNOWN;

        type = concrete(type);
        TypeKind kind = type.getKind();

        if (kind == TypeKind.NULL) return CompiledNodeKind.VALUE_NULL;

        if (kind == TypeKind.ARRAY) return CompiledNodeKind.ARRAY_ARRAY;

        if (kind.isPrimitive()) {
            if (kind == TypeKind.BOOLEAN) return CompiledNodeKind.VALUE_BOOLEAN;
            if (kind == TypeKind.CHAR) return CompiledNodeKind.VALUE_STRING_CHARACTER;
            if (kind == TypeKind.VOID) return CompiledNodeKind.UNKNOWN;
            return CompiledNodeKind.VALUE_NUMBER;
        }

        TypeElement element = typeElement(type);
        if (element == null) return CompiledNodeKind.UNKNOWN;

        // Java values

        if (isSameErasure(type, stringType)) return CompiledNodeKind.VALUE_STRING;
        if (isSameErasure(type, characterType)) return CompiledNodeKind.VALUE_STRING_CHARACTER;
        if (isAssignableErasure(type, enumType)) return CompiledNodeKind.VALUE_STRING_ENUM;
        if (isSameErasure(type, booleanType)) return CompiledNodeKind.VALUE_BOOLEAN;
        if (isAssignableErasure(type, numberType)) return CompiledNodeKind.VALUE_NUMBER;
        if (isSameErasure(type, voidType)) return CompiledNodeKind.VALUE_NULL;

        if (isSameErasure(type, optionalType)) return CompiledNodeKind.OPTIONAL;
        if (isSameErasure(type, optionalIntType)) return CompiledNodeKind.OPTIONAL_INT;
        if (isSameErasure(type, optionalLongType)) return CompiledNodeKind.OPTIONAL_LONG;
        if (isSameErasure(type, optionalDoubleType)) return CompiledNodeKind.OPTIONAL_DOUBLE;

        // Match Runtime native classification precedence for overlapping container types.

        if (isAssignableErasure(type, mapType)) return CompiledNodeKind.OBJECT_MAP;
        if (isAssignableErasure(type, listType)) return CompiledNodeKind.ARRAY_LIST;
        if (isSameErasure(type, jsonObjectType)) return CompiledNodeKind.OBJECT_JSON_OBJECT;
        if (isAssignableErasure(type, jsonObjectType)) return CompiledNodeKind.OBJECT_JOJO;

        if (isSameErasure(type, jsonArrayType)) return CompiledNodeKind.ARRAY_JSON_ARRAY;
        if (isAssignableErasure(type, jsonArrayType)) return CompiledNodeKind.ARRAY_JAJO;

        if (isAssignableErasure(type, setType)) return CompiledNodeKind.ARRAY_SET;

        // Encoded JSON values are not OBNT nodes or POJOs.
        if (isSameErasure(type, wireValueType)) return CompiledNodeKind.WIRE_VALUE;

        return CompiledNodeKind.UNKNOWN;
    }

    public JsonType jsonType(TypeMirror type) {
        return nodeKind(type).jsonType();
    }

    /*
     * --------------------------------------------------------------
     * Assignability
     * --------------------------------------------------------------
     */

    public boolean isAssignable(TypeMirror from, TypeMirror to) {
        return from != null && to != null && typeUtils.isAssignable(from, to);
    }

    public boolean isAssignableErasure(TypeMirror from, TypeMirror to) {
        return from != null && to != null && typeUtils.isAssignable(
                typeUtils.erasure(from), typeUtils.erasure(to));
    }

    public boolean isSameErasure(TypeMirror first, TypeMirror second) {
        return first != null && second != null && typeUtils.isSameType(
                typeUtils.erasure(first), typeUtils.erasure(second));
    }

    public boolean isAssignableBoxed(TypeMirror from, TypeMirror to) {
        return from != null && to != null && typeUtils.isAssignable(
                typeUtils.erasure(boxed(from)), typeUtils.erasure(boxed(to)));
    }

    public boolean isAssignableBoxedGeneric(TypeMirror from, TypeMirror to) {
        return from != null && to != null && typeUtils.isAssignable(boxed(from), boxed(to));
    }

    /*
     * --------------------------------------------------------------
     * Type Checks
     * --------------------------------------------------------------
     */

    /** Identifies the public parser-based streaming validation input contract. */
    public boolean isStreamingParser(TypeMirror type) {
        return isSameErasure(type, requiredType("org.sjf4j.binding.StreamingParser"));
    }

    /** Reader and InputStream parameters imply serialized input, including subtypes. */
    public boolean isStreamInput(TypeMirror type) {
        return typeUtils.isAssignable(type, requiredType(java.io.InputStream.class.getName()))
                || typeUtils.isAssignable(type, requiredType(java.io.Reader.class.getName()));
    }

    public boolean isDocumentInput(TypeMirror type) {
        return isSameErasure(type, stringType)
                || (type.getKind() == TypeKind.ARRAY && ((ArrayType) type).getComponentType().getKind() == TypeKind.BYTE)
                || isStreamInput(type);
    }

    public boolean isObject(TypeMirror type) {
        return isSameErasure(type, objectType);
    }

    public boolean isBoolean(TypeMirror type) {
        type = concrete(type);
        return type != null &&
                (type.getKind() == TypeKind.BOOLEAN || isSameErasure(type, booleanType));
    }

    public boolean isCompileTimeUnknown(TypeMirror type) {
        return nodeKind(type) == CompiledNodeKind.COMPILE_TIME_UNKNOWN;
    }

    /**
     * Whether a declared OneOf supplies the construction/dispatch strategy.
     * JOJO and JAJO retain their native node representation, but their subclass
     * metadata can define OneOf, just as Runtime TypeRegistry allows.
     */
    public boolean isOneOfType(TypeMirror type) {
        type = concrete(type);
        TypeElement element = typeElement(type);
        if (element == null || NodeAnnotations.oneOf(type) == null) return false;
        CompiledNodeKind kind = nodeKind(type);
        return (kind == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                || kind == CompiledNodeKind.OBJECT_JOJO || kind == CompiledNodeKind.ARRAY_JAJO)
                && !isExternalNode(type);
    }

    /**
     * Returns whether the type belongs to a supported external JSON representation.
     *
     * <p>This answers representation capability, not shape. For example, a
     * JsonNode may have any shape even though its precise CompiledNodeKind is unknown.</p>
     */
    public boolean isExternalNode(TypeMirror type) {
        if (!canUseExternalNode(type)) return false;
        if (isAssignableErasure(type, jackson3NodeType)
                || isAssignableErasure(type, jackson2NodeType)
                || isAssignableErasure(type, gsonNodeType)
                || isAssignableErasure(type, jsonpNodeType)) return true;
        return metadata.externalNode(type) != null;
    }

    /*
     * --------------------------------------------------------------
     * Normalize
     * --------------------------------------------------------------
     */

    public TypeElement typeElement(TypeMirror type) {
        if (!(type instanceof DeclaredType)) return null;

        Element element = ((DeclaredType) type).asElement();

        return element instanceof TypeElement
                ? (TypeElement) element
                : null;
    }

    /**
     * Resolves a wildcard/type-variable to the safest readable concrete type.
     */
    public TypeMirror concrete(TypeMirror type) {
        if (type == null) return null;

        if (type instanceof WildcardType) {
            TypeMirror bound = ((WildcardType) type).getExtendsBound();
            return bound == null ? objectType : concrete(bound);
        }

        if (type instanceof TypeVariable) {
            TypeMirror bound = ((TypeVariable) type).getUpperBound();

            if (bound == null || bound.getKind() == TypeKind.NULL) return objectType;

            return concrete(bound);
        }

        return type;
    }

    public TypeMirror boxed(TypeMirror type) {
        type = concrete(type);

        if (type != null && type.getKind().isPrimitive()) return typeUtils.boxedClass((PrimitiveType) type).asType();

        return type;
    }

    /*
     * --------------------------------------------------------------
     * Optional Types
     * --------------------------------------------------------------
     */

    /**
     * Returns the readable content type of one native Optional layer, or null
     * for a non-Optional type. Raw Optional reads as Object; wildcards and
     * type variables follow their readable upper bound. Primitive wrappers
     * return a primitive type; nullable projections must box it.
     */
    public TypeMirror optionalReadType(TypeMirror type) {
        switch (nodeKind(type)) {
            case OPTIONAL:
                return readableTypeArgument(typeArgument(type, optionalType, 0));
            case OPTIONAL_INT:
                return typeUtils.getPrimitiveType(TypeKind.INT);
            case OPTIONAL_LONG:
                return typeUtils.getPrimitiveType(TypeKind.LONG);
            case OPTIONAL_DOUBLE:
                return typeUtils.getPrimitiveType(TypeKind.DOUBLE);
            default:
                return null;
        }
    }

    /**
     * Returns the concrete content type for constructing one Optional layer.
     * Raw Optional accepts Object. A wildcard or unresolved type variable is
     * not a concrete construction target; operation-specific assignable reuse
     * or construction of a compatible wrapper may still be possible.
     * Returns null for non-Optional or unresolved content targets.
     */
    public TypeMirror optionalWriteType(TypeMirror type) {
        if (type == null || type.getKind() == TypeKind.WILDCARD || type.getKind() == TypeKind.TYPEVAR) {
            return null;
        }
        if (nodeKind(type) == CompiledNodeKind.OPTIONAL) {
            return writableTypeArgument(typeArgument(type, optionalType, 0));
        }
        return optionalReadType(type);
    }

    /**
     * Resolves a construction target beneath all declared Optional layers.
     * Returns null if a wrapper has no concrete writable content.
     */
    public TypeMirror optionalConstructionType(TypeMirror type) {
        while (nodeKind(type).isOptional()) {
            type = optionalWriteType(type);
            if (type == null) return null;
        }
        return type;
    }

    /**
     * Resolves the readable type beneath all statically known Optional layers.
     * The returned type describes content, not nullability or the runtime shape.
     * A recursive generic bound has no finite static projection and yields Object.
     */
    public TypeMirror unwrapOptionalType(TypeMirror type) {
        TypeMirror current = concrete(type);
        if (!nodeKind(current).isOptional()) return current;
        Set<String> visited = new HashSet<>();
        TypeMirror child;
        while ((child = optionalReadType(current)) != null) {
            if (!visited.add(current.toString())) return objectType;
            current = child;
        }
        return current;
    }

    /**
     * Selects the readable representation for a navigation result. A compatible
     * physical value wins; otherwise a known Optional exposes its content.
     * This does not authorize a cast or construct a target wrapper.
     */
    public TypeMirror optionalProjectionType(TypeMirror source, TypeMirror target) {
        return requiresOptionalProjection(source, target) ? unwrapOptionalType(source) : source;
    }

    /** Whether a selected wrapper needs content projection rather than physical reuse. */
    public boolean requiresOptionalProjection(TypeMirror source, TypeMirror target) {
        return nodeKind(source).isOptional() && !isAssignableBoxedGeneric(source, target);
    }

    /*
     * --------------------------------------------------------------
     * Map Types
     * --------------------------------------------------------------
     */

    /**
     * Returns the readable Map key type.
     *
     * <p>Raw Map resolves to Object. {@code ? extends T} resolves to T.
     * Unbounded and lower-bounded wildcards resolve to Object.</p>
     */
    public TypeMirror mapReadKeyType(TypeMirror type) {
        if (!isAssignableErasure(type, mapType)) return null;

        return readableTypeArgument(typeArgument(type, mapType, 0));
    }

    /**
     * Returns the writable Map key type.
     *
     * <p>Wildcard key types are deliberately treated as non-writable.
     * Raw Map remains writable as Object.</p>
     */
    public TypeMirror mapWriteKeyType(TypeMirror type) {
        if (!isAssignableErasure(type, mapType)) return null;

        return writableTypeArgument(typeArgument(type, mapType, 0));
    }

    /**
     * Returns whether a String path key can be passed safely to this Map.
     * Raw Maps remain accepted for compatibility. Wildcard and type-variable
     * keys are rejected because generated code cannot establish their write
     * safety.
     */
    public boolean hasSafeStringPathKey(TypeMirror type) {
        TypeMirror key = typeArgument(type, mapType, 0);

        if (key == null) return true;

        if (key instanceof WildcardType || key instanceof TypeVariable) return false;

        return isSameErasure(key, stringType);
    }

    /**
     * Returns the declared key argument for diagnostics, or {@code null} for
     * a raw Map.
     */
    public TypeMirror mapDeclaredKeyType(TypeMirror type) {
        return typeArgument(type, mapType, 0);
    }

    /**
     * Returns the readable Map value type.
     *
     * <pre>
     * Map&lt;String, Foo&gt;           -> Foo
     * Map&lt;String, ? extends Foo&gt; -> Foo
     * Map&lt;String, ?&gt;             -> Object
     * Map&lt;String, ? super Foo&gt;   -> Object
     * raw Map                    -> Object
     * </pre>
     */
    public TypeMirror mapReadValueType(TypeMirror type) {
        if (!isAssignableErasure(type, mapType)) return null;

        return readableTypeArgument(typeArgument(type, mapType, 1));
    }

    /**
     * Returns the writable Map value type.
     *
     * <p>All wildcard value types are deliberately treated as non-writable.
     * Raw Map remains writable as Object.</p>
     */
    public TypeMirror mapWriteValueType(TypeMirror type) {
        if (!isAssignableErasure(type, mapType)) return null;

        return writableTypeArgument(typeArgument(type, mapType, 1));
    }

    /*
     * --------------------------------------------------------------
     * List Types
     * --------------------------------------------------------------
     */
    /**
     * Returns the readable List element type.
     */
    public TypeMirror listReadElementType(TypeMirror type) {
        if (!isAssignableErasure(type, listType)) return null;

        return readableTypeArgument(typeArgument(type, listType, 0));
    }

    /**
     * Returns the writable List element type.
     *
     * <p>All wildcard element types are deliberately treated as non-writable.
     * Raw List remains writable as Object.</p>
     */
    public TypeMirror listWriteElementType(TypeMirror type) {
        if (!isAssignableErasure(type, listType)) return null;

        return writableTypeArgument(typeArgument(type, listType, 0));
    }

    /*
     * --------------------------------------------------------------
     * Set Types
     * --------------------------------------------------------------
     */

    /**
     * Returns the readable Set element type.
     */
    public TypeMirror setReadElementType(TypeMirror type) {
        if (!isAssignableErasure(type, setType)) return null;

        return readableTypeArgument(typeArgument(type, setType, 0));
    }

    /**
     * Returns the writable Set element type.
     *
     * <p>All wildcard element types are deliberately treated as non-writable.
     * Raw Set remains writable as Object.</p>
     */
    public TypeMirror setWriteElementType(TypeMirror type) {
        if (!isAssignableErasure(type, setType)) return null;

        return writableTypeArgument(typeArgument(type, setType, 0));
    }

    /*
     * --------------------------------------------------------------
     * Element Types
     * --------------------------------------------------------------
     */

    /**
     * Resolves the readable element type of Java arrays, List, Set and dynamic
     * SJF4J arrays.
     */
    public TypeMirror readElementType(TypeMirror type) {
        type = concrete(type);
        if (type == null) return null;
        switch (nodeKind(type)) {
            case ARRAY_ARRAY:
                return concrete(((ArrayType) type).getComponentType());
            case ARRAY_LIST:
                return listReadElementType(type);
            case ARRAY_SET:
                return setReadElementType(type);
            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return objectType;
            default:
                return null;
        }
    }

    /**
     * Resolves the writable element type of Java arrays, List, Set and dynamic
     * SJF4J arrays.
     *
     * <p>{@code ? extends T} contributes only a readable element type and is
     * therefore rejected here.</p>
     */
    public TypeMirror writeElementType(TypeMirror type) {
        type = concrete(type);
        if (type == null) return null;
        switch (nodeKind(type)) {
            case ARRAY_ARRAY:
                return ((ArrayType) type).getComponentType();
            case ARRAY_LIST:
                return listWriteElementType(type);
            case ARRAY_SET:
                return setWriteElementType(type);
            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return objectType;
            default:
                return null;
        }
    }

    public boolean isFullyResolved(TypeMirror type) {
        if (type == null) return false;

        switch (type.getKind()) {
            case TYPEVAR:
                return false;

            case ARRAY:
                return isFullyResolved(((ArrayType) type).getComponentType());

            case DECLARED: {
                DeclaredType declared = (DeclaredType) type;
                TypeMirror enclosing = declared.getEnclosingType();

                if (enclosing != null &&
                        enclosing.getKind() != TypeKind.NONE &&
                        !isFullyResolved(enclosing)) {
                    return false;
                }

                for (TypeMirror arg : declared.getTypeArguments()) {
                    if (!isFullyResolved(arg)) return false;
                }

                return true;
            }

            case WILDCARD: {
                WildcardType wildcard = (WildcardType) type;
                TypeMirror extendsBound = wildcard.getExtendsBound();

                if (extendsBound != null &&
                        !isFullyResolved(extendsBound)) {
                    return false;
                }

                TypeMirror superBound = wildcard.getSuperBound();

                return superBound == null ||
                        isFullyResolved(superBound);
            }

            case ERROR:
                return false;

            default:
                return true;
        }
    }

    public boolean isFullyConcrete(TypeMirror type) {
        if (type == null) return false;

        switch (type.getKind()) {
            case TYPEVAR:
            case WILDCARD:
                return false;

            case ARRAY:
                return isFullyConcrete(((ArrayType) type).getComponentType());

            case DECLARED: {
                DeclaredType declared = (DeclaredType) type;
                TypeElement element = (TypeElement) declared.asElement();
                List<? extends TypeMirror> args = declared.getTypeArguments();

                // Raw generic: List / Map / Foo where Foo<T>
                if (!element.getTypeParameters().isEmpty() &&
                        args.isEmpty()) {
                    return false;
                }

                TypeMirror enclosing = declared.getEnclosingType();

                if (enclosing != null &&
                        enclosing.getKind() != TypeKind.NONE &&
                        !isFullyConcrete(enclosing)) {
                    return false;
                }

                for (TypeMirror arg : args) {
                    if (!isFullyConcrete(arg)) return false;
                }

                return true;
            }

            case ERROR:
                return false;

            default:
                return true;
        }
    }

    public TypeMirror resolveFieldType(
            TypeMirror owner,
            VariableElement field) {

        DeclaredType declaring = declaringType(owner, field);

        if (declaring == null) return null;

        return typeUtils.asMemberOf(declaring, field);
    }

    public ExecutableType resolveMethodType(
            TypeMirror owner,
            ExecutableElement method) {

        DeclaredType declaring = declaringType(owner, method);

        if (declaring == null) return null;

        return (ExecutableType) typeUtils.asMemberOf(declaring, method);
    }

    public DeclaredType asSuper(
            TypeMirror type,
            TypeElement target) {

        type = concrete(type);

        if (!(type instanceof DeclaredType)) return null;

        DeclaredType declared = (DeclaredType) type;

        if (declared.asElement().equals(target)) return declared;

        for (TypeMirror superType : typeUtils.directSupertypes(type)) {
            DeclaredType result = asSuper(superType, target);

            if (result != null) return result;
        }

        return null;
    }

    /*
     * --------------------------------------------------------------
     * Resolve Generics
     * --------------------------------------------------------------
     */

    /**
     * Resolves one generic type argument through inherited generic bindings.
     *
     * <p>For example:</p>
     *
     * <pre>
     * class Names extends ArrayList&lt;String&gt; {}
     * </pre>
     *
     * <p>Resolving Names against List argument 0 returns String.</p>
     *
     * <p>Returns null for a raw target type.</p>
     */
    private TypeMirror typeArgument(
            TypeMirror source,
            TypeMirror target,
            int index) {

        TypeMirror resolved = findSuperType(source, target);

        if (!(resolved instanceof DeclaredType)) return null;

        List<? extends TypeMirror> arguments = ((DeclaredType) resolved).getTypeArguments();

        return index < arguments.size() ? arguments.get(index) : null;
    }

    /**
     * Resolves the source as the requested generic supertype while preserving
     * compiler-substituted type arguments.
     */
    private TypeMirror findSuperType(
            TypeMirror source,
            TypeMirror target) {

        source = concrete(source);

        if (!(source instanceof DeclaredType)) return null;

        if (isSameErasure(source, target)) return source;

        for (TypeMirror superType : typeUtils.directSupertypes(source)) {
            if (!isAssignableErasure(superType, target)) continue;

            TypeMirror resolved = findSuperType(superType, target);

            if (resolved != null) return resolved;
        }

        return null;
    }

    /**
     * Resolves a generic argument for reading.
     *
     * <p>Raw types resolve to Object. {@code ? extends T} resolves to T.
     * Unbounded and lower-bounded wildcards resolve to Object.</p>
     */
    private TypeMirror readableTypeArgument(
            TypeMirror argument) {

        /*
         * Raw Map/List/Set.
         */
        if (argument == null) return objectType;

        if (argument instanceof WildcardType) {
            TypeMirror upper = ((WildcardType) argument).getExtendsBound();
            return upper == null ? objectType : concrete(upper);
        }

        return concrete(argument);
    }

    /**
     * Resolves a generic argument for writing.
     *
     * <p>Wildcard declarations are deliberately rejected, including
     * {@code ?}, {@code ? extends T}, and {@code ? super T}. Raw containers
     * remain writable as Object.</p>
     */
    private TypeMirror writableTypeArgument(
            TypeMirror argument) {

        /*
         * Raw Map/List.
         */
        if (argument == null) return objectType;

        if (argument instanceof WildcardType) return null;

        /*
         * An unresolved type variable is not safe for generated writes.
         */
        if (argument instanceof TypeVariable) return null;

        return concrete(argument);
    }

    public TypeMirror objectType() {
        return objectType;
    }

    public TypeMirror mapType() {
        return mapType;
    }

    public TypeMirror listType() {
        return listType;
    }

    /*
     * --------------------------------------------------------------
     * Value Nodes
     * --------------------------------------------------------------
     */

    /** External adapters may not replace native representations or Object. */
    public boolean canUseExternalNode(TypeMirror type) {
        return type != null && !isObject(type) && nativeKind(type) == CompiledNodeKind.UNKNOWN;
    }

    /** Validate a codec declaration, not a second public node classification. */
    public void validateCodecDeclaration(TypeMirror valueType, TypeMirror rawType) {
        if (nativeKind(valueType) != CompiledNodeKind.UNKNOWN) {
            throw new IllegalArgumentException("cannot register ValueCodec for native OBNT type '"
                    + valueType + "'");
        }
        if (codecKind(rawType) == CompiledNodeKind.UNKNOWN) {
            throw new IllegalArgumentException("invalid ValueCodec raw type '" + rawType
                    + "': expected String, Number, Boolean, Map or List");
        }
    }

    /** Logical value kind of a permitted codec raw type. */
    private CompiledNodeKind codecKind(TypeMirror rawType) {
        switch (nativeKind(rawType)) {
            case VALUE_STRING:
                return CompiledNodeKind.VALUE_CODEC_STRING;
            case VALUE_NUMBER:
                return CompiledNodeKind.VALUE_CODEC_NUMBER;
            case VALUE_BOOLEAN:
                return CompiledNodeKind.VALUE_CODEC_BOOLEAN;
            case OBJECT_MAP:
                return isSameErasure(rawType, mapType) ? CompiledNodeKind.VALUE_CODEC_MAP : CompiledNodeKind.UNKNOWN;
            case ARRAY_LIST:
                return isSameErasure(rawType, listType) ? CompiledNodeKind.VALUE_CODEC_LIST : CompiledNodeKind.UNKNOWN;
            default:
                return CompiledNodeKind.UNKNOWN;
        }
    }

    /*
     * --------------------------------------------------------------
     * Type Lookup
     * --------------------------------------------------------------
     */

    private TypeMirror requiredType(String name) {
        TypeElement element = elements.getTypeElement(name);

        if (element == null) {
            throw new IllegalStateException(
                    "Required type is not available: " +
                            name);
        }

        return element.asType();
    }

    private TypeMirror optionalType(String name) {
        TypeElement element = elements.getTypeElement(name);
        return element == null ? null : element.asType();
    }

    private DeclaredType declaringType(
            TypeMirror owner,
            Element member) {

        Element enclosing = member.getEnclosingElement();

        if (!(enclosing instanceof TypeElement)) return null;

        return asSuper(owner, (TypeElement) enclosing);
    }
}
