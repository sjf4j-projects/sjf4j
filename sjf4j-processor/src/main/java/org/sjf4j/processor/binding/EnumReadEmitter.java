package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.ReadOperations;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Discovers enum types and registers their specialized streaming read helpers. */
final class EnumReadEmitter {

    private final BindingNames names;
    private final ReadOperations operations;

    EnumReadEmitter(BindingNames names, ReadOperations operations) {
        this.names = names;
        this.operations = operations;
    }

    private final Map<String, TypeMirror> enums = new LinkedHashMap<>();

    void register(BindingValue root) {
        Set<BindingValue> seen = Collections.newSetFromMap(
                new IdentityHashMap<BindingValue, Boolean>());
        register(root, seen);
    }

    private void register(BindingValue value, Set<BindingValue> seen) {
        if (value == null || !seen.add(value)
                || value.direction() != BindingPlan.Direction.READ_FROM) return;
        if (value.kind() == BindingValue.Kind.ENUM) {
            String type = value.type().toString();
            if (!enums.containsKey(type)) {
                enums.put(type, value.type());
            }
        }
        for (BindingProperty property : value.properties()) {
            register(property.value(), seen);
        }
        register(value.elementValue(), seen);
        register(value.mapValue(), seen);
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
            register(subtype.compiled, seen);
        }
    }

    boolean hasEnums() {
        return !enums.isEmpty();
    }

    String readExpression(BindingValue value, String parser) {
        String field = enums.containsKey(value.type().toString())
                ? names.enumHelper(value.type(), "read", "read" + BindingNames.simpleType(value.type()) + "Enum")
                : null;
        if (field == null) {
            throw new IllegalStateException("Unregistered compiled Enum: " + value.type());
        }
        return field + "(" + parser + ")";
    }

    void emitFields(JavaWriter out) {
        for (TypeMirror type : enums.values()) {
            String rawType = type.toString();
            String base = BindingNames.fieldType(type);
            String ordinals = names.enumField(type, "ordinals", base + "_ORDINALS");
            String byHash = names.enumField(type, "byHash", base + "_BY_HASH");
            String hashes = names.enumField(type, "hashes", base + "_HASHES");
            operations.emitEnumFields(out, rawType, ordinals, byHash, hashes);
        }
    }

    void registerHelpers(GeneratedClass generated) {
        for (TypeMirror enumType : enums.values()) {
            String method = names.enumHelper(enumType, "read", "read" + BindingNames.simpleType(enumType) + "Enum");
            generated.addHelper(method, out -> emitHelper(out, enumType, method));
        }
    }

    private void emitHelper(JavaWriter out, TypeMirror enumType, String method) {
        String type = enumType.toString();
        String name = BindingNames.fieldType(enumType);
        String ordinals = names.enumField(enumType, "ordinals", name + "_ORDINALS");
        String byHash = names.enumField(enumType, "byHash", name + "_BY_HASH");
        String hashes = names.enumField(enumType, "hashes", name + "_HASHES");
        operations.emitEnumHelper(out, type, method, ordinals, byHash, hashes);
    }
}
