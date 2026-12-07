package org.sjf4j.processor.mapping;

import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.code.JavaWriter;

import javax.lang.model.type.TypeKind;

/** Small source-generation helpers shared by mapping emitters. */
final class MappingEmissionSupport {

    private MappingEmissionSupport() {
    }

    /** Default for an absent source read feeding a primitive constructor parameter. */
    static String primitiveDefault(TypeKind kind) {
        switch (kind) {
            case BOOLEAN: return "false";
            case CHAR: return "'\\0'";
            case LONG: return "0L";
            case FLOAT: return "0.0f";
            case DOUBLE: return "0.0d";
            case BYTE:
            case SHORT:
            case INT: return "0";
            default: throw new IllegalArgumentException("not a primitive value: " + kind);
        }
    }

    static boolean rootKnownNonNull(
            MappingPlan plan) {

        return plan.sources()
                .size() == 1;
    }

    /** Tests a resolved member without confusing a present null with absence. */
    static String memberPresent(NodeAccess access, String owner, String name) {
        String key = JavaWriter.stringLiteral(name);
        switch (access.kind()) {
            case PROPERTY: return "true";
            case MAP:
            case JSON_OBJECT: return owner + ".containsKey(" + key + ")";
            case EXTERNAL:
                return access.externalAdapter() + ".jsonType(" + owner + ").isObject() && "
                        + access.externalAdapter() + ".containsInObject(" + owner + ", " + key + ")";
            case DYNAMIC: return "org.sjf4j.node.NodeWalker.containsInObject(" + owner + ", " + key + ")";
            default: throw new IllegalArgumentException("not a named member: " + access.kind());
        }
    }

    static String sizeExpression(String owner, NodeAccess.Kind kind) {
        switch (kind) {
            case ARRAY:
                return owner + ".length";

            case LIST:
            case JSON_ARRAY:
                return owner + ".size()";

            default:
                return null;
        }
    }


}
