package org.sjf4j.processor.access;

import org.sjf4j.processor.property.PropertyAccess;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.type.TypeMirror;

/**
 * Shared Java write expressions for statically resolved OBNT accesses.
 *
 * <p>Returns a statement expression without a semicolon. Callers own null,
 * presence and bounds checks, index normalization, append decisions, and
 * whether a returned previous value is captured. No runtime abstraction is
 * introduced into the generated source.</p>
 */
public final class NodeWriteEmitter {

    private NodeWriteEmitter() {
    }

    /** Wraps newly materialized, non-null content in its declared representation. */
    public static String wrapOptional(TypeSystem types, TypeMirror type, String value) {
        if (!types.nodeKind(type).isOptional()) return value;
        TypeMirror content = types.optionalWriteType(type);
        if (content == null) throw new IllegalArgumentException("unresolved Optional construction: " + type);
        return OptionalEmitter.wrap(types.nodeKind(type), wrapOptional(types, content, value), true);
    }

    /** The key is an already escaped Java expression; properties ignore it. */
    public static String name(NodeAccess access, String owner, String key, String value) {
        switch (access.kind()) {
            case PROPERTY:
                return property(access.property().write(), owner, value);
            case MAP:
            case JSON_OBJECT:
                return owner + ".put(" + key + ", " + value + ")";
            case EXTERNAL:
                return access.externalAdapter() + ".putInObject(" + owner + ", " + key + ", " + value + ")";
            case DYNAMIC:
                return "org.sjf4j.node.NodeWalker.putInObject(" + owner + ", " + key + ", " + value + ")";
            default:
                throw new IllegalArgumentException("not a named node write: " + access.kind());
        }
    }

    /** Direct Java member write, without a trailing semicolon. */
    public static String property(PropertyAccess write, String owner, String value) {
        return write.isMethod()
                ? owner + "." + write.memberName() + "(" + value + ")"
                : owner + "." + write.memberName() + " = " + value;
    }

    /** The index is already normalized as required by the caller. */
    public static String index(NodeAccess access, String owner, String index, String value) {
        switch (access.kind()) {
            case ARRAY:
                return owner + "[" + index + "] = " + value;
            case LIST:
            case JSON_ARRAY:
                return owner + ".set(" + index + ", " + value + ")";
            case EXTERNAL:
                return access.externalAdapter() + ".setInArray(" + owner + ", " + index + ", " + value + ")";
            case DYNAMIC:
                return "org.sjf4j.node.NodeWalker.putInArray(" + owner + ", " + index + ", " + value + ")";
            default:
                throw new IllegalArgumentException("not an indexed node write: " + access.kind());
        }
    }

    public static String append(NodeAccess access, String owner, String value) {
        switch (access.kind()) {
            case LIST:
            case JSON_ARRAY:
                return owner + ".add(" + value + ")";
            case EXTERNAL:
                return access.externalAdapter() + ".addInArray(" + owner + ", " + value + ")";
            case DYNAMIC:
                return "org.sjf4j.node.NodeWalker.addInArray(" + owner + ", " + value + ")";
            default:
                throw new IllegalArgumentException("not an appendable node: " + access.kind());
        }
    }
}
