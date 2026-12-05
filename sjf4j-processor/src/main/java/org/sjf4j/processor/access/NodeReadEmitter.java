package org.sjf4j.processor.access;

import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.property.PropertyAccess;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.type.TypeMirror;

/**
 * Shared expressions for statically resolved OBNT reads.
 *
 * <p>Only emits a value expression. Callers own presence checks, index
 * normalization, bounds checks, and missing/null semantics. The returned
 * expressions are evaluated directly in generated Java code.</p>
 */
public final class NodeReadEmitter {
    private final TypeSystem types;

    public NodeReadEmitter(TypeSystem types) {
        this.types = types;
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
