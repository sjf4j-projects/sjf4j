package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.NameAllocator;

import org.sjf4j.processor.code.NameHints;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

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

    interface Operations {
        void startObject(JavaWriter out);
        void endObject(JavaWriter out);
        void startArray(JavaWriter out);
        void endArray(JavaWriter out);
        void writeNull(JavaWriter out);
        void writePropertyName(JavaWriter out, BindingValue owner, int index);
        default boolean supportsStringMember() { return false; }
        default void writeStringMember(JavaWriter out, BindingValue owner, int index,
                                       String expression) { throw new UnsupportedOperationException(); }
        void writeDynamicName(JavaWriter out, String expression);
        void writeMapName(JavaWriter out, String expression);
        void writeValue(JavaWriter out, BindingValue value, String expression);
        /** Writes a value already known to be non-null at this call site. */
        void writeNonNullValue(JavaWriter out, BindingValue value, String expression);
        void writeRuntimeValue(JavaWriter out, String expression);
        boolean includeNulls();
        String runtimeConfig();

        /** The streaming writer already accepts nullable scalar and helper inputs. */
        default boolean writesNullableValues() { return false; }

        /** Preserve the sequential streaming loop instead of adding a RandomAccess branch. */
        default boolean indexedListTraversal() { return true; }

        // Jackson writes delimiters automatically. Backends with explicit
        // separators may override these compile-time hooks; counters are then
        // generated only for those backends.
        default boolean explicitObjectSeparators() { return false; }
        default boolean explicitArraySeparators() { return false; }
        default void beforeObjectMember(JavaWriter out, String ordinal) {}
        default void beforeObjectMember(JavaWriter out, int ordinal) {
            if (ordinal > 0) beforeObjectMember(out, Integer.toString(ordinal));
        }
        default void beforeArrayElement(JavaWriter out, String ordinal) {}
    }

    private final Operations ops;
    private final BindingNames names;

    StructuralWriteEmitter(Operations ops, BindingNames names) {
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
                ops.writeRuntimeValue(out, "value");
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
        ops.startObject(out);
        if (ops.explicitObjectSeparators() && !ops.includeNulls()) out.line("int memberCount = 0;");
        int index = 0;
        for (BindingProperty property : value.properties()) {
            BindingValue child = property.value();
            boolean stringMember = child.kind() == BindingValue.Kind.STRING
                    && ops.supportsStringMember();
            String expr = WriteEmitter.propertyExpression(property, "value");
            if (ops.includeNulls() && ops.writesNullableValues()) {
                // All declared names are present. Keep streaming writes straight-line,
                // including the existing null-aware generator/helper calls.
                emitPropertyName(out, value, index++);
                ops.writeValue(out, child, expr);
                continue;
            }
            if (property.constantString() != null && !stringMember) {
                emitPropertyName(out, value, index);
                ops.writeNonNullValue(out, child, expr);
                index++;
                continue;
            }
            if (!child.primitive()) {
                // Evaluate a getter once, including when null properties are omitted.
                String propertyVar = locals.newName(NameHints.lowerCamel(property.name()));
                out.line(child.type() + " " + propertyVar + " = " + expr + ";");
                expr = propertyVar;
                if (!stringMember && (nonNullScalar(child) || child.helperRequired()
                        || (!ops.includeNulls() && child.isCodec()))) {
                    if (ops.includeNulls()) {
                        out.beginBlock("if (" + propertyVar + " == null)");
                        emitPropertyName(out, value, index);
                        ops.writeNull(out);
                        out.endBlock(" else {");
                        out.indent();
                    } else {
                        out.beginBlock("if (" + propertyVar + " != null)");
                    }
                    emitPropertyName(out, value, index);
                    ops.writeNonNullValue(out, child, expr);
                    out.endBlock();
                    index++;
                    continue;
                }
                if (!stringMember && !ops.includeNulls()) {
                    out.beginBlock("if (" + propertyVar + " != null)");
                }
            }

            if (stringMember && ops.explicitObjectSeparators()) {
                beforeProperty(out, index);
            }
            if (stringMember) {
                ops.writeStringMember(out, value, index, expr);
            } else {
                emitPropertyName(out, value, index);
                ops.writeValue(out, child, expr);
            }
            if (!child.primitive() && !stringMember && !ops.includeNulls()) out.endBlock();
            index++;
        }

        if (value.kind() == BindingValue.Kind.JOJO && value.writeDynamic()) {
            if (ops.explicitObjectSeparators() && ops.includeNulls()) {
                out.line("int memberCount = " + index + ";");
            }
            out.beginBlock("for (java.util.Map.Entry<String, Object> entry : "
                    + "value.dynamicMembers().entrySet())");
            out.line("Object dynamicValue = entry.getValue();");
            if (!ops.includeNulls()) out.beginBlock("if (dynamicValue != null)");
            if (ops.explicitObjectSeparators()) {
                ops.beforeObjectMember(out, "memberCount++");
            }
            ops.writeDynamicName(out, "entry.getKey()");
            ops.writeRuntimeValue(out, "dynamicValue");
            if (!ops.includeNulls()) out.endBlock();
            out.endBlock();
        }
        ops.endObject(out);
    }

    private void emitPropertyName(JavaWriter out, BindingValue owner, int index) {
        if (ops.explicitObjectSeparators()) beforeProperty(out, index);
        ops.writePropertyName(out, owner, index);
    }

    private void beforeProperty(JavaWriter out, int index) {
        if (ops.includeNulls()) ops.beforeObjectMember(out, index);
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
        ops.startArray(out);
        out.beginBlock("for (int i = 0; i < value.length; i++)");
        if (ops.explicitArraySeparators()) ops.beforeArrayElement(out, "i");
        ops.writeValue(out, value.elementValue(), "value[i]");
        out.endBlock();
        ops.endArray(out);
    }

    /** Random-access and sequential lists use the same element emission. */
    private void emitList(JavaWriter out, BindingValue value) {
        if (!ops.indexedListTraversal()) {
            emitIterable(out, value);
            return;
        }
        ops.startArray(out);
        out.beginBlock("if (value instanceof java.util.RandomAccess)");
        out.beginBlock("for (int i = 0, n = value.size(); i < n; i++)");
        if (ops.explicitArraySeparators()) ops.beforeArrayElement(out, "i");
        if (value.elementValue().helperRequired()) {
            out.line(value.elementValue().type() + " element = value.get(i);");
            ops.writeValue(out, value.elementValue(), "element");
        } else {
            ops.writeValue(out, value.elementValue(), "value.get(i)");
        }
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        if (ops.explicitArraySeparators()) out.line("int elementCount = 0;");
        out.beginBlock("for (" + value.elementValue().type() + " element : value)");
        if (ops.explicitArraySeparators()) {
            ops.beforeArrayElement(out, "elementCount++");
        }
        ops.writeValue(out, value.elementValue(), "element");
        out.endBlock();
        out.endBlock();
        ops.endArray(out);
    }

    private void emitIterable(JavaWriter out, BindingValue value) {
        ops.startArray(out);
        if (ops.explicitArraySeparators()) out.line("int elementCount = 0;");
        out.beginBlock("for (" + value.elementValue().type() + " element : value)");
        if (ops.explicitArraySeparators()) {
            ops.beforeArrayElement(out, "elementCount++");
        }
        ops.writeValue(out, value.elementValue(), "element");
        out.endBlock();
        ops.endArray(out);
    }

    private void emitMap(JavaWriter out, BindingValue value) {
        ops.startObject(out);
        if (ops.explicitObjectSeparators()) out.line("int memberCount = 0;");
        out.beginBlock("for (java.util.Map.Entry<?, ?> entry : value.entrySet())");
        out.line("Object mapValue = entry.getValue();");
        if (!ops.includeNulls()) out.beginBlock("if (mapValue != null)");
        if (ops.explicitObjectSeparators()) {
            ops.beforeObjectMember(out, "memberCount++");
        }
        ops.writeMapName(out, "(String) entry.getKey()");
        String mapExpression = "java.lang.Object".equals(value.mapValue().type().toString())
                ? "mapValue" : "((" + value.mapValue().type() + ") mapValue)";
        if (ops.includeNulls()) {
            ops.writeValue(out, value.mapValue(), mapExpression);
        } else {
            ops.writeNonNullValue(out, value.mapValue(), mapExpression);
        }
        if (!ops.includeNulls()) out.endBlock();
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
                        + metadata + ", " + ops.runtimeConfig() + ");");
            } else {
                ops.writeNonNullValue(out, subtype.compiled, "((" + type + ") value)");
            }
            out.line("return;");
            out.endBlock();
        }

        // Preserve runtime handling for unknown or inaccessible subtypes.
        ops.writeRuntimeValue(out, "value");
    }
}
