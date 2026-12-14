package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;
import org.sjf4j.processor.type.TypeNames;

import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Discovers enum types and registers their specialized streaming read helpers. */
final class EnumReadEmitter {

    private final TypeNames names;
    private final NativeReadOperations operations;
    private final Map<String, TypeMirror> enums = new LinkedHashMap<>();

    EnumReadEmitter(TypeNames names, NativeReadOperations operations) {
        this.names = names;
        this.operations = operations;
    }

    void register(TypePlan root) {
        Set<TypePlan> seen = Collections.newSetFromMap(
                new IdentityHashMap<TypePlan, Boolean>());
        register(root, seen);
    }

    private void register(TypePlan value, Set<TypePlan> seen) {
        if (value == null || !seen.add(value)
                || value.direction() != TypePlan.Direction.READ_FROM) return;
        if (value.kind() == TypePlan.Kind.ENUM) {
            String type = value.type().toString();
            if (!enums.containsKey(type)) {
                enums.put(type, value.type());
            }
        }
        for (TypeProperty property : value.properties()) {
            register(property.value(), seen);
        }
        register(value.elementValue(), seen);
        register(value.mapValue(), seen);
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) {
            register(subtype.compiled, seen);
        }
    }

    boolean hasEnums() {
        return !enums.isEmpty();
    }

    String readExpression(TypePlan value, String parser) {
        String field = enums.containsKey(value.type().toString())
                ? names.enumHelper(value.type(), "read", "read" + TypeNames.simpleType(value.type()) + "Enum")
                : null;
        if (field == null) {
            throw new IllegalStateException("Unregistered compiled Enum: " + value.type());
        }
        return field + "(" + parser + ")";
    }

    void registerFields(GeneratedClass generated) {
        for (TypeMirror type : enums.values()) {
            String rawType = type.toString();
            String base = TypeNames.fieldType(type);
            String ordinals = names.enumField(type, "ordinals", base + "_ORDINALS");
            generated.addHelper(ordinals, out -> operations.emitEnumFields(out, rawType, ordinals));
        }
    }

    void registerHelpers(GeneratedClass generated) {
        for (TypeMirror enumType : enums.values()) {
            String method = names.enumHelper(enumType, "read", "read" + TypeNames.simpleType(enumType) + "Enum");
            generated.addHelper(method, out -> emitHelper(out, enumType, method));
        }
    }

    private void emitHelper(JavaWriter out, TypeMirror enumType, String method) {
        String type = enumType.toString();
        String name = TypeNames.fieldType(enumType);
        String ordinals = names.enumField(enumType, "ordinals", name + "_ORDINALS");
        operations.emitEnumHelper(out, type, method, ordinals);
    }
}
