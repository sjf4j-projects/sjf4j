package org.sjf4j.processor.mapping;

import org.sjf4j.annotation.mapping.ObjectPolicy;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.processor.code.JavaWriter;

import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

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

    /** Automatic object mapping checks the logical root before constructing or updating its target. */
    static boolean guardsLogicalRoot(MappingPlan plan, TypeSystem types) {
        return plan.sources().size() == 1 && plan.rules().isEmpty()
                && (types.nodeKind(plan.primarySourceType()).isOptional()
                || types.isObject(plan.primarySourceType()));
    }

    /** Tests a resolved member without confusing a present null with absence. */
    static String memberPresent(NodeAccess access, String owner, String name) {
        return memberPresent(access, owner, name, false);
    }

    /** A known external object root need not repeat its shape check. */
    static String memberPresent(NodeAccess access, String owner, String name, boolean knownObject) {
        String key = JavaWriter.stringLiteral(name);
        switch (access.kind()) {
            case PROPERTY: return "true";
            case MAP:
            case JSON_OBJECT: return owner + ".containsKey(" + key + ")";
            case EXTERNAL:
                return (knownObject ? "" : access.externalAdapter() + ".jsonType(" + owner + ").isObject() && ")
                        + access.externalAdapter() + ".containsInObject(" + owner + ", " + key + ")";
            case DYNAMIC: return "org.sjf4j.node.NodeWalker.containsInObject(" + owner + ", " + key + ")";
            default: throw new IllegalArgumentException("not a named member: " + access.kind());
        }
    }

    /** Only a physically null value needs a separate presence check. */
    static String memberPresentAfterRead(NodeAccess access, String owner, String name,
                                         boolean knownObject, String value) {
        String present = memberPresent(access, owner, name, knownObject);
        return "true".equals(present) ? present : value + " != null || (" + present + ")";
    }

    /** The conditional Map policies test the existing logical value, not its wrapper. */
    static String mapEntryCondition(JavaWriter out, NameAllocator names, TypeSystem types,
                                    TypeMirror mapType, String map, String key, ObjectPolicy policy) {
        TypeMirror valueType = types.mapReadValueType(mapType);
        String get = map + ".get(" + key + ")";
        if (types.nodeKind(valueType).isOptional() || types.isObject(valueType)) {
            String value = names.newName("existingValue");
            String type = JavaExpressions.boxedType(types, valueType);
            out.line(type + " " + value + " = " + (types.isObject(valueType) ? get
                    : JavaExpressions.cast(type, get)) + ";");
            String absent = new NodeReadEmitter(types).logicalNull(valueType, value);
            return policy == ObjectPolicy.PUT_IF_ABSENT ? absent : "!(" + absent + ")";
        }
        return policy == ObjectPolicy.PUT_IF_ABSENT ? get + " == null" : get + " != null";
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
