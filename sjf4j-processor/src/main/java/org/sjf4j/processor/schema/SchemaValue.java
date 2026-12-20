package org.sjf4j.processor.schema;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.ExternalNodeMetadata;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.value.ValueCodec;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

/**
 * Compile-time representation of a Java input value. The compiler decides
 * whether a JSON shape can be handled natively; expressions are emitted later.
 */
final class SchemaValue {
    enum Shape { OBJECT, STRING, NUMBER, BOOLEAN, COLLECTION, ARRAY, ATOMIC, OPTIONAL, DYNAMIC, OTHER }

    final TypeMirror type;
    final Shape shape;
    final boolean nullable;
    final boolean enumType;
    final boolean uuidType;
    final boolean uriType;
    final String externalAdapter;
    final TypeMirror childType;

    private SchemaValue(TypeMirror type, Shape shape, boolean enumType) {
        this(type, shape, enumType, type == null || !type.getKind().isPrimitive());
    }

    private SchemaValue(TypeMirror type, Shape shape, boolean enumType, boolean nullable) {
        this(type, shape, enumType, nullable, null, null, false);
    }

    private SchemaValue(TypeMirror type, Shape shape, boolean enumType, boolean nullable,
                        String externalAdapter, TypeMirror childType, boolean builtinTextCodec) {
        this.type = type;
        this.shape = shape;
        this.enumType = enumType;
        this.uuidType = builtinTextCodec && "java.util.UUID".equals(type.toString());
        this.uriType = builtinTextCodec && "java.net.URI".equals(type.toString());
        this.nullable = nullable;
        this.externalAdapter = externalAdapter;
        this.childType = childType;
    }

    static SchemaValue dynamic() {
        return new SchemaValue(null, Shape.DYNAMIC, false);
    }

    static SchemaValue of(CompilationContext context, TypeMirror type) {
        type = context.types.concrete(type);
        if (type == null || context.types.isObject(type)) {
            return new SchemaValue(type, Shape.DYNAMIC, false);
        }

        CompiledNodeKind kind = context.types.nodeKind(type);
        switch (kind) {
            case VALUE_STRING:
            case VALUE_STRING_CHARACTER:
                return new SchemaValue(type, Shape.STRING, false);
            case VALUE_STRING_ENUM: {
                TypeElement element = context.types.typeElement(type);
                if (element != null && element.getKind() == ElementKind.ENUM) {
                    return new SchemaValue(type, Shape.STRING, true);
                }
                break;
            }
            case VALUE_BOOLEAN:
                return new SchemaValue(type, Shape.BOOLEAN, false);
            case VALUE_NUMBER:
                if (supportsDirectNumber(type)) return new SchemaValue(type, Shape.NUMBER, false);
                break;
            case VALUE_CODEC_STRING:
                // The typed UUID/URI predicates are valid only for the selected
                // standard encoding, not an arbitrary local codec.
                if (isBuiltinTextCodec(context, type)) {
                    return new SchemaValue(type, Shape.STRING, false, true, null, null, true);
                }
                break;
            case OPTIONAL:
            case OPTIONAL_INT:
            case OPTIONAL_LONG:
            case OPTIONAL_DOUBLE:
                return new SchemaValue(type, Shape.OPTIONAL, false, true, null,
                        context.types.boxed(context.types.optionalReadType(type)), false);
            case ARRAY_ARRAY:
                return arrayValue(type, Shape.ARRAY, context.types.readElementType(type));
            case ARRAY_LIST:
            case ARRAY_SET: {
                // Keep the existing direct collection eligibility; classification
                // alone does not prove the generated collection operations are safe.
                String erased = context.typeUtils.erasure(type).toString();
                if ("java.util.List".equals(erased) || "java.util.Set".equals(erased)) {
                    return arrayValue(type, Shape.COLLECTION, context.types.readElementType(type));
                }
                break;
            }
            case COMPILE_TIME_UNKNOWN: {
                ExternalNodeMetadata adapter = context.metadata.externalNode(type);
                if (adapter != null) {
                    return new SchemaValue(type, Shape.DYNAMIC, false, true,
                            adapter.reference(), adapter.childType, false);
                }
                break;
            }
            case OBJECT_POJO: {
                // Non-final POJOs may change shape at runtime.
                TypeElement element = context.types.typeElement(type);
                if (element != null && element.getModifiers().contains(Modifier.FINAL)) {
                    return new SchemaValue(type, Shape.OBJECT, false);
                }
                break;
            }
            case OBJECT_MAP:
                if ("java.util.Map".equals(context.typeUtils.erasure(type).toString())
                        && context.types.isFullyConcrete(type)
                        && "java.lang.String".equals(context.types.mapReadKeyType(type).toString())) {
                    TypeMirror member = context.types.mapReadValueType(type);
                    if (!context.types.isObject(member))
                        return new SchemaValue(type, Shape.OBJECT, false, true, null, member, false);
                }
                return new SchemaValue(type, Shape.OBJECT, false);
            case OBJECT_JSON_OBJECT:
            case OBJECT_JOJO:
                return new SchemaValue(type, Shape.OBJECT, false);
            default:
                break;
        }
        return new SchemaValue(type, Shape.OTHER, false);
    }

    private static SchemaValue arrayValue(TypeMirror type, Shape shape, TypeMirror childType) {
        return new SchemaValue(type, shape, false, true, null, childType, false);
    }

    /** Numeric eligibility for the existing direct Java predicates, not OBNT classification. */
    private static boolean supportsDirectNumber(TypeMirror type) {
        switch (type.toString()) {
            case "byte": case "short": case "int": case "long":
            case "float": case "double":
            case "java.lang.Byte": case "java.lang.Short":
            case "java.lang.Integer": case "java.lang.Long":
            case "java.lang.Float": case "java.lang.Double":
            case "java.math.BigDecimal": case "java.math.BigInteger":
                return true;
            default:
                return false;
        }
    }

    private static boolean isBuiltinTextCodec(CompilationContext context, TypeMirror type) {
        String name = type.toString();
        if (!"java.util.UUID".equals(name) && !"java.net.URI".equals(name)) return false;
        ValueCodecMetadata selected = context.metadata.valueCodec(type, null);
        return selected != null
                && ValueCodec.class.getName().equals(selected.declaration.getEnclosingElement().toString())
                && ("java.util.UUID".equals(name) ? "UUID_CODEC" : "URI_CODEC")
                        .contentEquals(selected.declaration.getSimpleName());
    }

    /** A codec's Map/List encoding is a logical leaf, never a structural node. */
    static SchemaValue encoded(CompilationContext context, TypeMirror rawType) {
        TypeMirror boxed = context.types.boxed(rawType);
        CompiledNodeKind kind = context.types.nodeKind(boxed);
        switch (kind) {
            case VALUE_STRING: return new SchemaValue(boxed, Shape.STRING, false);
            case VALUE_NUMBER: return new SchemaValue(boxed, Shape.NUMBER, false);
            case VALUE_BOOLEAN: return new SchemaValue(boxed, Shape.BOOLEAN, false);
            case OBJECT_MAP:
            case ARRAY_LIST: return new SchemaValue(context.typeUtils.erasure(boxed), Shape.ATOMIC, false);
            default: return null;
        }
    }

    /** Refines only this expression, not its Java type or its children. */
    SchemaValue nonNull() {
        return nullable
                ? new SchemaValue(type, shape, enumType, false, externalAdapter, childType, uuidType || uriType)
                : this;
    }

    /** Shared reference helpers must accept callers with different null facts. */
    SchemaValue declaredNullability() {
        return !nullable && (type == null || !type.getKind().isPrimitive())
                ? new SchemaValue(type, shape, enumType, true, externalAdapter, childType, uuidType || uriType) : this;
    }

    boolean isArrayLike() {
        return shape == Shape.COLLECTION || shape == Shape.ARRAY;
    }

    TypeMirror itemType() {
        return childType;
    }

    String localType() {
        return externalAdapter != null || shape == Shape.OBJECT || shape == Shape.STRING || shape == Shape.NUMBER
                || shape == Shape.BOOLEAN || shape == Shape.OPTIONAL || isArrayLike()
                ? type.toString() : "Object";
    }
}
