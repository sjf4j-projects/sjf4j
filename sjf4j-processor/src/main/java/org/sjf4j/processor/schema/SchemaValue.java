package org.sjf4j.processor.schema;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.discovery.CompiledMetadata;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;

/**
 * Compile-time representation of a Java input value. The compiler decides
 * whether a JSON shape can be handled natively; expressions are emitted later.
 */
final class SchemaValue {
    enum Shape { OBJECT, STRING, NUMBER, BOOLEAN, COLLECTION, ARRAY, ATOMIC, DYNAMIC, OTHER }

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
        this(type, shape, enumType, nullable, null, null);
    }

    private SchemaValue(TypeMirror type, Shape shape, boolean enumType, boolean nullable,
                        String externalAdapter, TypeMirror childType) {
        this.type = type;
        this.shape = shape;
        this.enumType = enumType;
        this.uuidType = type != null && "java.util.UUID".equals(type.toString());
        this.uriType = type != null && "java.net.URI".equals(type.toString());
        this.nullable = nullable;
        this.externalAdapter = externalAdapter;
        this.childType = childType;
    }

    static SchemaValue dynamic() {
        return new SchemaValue(null, Shape.DYNAMIC, false);
    }

    static SchemaValue of(CompilationContext context, TypeMirror type, CompiledMetadata metadata) {
        if (type == null || "java.lang.Object".equals(type.toString())) {
            return new SchemaValue(type, Shape.DYNAMIC, false);
        }
        String name = type.toString();
        if ("java.util.UUID".equals(name)) return new SchemaValue(type, Shape.STRING, false);
        if ("java.net.URI".equals(name)) return new SchemaValue(type, Shape.STRING, false);
        if ("boolean".equals(name) || "java.lang.Boolean".equals(name)) return new SchemaValue(type, Shape.BOOLEAN, false);
        if ("java.lang.String".equals(name) || "java.lang.Character".equals(name)
                || "char".equals(name)) {
            return new SchemaValue(type, Shape.STRING, false);
        }
        switch (name) {
            case "byte": case "short": case "int": case "long":
            case "float": case "double":
            case "java.lang.Byte": case "java.lang.Short":
            case "java.lang.Integer": case "java.lang.Long":
            case "java.lang.Float": case "java.lang.Double":
            case "java.math.BigDecimal": case "java.math.BigInteger":
                return new SchemaValue(type, Shape.NUMBER, false);
            default:
                break;
        }
        if (type.getKind() == TypeKind.ARRAY) {
            return new SchemaValue(type, Shape.ARRAY, false);
        }
        if (type instanceof DeclaredType) {
            String erased = context.typeUtils.erasure(type).toString();
            if ("java.util.List".equals(erased) || "java.util.Set".equals(erased)
                    || "java.util.Collection".equals(erased)) {
                return new SchemaValue(type, Shape.COLLECTION, false);
            }
        }
        TypeElement element = context.types.typeElement(type);
        if (element != null && element.getKind() == ElementKind.ENUM) {
            return new SchemaValue(type, Shape.STRING, true);
        }
        NodeKind kind = context.types.nodeKind(type);
        if (kind == NodeKind.COMPILE_TIME_UNKNOWN) {
            NodeAccess access = context.access.resolveDynamicName(type);
            if (access.kind() == NodeAccess.Kind.EXTERNAL) {
                return new SchemaValue(type, Shape.DYNAMIC, false, true,
                        access.externalAdapter(), access.readType());
            }
        }
        if (kind.isObject()) {
            // The JSON shape is statically fixed for structural Map/JOJO and
            // final POJO types. Non-final POJOs or codec-backed domain objects
            // may change shape at runtime, so keep them dynamic.
            if (kind != NodeKind.OBJECT_POJO) {
                return new SchemaValue(type, Shape.OBJECT, false);
            }
            if (element != null && element.getModifiers().contains(Modifier.FINAL)
                    && (metadata == null || !metadata.hasValueCodec(type))) {
                return new SchemaValue(type, Shape.OBJECT, false);
            }
        }
        return new SchemaValue(type, Shape.OTHER, false);
    }

    /** A codec's Map/List encoding is a logical leaf, never a structural node. */
    static SchemaValue encoded(CompilationContext context, TypeMirror rawType) {
        TypeMirror boxed = context.types.boxed(rawType);
        NodeKind kind = context.types.nodeKind(boxed);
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
        return nullable ? new SchemaValue(type, shape, enumType, false, externalAdapter, childType) : this;
    }

    /** Shared reference helpers must accept callers with different null facts. */
    SchemaValue declaredNullability() {
        return !nullable && (type == null || !type.getKind().isPrimitive())
                ? new SchemaValue(type, shape, enumType, true, externalAdapter, childType) : this;
    }

    boolean isArrayLike() {
        return shape == Shape.COLLECTION || shape == Shape.ARRAY;
    }

    TypeMirror itemType() {
        if (externalAdapter != null) return childType;
        if (shape == Shape.ARRAY) return ((ArrayType) type).getComponentType();
        if (shape == Shape.COLLECTION) {
            List<? extends TypeMirror> arguments = ((DeclaredType) type).getTypeArguments();
            return arguments.size() == 1 ? arguments.get(0) : null;
        }
        return null;
    }

    String localType() {
        return externalAdapter != null || shape == Shape.STRING || shape == Shape.NUMBER
                || shape == Shape.BOOLEAN || isArrayLike()
                ? type.toString() : "Object";
    }
}
