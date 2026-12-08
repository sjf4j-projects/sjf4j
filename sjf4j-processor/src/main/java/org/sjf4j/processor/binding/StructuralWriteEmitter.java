package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.NameAllocator;

import org.sjf4j.processor.code.NameHints;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.WriteOperations;

/**
 * Shared compile-time traversal templates for structural nodes.
 *
 * These callbacks run only during annotation processing. Generated helpers
 * still call the selected backend's native API directly; there is no runtime
 * operation interface or extra virtual dispatch.
 *
 * Backend implementations own token operations, field names and separators.
 * The traversal determines whether a helper needs a native generator local.
 */
final class StructuralWriteEmitter {

    interface Values {
        void writePropertyName(JavaWriter out, BindingValue owner, int index);
        default void writeStringMember(JavaWriter out, BindingValue owner, int index, String expression) {
            throw new UnsupportedOperationException("No fused string member");
        }
        void writeValue(JavaWriter out, BindingValue value, String expression);
        void writeNonNullValue(JavaWriter out, BindingValue value, String expression);
        void writeRuntimeValue(JavaWriter out, String expression);
        boolean includeNulls();
        String runtimeConfig();
    }

    private final Values values;
    private final WriteOperations ops;
    private final BindingNames names;

    StructuralWriteEmitter(Values values, WriteOperations ops, BindingNames names) {
        this.values = values;
        this.ops = ops;
        this.names = names;
    }

    /** Whether a direct value write needs the backend's native generator. */
    static boolean needsNativeValue(BindingValue value, Backend backend, boolean knownNonNull) {
        if (value.helperRequired()) return false;
        if (value.isCodec()) {
            return CodecWriteEmitter.needsNativeWriter(value, backend, knownNonNull);
        }
        return nonNullScalar(value);
    }

    /** Structural containers emit native tokens; delegation-only helpers do not. */
    static boolean needsNativeGenerator(BindingValue value, Backend backend) {
        switch (value.kind()) {
            case JSON_OBJECT:
            case JSON_ARRAY:
                return false;
            case ONE_OF:
                for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
                    if (!subtype.cachedPojo && subtype.compiled != null
                            && needsNativeValue(subtype.compiled, backend, true)) return true;
                }
                return false;
            case POJO:
            case JOJO:
            case ARRAY:
            case LIST:
            case SET:
            case MAP:
                return true;
            default:
                throw new AssertionError(value.kind());
        }
    }

    void emitHelperBody(JavaWriter out, BindingValue value) {
        switch (value.kind()) {
            case JSON_OBJECT:
            case JSON_ARRAY:
                values.writeRuntimeValue(out, "value");
                break;
            case ONE_OF:
                emitOneOf(out, value);
                break;
            case POJO:
            case JOJO:
                emitPojo(out, value);
                break;
            case ARRAY:
                emitArray(out, value);
                break;
            case LIST:
                emitList(out, value);
                break;
            case SET:
                emitIterable(out, value);
                break;
            case MAP:
                emitMap(out, value);
                break;
            default:
                throw new AssertionError(value.kind());
        }
    }

    private void emitPojo(JavaWriter out, BindingValue value) {
        NameAllocator locals = names.propertyLocals("generator", "nativeGenerator", "value",
                "memberCount", "entry", "dynamicValue", "item", "element", "codecValue",
                "rawValue", "encoded");
        ops.beginObject(out);
        if (ops.explicitObjectSeparators() && !values.includeNulls()) out.line("int memberCount = 0;");
        int index = 0;
        for (BindingProperty property : value.properties()) {
            BindingValue child = property.value();
            boolean stringMember = child.kind() == BindingValue.Kind.STRING
                    && ops.supportsStringMember();
            String expr = WriteEmitter.propertyExpression(property, "value");
            if (values.includeNulls() && ops.writesNullableValues()) {
                // All declared names are present. Keep streaming writes straight-line,
                // including the existing null-aware generator/helper calls.
                emitPropertyName(out, value, index++);
                values.writeValue(out, child, expr);
                continue;
            }
            if (property.constantString() != null && !stringMember) {
                emitPropertyName(out, value, index);
                values.writeNonNullValue(out, child, expr);
                index++;
                continue;
            }
            if (!child.primitive()) {
                // Evaluate a getter once, including when null properties are omitted.
                String propertyVar = locals.newName(NameHints.lowerCamel(property.name()));
                out.line(child.type() + " " + propertyVar + " = " + expr + ";");
                expr = propertyVar;
                if (!stringMember && (nonNullScalar(child) || child.helperRequired()
                        || (!values.includeNulls() && child.isCodec()))) {
                    if (values.includeNulls()) {
                        out.beginBlock("if (" + propertyVar + " == null)");
                        emitPropertyName(out, value, index);
                        ops.writeNull(out);
                        out.endBlock(" else {");
                        out.indent();
                    } else {
                        out.beginBlock("if (" + propertyVar + " != null)");
                    }
                    emitPropertyName(out, value, index);
                    values.writeNonNullValue(out, child, expr);
                    out.endBlock();
                    index++;
                    continue;
                }
                if (!stringMember && !values.includeNulls()) {
                    out.beginBlock("if (" + propertyVar + " != null)");
                }
            }

            if (stringMember && ops.explicitObjectSeparators()) {
                beforeProperty(out, index);
            }
            if (stringMember) {
                values.writeStringMember(out, value, index, expr);
            } else {
                emitPropertyName(out, value, index);
                values.writeValue(out, child, expr);
            }
            if (!child.primitive() && !stringMember && !values.includeNulls()) out.endBlock();
            index++;
        }

        if (value.kind() == BindingValue.Kind.JOJO && value.writeDynamic()) {
            if (ops.explicitObjectSeparators() && values.includeNulls()) {
                out.line("int memberCount = " + index + ";");
            }
            out.beginBlock("for (java.util.Map.Entry<String, Object> entry : "
                    + "value.dynamicMembers().entrySet())");
            out.line("Object dynamicValue = entry.getValue();");
            if (!values.includeNulls()) out.beginBlock("if (dynamicValue != null)");
            if (ops.explicitObjectSeparators()) {
                ops.beforeObjectMember(out, "memberCount++");
            }
            ops.writeName(out, "entry.getKey()");
            values.writeRuntimeValue(out, "dynamicValue");
            if (!values.includeNulls()) out.endBlock();
            out.endBlock();
        }
        ops.endObject(out);
    }

    private void emitPropertyName(JavaWriter out, BindingValue owner, int index) {
        if (ops.explicitObjectSeparators()) beforeProperty(out, index);
        values.writePropertyName(out, owner, index);
    }

    private void beforeProperty(JavaWriter out, int index) {
        if (values.includeNulls()) ops.beforeObjectMember(out, index);
        else ops.beforeObjectMember(out, "memberCount++");
    }

    /** Nullable scalar values are handled at the property boundary once. */
    private static boolean nonNullScalar(BindingValue value) {
        switch (value.kind()) {
            case STRING:
            case ENUM:
            case CHARACTER:
            case BOOLEAN:
            case BYTE:
            case SHORT:
            case INT:
            case LONG:
            case FLOAT:
            case DOUBLE:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                return true;
            default:
                return false;
        }
    }

    /** Java arrays use statically resolved element writes, without runtime dispatch. */
    private void emitArray(JavaWriter out, BindingValue value) {
        ops.beginArray(out);
        out.beginBlock("for (int i = 0; i < value.length; i++)");
        if (ops.explicitArraySeparators()) ops.beforeArrayElement(out, "i");
        values.writeValue(out, value.elementValue(), "value[i]");
        out.endBlock();
        ops.endArray(out);
    }

    /** Random-access and sequential lists use the same element emission. */
    private void emitList(JavaWriter out, BindingValue value) {
        if (!ops.indexedListTraversal()) {
            emitIterable(out, value);
            return;
        }
        ops.beginArray(out);
        out.beginBlock("if (value instanceof java.util.RandomAccess)");
        out.beginBlock("for (int i = 0, n = value.size(); i < n; i++)");
        if (ops.explicitArraySeparators()) ops.beforeArrayElement(out, "i");
        if (value.elementValue().helperRequired()) {
            out.line(value.elementValue().type() + " element = value.get(i);");
            values.writeValue(out, value.elementValue(), "element");
        } else {
            values.writeValue(out, value.elementValue(), "value.get(i)");
        }
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        if (ops.explicitArraySeparators()) out.line("int elementCount = 0;");
        out.beginBlock("for (" + value.elementValue().type() + " element : value)");
        if (ops.explicitArraySeparators()) {
            ops.beforeArrayElement(out, "elementCount++");
        }
        values.writeValue(out, value.elementValue(), "element");
        out.endBlock();
        out.endBlock();
        ops.endArray(out);
    }

    private void emitIterable(JavaWriter out, BindingValue value) {
        ops.beginArray(out);
        if (ops.explicitArraySeparators()) out.line("int elementCount = 0;");
        out.beginBlock("for (" + value.elementValue().type() + " element : value)");
        if (ops.explicitArraySeparators()) {
            ops.beforeArrayElement(out, "elementCount++");
        }
        values.writeValue(out, value.elementValue(), "element");
        out.endBlock();
        ops.endArray(out);
    }

    private void emitMap(JavaWriter out, BindingValue value) {
        ops.beginObject(out);
        if (ops.explicitObjectSeparators()) out.line("int memberCount = 0;");
        out.beginBlock("for (java.util.Map.Entry<?, ?> entry : value.entrySet())");
        out.line("Object mapValue = entry.getValue();");
        if (!values.includeNulls()) out.beginBlock("if (mapValue != null)");
        if (ops.explicitObjectSeparators()) {
            ops.beforeObjectMember(out, "memberCount++");
        }
        ops.writeName(out, "(String) entry.getKey()");
        String mapExpression = "java.lang.Object".equals(value.mapValue().type().toString())
                ? "mapValue" : "((" + value.mapValue().type() + ") mapValue)";
        if (values.includeNulls()) {
            values.writeValue(out, value.mapValue(), mapExpression);
        } else {
            values.writeNonNullValue(out, value.mapValue(), mapExpression);
        }
        if (!values.includeNulls()) out.endBlock();
        out.endBlock();
        ops.endObject(out);
    }

    private void emitOneOf(JavaWriter out, BindingValue value) {
        boolean knownSubtype = false;
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
            if (subtype.compiled != null || subtype.cachedPojo) {
                knownSubtype = true;
                break;
            }
        }
        if (knownSubtype) out.line("Class<?> actualClass = value.getClass();");
        int index = 0;
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
            String metadata = names.field(value, "subtypePojo:" + index++,
                    BindingNames.fieldType(subtype.type) + "_POJO_INFO");
            if (subtype.compiled == null && !subtype.cachedPojo) continue;
            String type = subtype.type.toString();
            out.beginBlock("if (actualClass == " + type + ".class)");
            if (subtype.cachedPojo) {
                out.line("org.sjf4j.binding.StreamingIO.writePojo(generator, value, "
                        + metadata + ", " + values.runtimeConfig() + ");");
            } else {
                values.writeNonNullValue(out, subtype.compiled, "((" + type + ") value)");
            }
            out.line("return;");
            out.endBlock();
        }

        // Preserve runtime handling for unknown or inaccessible subtypes.
        values.writeRuntimeValue(out, "value");
    }
}
