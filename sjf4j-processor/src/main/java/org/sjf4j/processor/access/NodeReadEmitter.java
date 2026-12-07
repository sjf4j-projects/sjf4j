package org.sjf4j.processor.access;

import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.property.PropertyAccess;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.type.TypeMirror;

/**
 * Shared expressions for statically resolved OBNT reads.
 *
 * <p>Emits direct value and logical-null expressions. Callers own member
 * presence, index normalization, bounds and the consequences of missing/null
 * values. The returned expressions are evaluated in generated Java code.</p>
 */
public final class NodeReadEmitter {
    private final TypeSystem types;

    public NodeReadEmitter(TypeSystem types) {
        this.types = types;
    }

    /**
     * Emits nullable locals for statically known wrapper layers. The returned
     * local is the structural owner (or leaf value); null means no content.
     * Non-wrapper types retain the original expression.
     */
    public String unwrapOptional(JavaWriter out, NameAllocator names, TypeMirror type,
                                 String value, boolean nonNull) {
        if (!types.nodeKind(type).isOptional()) return value;
        java.util.Set<String> visited = new java.util.HashSet<>();
        while (types.nodeKind(type).isOptional()) {
            if (!visited.add(type.toString())) {
                String raw = names.newName("content");
                out.line("Object " + raw + " = org.sjf4j.util.Optionals.unwrapAll(" + value + ");");
                return raw;
            }
            CompiledNodeKind kind = types.nodeKind(type);
            TypeMirror content = types.optionalReadType(type);
            String raw = names.newName("content");
            out.line(JavaExpressions.boxedType(types, content) + " " + raw + " = "
                    + OptionalEmitter.unwrap(kind, value, nonNull) + ";");
            value = raw;
            type = content;
            nonNull = false;
        }
        if (types.isObject(type)) {
            // A statically unknown content value may contain more wrappers.
            String raw = names.newName("content");
            out.line("Object " + raw + " = org.sjf4j.util.Optionals.unwrapAll(" + value + ");");
            return raw;
        }
        return value;
    }

    /** Projects a selected Optional only when its physical representation is not assignable. */
    public String projectOptional(JavaWriter out, NameAllocator names, TypeMirror source,
                                  TypeMirror target, String value, boolean nonNull) {
        return types.nodeKind(source).isOptional() && !types.isAssignableBoxedGeneric(source, target)
                ? unwrapOptional(out, names, source, value, nonNull) : value;
    }

    /** Tests logical null independently of member presence or conversion strategy.
     * The operand must be a stable local or parameter.
     */
    public String logicalNull(TypeMirror type, String value) {
        CompiledNodeKind kind = types.nodeKind(type);
        if (kind.isOptional()) {
            TypeMirror content = types.optionalReadType(type);
            if (kind != CompiledNodeKind.OPTIONAL
                    || !types.nodeKind(content).isOptional() && !types.isCompileTimeUnknown(content)
                    && !types.isObject(content)) {
                return "!" + OptionalEmitter.isPresent(kind, value, false);
            }
        }
        if (kind.isOptional() || types.isObject(type)) {
            return "org.sjf4j.util.Optionals.isNullOrEmpty(" + value + ")";
        }
        return value + " == null";
    }

    /** @param key already escaped Java string expression, or a String parameter */
    public String name(NodeAccess access, String owner, String key) {
        String expression = rawName(access, owner, key);
        return access.kind() == NodeAccess.Kind.JSON_OBJECT || access.kind() == NodeAccess.Kind.DYNAMIC
                ? cast(access.readType(), expression) : expression;
    }

    /** Named read without a cast; callers may apply their own type policy. */
    public static String rawName(NodeAccess access, String owner, String key) {
        switch (access.kind()) {
            case PROPERTY:
                return property(access.property().read(), owner);
            case MAP:
                return owner + ".get(" + key + ")";
            case JSON_OBJECT:
                return jsonObjectName(owner, key);
            case EXTERNAL:
                return externalName(access.externalAdapter(), owner, key);
            case DYNAMIC:
                return "org.sjf4j.node.NodeWalker.getInObject(" + owner + ", " + key + ")";
            default:
                throw new IllegalArgumentException("Not a named node access: " + access.kind());
        }
    }

    public static String jsonObjectName(String owner, String key) {
        return owner + ".getNode(" + key + ")";
    }

    public static String externalName(String adapter, String owner, String key) {
        return adapter + ".getInObject(" + owner + ", " + key + ")";
    }

    /** Direct Java member read, independent of the property discovery strategy. */
    public static String property(PropertyAccess read, String owner) {
        return owner + "." + read.memberName() + (read.isMethod() ? "()" : "");
    }

    /** @param index a normalized index expression; caller owns bounds checks */
    public String index(NodeAccess access, String owner, String index) {
        String expression = rawIndex(access, owner, index);
        return access.kind() == NodeAccess.Kind.JSON_ARRAY || access.kind() == NodeAccess.Kind.DYNAMIC
                ? cast(access.readType(), expression) : expression;
    }

    /** Indexed read without a cast; callers may apply their own type policy. */
    public static String rawIndex(NodeAccess access, String owner, String index) {
        switch (access.kind()) {
            case ARRAY:
                return owner + "[" + index + "]";
            case LIST:
                return owner + ".get(" + index + ")";
            case JSON_ARRAY:
                return owner + ".getNode(" + index + ")";
            case EXTERNAL:
                return access.externalAdapter() + ".getInArray(" + owner + ", " + index + ")";
            case DYNAMIC:
                return "org.sjf4j.node.NodeWalker.getInArray(" + owner + ", " + index + ")";
            default:
                throw new IllegalArgumentException("Not an indexed node access: " + access.kind());
        }
    }

    private String cast(TypeMirror type, String expression) {
        if (types.isObject(type)) return expression;
        return JavaExpressions.cast(JavaExpressions.boxedType(types, type), expression);
    }
}
