package org.sjf4j.processor.binding;

import org.sjf4j.processor.streaming.ReadOperations;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.GeneratedClass;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fastjson2 compiled read generation for POJO field names and Enum values.
 *
 * <p>Object construction, member assignment, value conversion and recursive
 * helpers remain owned by {@link ReadEmitter}. Only raw name recognition is
 * specialized. The slower generic matcher path is a separate generated helper
 * so it does not inflate the inlineable field-read loop.</p>
 */
final class Fastjson2ReadEmitter {

    private final BindingNames names;
    private final ReadOperations operations;
    private final String parserType;

    Fastjson2ReadEmitter(BindingNames names, ReadOperations operations, String parserType) {
        this.names = names;
        this.operations = operations;
        this.parserType = parserType;
    }

    void emitProperties(JavaWriter out, BindingValue value, ReadEmitter reads, boolean creator) {
        operations.emitPackedObjectLoopStart(out);
        List<String> propertyNames = new ArrayList<>();
        for (BindingProperty property : value.properties()) propertyNames.add(property.name());
        operations.emitPackedNameDispatch(out, propertyNames, names.sharedField("FASTJSON2_LITTLE_ENDIAN"), index -> {
            BindingProperty property = value.properties().get(index);
            String nativeRead = operations.nativeScalarRead(property.value().scalar(), property.value().primitive());
            if (nativeRead != null) {
                reads.emitPropertyReadExpression(out, property, "value", nativeRead);
            } else {
                reads.emitPropertyRead(out, property, "value", "parser");
            }
        });

        if (creator) {
            out.line("int nameIndex = " + operations.logicalNameMatch(reads.matcherFieldName(value), null) + ";");
            reads.emitMatchedPojoProperty(out, value, false);
        } else {
            out.line(fallbackMethod(value) + "(parser, value);");
        }
        out.endBlock();
    }

    void emitFallback(JavaWriter out, BindingValue value, ReadEmitter reads) {
        out.beginBlock("private void " + fallbackMethod(value)
                + "(" + parserType + " parser, "
                + value.type() + " value) throws java.io.IOException");
        out.line("int nameIndex = " + operations.logicalNameMatch(reads.matcherFieldName(value), null) + ";");
        out.beginBlock("switch (nameIndex)");
        int i = 0;
        for (BindingProperty property : value.properties()) {
            out.line("case " + i++ + ":");
            out.indent();
            reads.emitPropertyRead(out, property, "value", "parser");
            out.line("break;");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        reads.emitUnknownObjectProperty(out, value, operations.currentName("parser"));
        out.line("break;");
        out.dedent();
        out.endBlock();
        out.endBlock();
    }

    String fallbackMethod(BindingValue value) {
        return names.helper(value, "fallback", "read" + BindingNames.simpleType(value.type()) + "Fallback");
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
