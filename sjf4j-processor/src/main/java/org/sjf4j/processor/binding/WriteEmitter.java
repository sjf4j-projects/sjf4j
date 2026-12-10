package org.sjf4j.processor.binding;

import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.NameAllocator;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Emits direct concrete-generator binding code. */
final class WriteEmitter {

    private final BackendSpec backend;
    private final WriteOperations ops;
    private final BindingNames names;
    private final boolean includeNulls;
    private boolean byteOutput;
    private boolean characterOutput;

    private final Map<String, BindingValue> enumFields = new LinkedHashMap<>();

    WriteEmitter(BackendSpec backend, BindingNames names, boolean includeNulls) {
        this.backend = backend;
        this.ops = backend.writeOperations();
        this.names = names;
        this.includeNulls = includeNulls;
    }

    void registerEnums(BindingValue root) {
        if (!ops.encodedEnums()) return;
        Set<BindingValue> seen = Collections.newSetFromMap(
                new IdentityHashMap<>());
        registerEnums(root, seen);
    }

    private void registerEnums(BindingValue value, Set<BindingValue> seen) {
        if (value == null || !seen.add(value)
                || value.direction() != BindingPlan.Direction.WRITE_TO) return;
        if (value.kind() == BindingValue.Kind.ENUM) {
            String type = value.type().toString();
            if (!enumFields.containsKey(type)) enumFields.put(type, value);
        }
        for (BindingProperty property : value.properties()) registerEnums(property.value(), seen);
        registerEnums(value.elementValue(), seen);
        registerEnums(value.mapValue(), seen);
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) registerEnums(subtype.compiled, seen);
    }

    private String enumField(BindingValue value, WriteOperations cursor) {
        if (!cursor.encodedEnums()) return null;
        if (!enumFields.containsKey(value.type().toString()))
            throw new IllegalStateException("Unregistered Enum: " + value.type());
        String mode = cursor.modeSuffix();
        return mode.isEmpty()
                ? names.enumField(value.type(), "encoded", BindingNames.fieldType(value.type()) + "_ENUM")
                : names.enumField(value.type(), "encoded:" + mode,
                        BindingNames.fieldType(value.type()) + "_ENUM_" + BindingNames.upperSnake(mode));
    }

    boolean includeNulls() {
        return includeNulls;
    }

    String runtimeConfig() {
        return includeNulls ? "org.sjf4j.NodeConfig.DEFAULT" : "org.sjf4j.NodeConfig.OMIT_NULLS";
    }

    /** Delegates a value to Runtime Binding with this operation's null policy. */
    void writeRuntimeValue(JavaWriter out, String generator, String expression) {
        out.line("org.sjf4j.binding.StreamingIO.writeNode(" + generator + ", " + expression + ", " + runtimeConfig() + ");");
    }

    boolean hasEnumFields() { return !enumFields.isEmpty(); }

    void emitEnumFields(JavaWriter out) {
        for (BindingValue value : enumFields.values()) {
            if (ops.bufferedOutput()) {
                if (byteOutput) emitEnumField(out, value, ops.forOutput(true));
                if (characterOutput) emitEnumField(out, value, ops.forOutput(false));
            } else {
                emitEnumField(out, value, ops);
            }
        }
    }

    private void emitEnumField(JavaWriter out, BindingValue value, WriteOperations cursor) {
        String mode = cursor.modeSuffix();
        String field = enumField(value, cursor);
        String init = names.enumHelper(value.type(), mode.isEmpty() ? "writeInit" : "init:" + mode,
                "init" + BindingNames.simpleType(value.type()) + mode + "Enum");
        cursor.emitEnumField(out, value.type().toString(), field, init);
    }

    void registerWriteOutput(BindingPlan.WriteOutput output) {
        if (output == BindingPlan.WriteOutput.BYTES || output == BindingPlan.WriteOutput.OUTPUT_STREAM) {
            byteOutput = true;
        } else {
            characterOutput = true;
        }
    }

    boolean usesCompiledNames() {
        return ops.usesCompiledNames();
    }

    void prepareCompiledNames(BindingValue value) {
        int index = 0;
        for (BindingProperty property : value.properties()) {
            String hint = BindingNames.fieldType(value.type()) + "_" + BindingNames.upperSnake(property.name());
            int position = index++;
            names.field(value, "prepared:" + position, hint);
        }
    }

    void emitCompiledNames(JavaWriter out, BindingValue value) {
        int index = 0;
        for (BindingProperty property : value.properties()) {
            String field = compiledNameField(value, index++);
            ops.emitCompiledName(out, field, property.name());
        }
    }

    String compiledNameField(BindingValue value, int index) {
        return names.preparedName(value, index);
    }

    void emitMethod(JavaWriter out, BindingCompiler.CompiledMethod compiled) {
        BindingPlan plan = compiled.plan();
        BindingSource.beginOverride(out, plan.method());
        String source = BindingSource.parameterName(plan, 0);

        NameAllocator names = NameAllocator.forMethod(plan.method().declaration());

        if (ops.bufferedOutput()) {
            String target = plan.writeOutput() == BindingPlan.WriteOutput.WRITER
                    || plan.writeOutput() == BindingPlan.WriteOutput.OUTPUT_STREAM
                    ? BindingSource.parameterName(plan, 1) : null;
            emitBufferedMethod(out, compiled.value(), source, target, plan.writeOutput(), names);
            BindingSource.endOverride(out, plan);
            return;
        }

        switch (plan.writeOutput()) {
            case STRING:
                emitStringMethod(out, compiled.value(), source, names);
                break;

            case BYTES:
                emitBytesMethod(out, compiled.value(), source, names);
                break;

            case WRITER:
            case OUTPUT_STREAM:
                emitStreamMethod(out, compiled.value(), source,
                        BindingSource.parameterName(plan, 1), names);
                break;

            default:
                throw new AssertionError(plan.writeOutput());
        }

        BindingSource.endOverride(out, plan);
    }

    private void emitStringMethod(JavaWriter out, BindingValue value, String source,
                                  NameAllocator names) {
        String output = names.newName("output");
        String generator = names.newName("generator");

        out.line("org.sjf4j.binding.PooledStringWriter " + output
                + " = new org.sjf4j.binding.PooledStringWriter();");
        out.beginBlock("try");
        out.beginBlock("try (" + backend.generatorType() + " " + generator
                + " = this.binder.createGenerator(" + output + "))");
        emitWriteBody(out, value, source, generator, names);
        out.endBlock();
        out.line("return " + output + ".toString();");
        out.endBlock();
        out.beginBlock("finally");
        out.line(output + ".recycle();");
        out.endBlock();
    }

    private void emitBytesMethod(JavaWriter out, BindingValue value, String source,
                                 NameAllocator names) {
        String output = names.newName("output");
        String generator = names.newName("generator");

        // Streaming character backends are faster when they produce UTF-8
        // from the finished String instead of using OutputStreamWriter.
        boolean chars = ops.characterBuffer();

        String sinkType = chars ? "org.sjf4j.binding.PooledStringWriter"
                : "org.sjf4j.binding.PooledByteArrayOutputStream";
        out.line(sinkType + " " + output + " = new " + sinkType + "();");
        out.beginBlock("try");
        out.beginBlock("try (" + backend.generatorType() + " " + generator
                + " = this.binder.createGenerator(" + output + "))");
        emitWriteBody(out, value, source, generator, names);
        out.endBlock();
        if (chars) {
            out.line("return " + output
                    + ".toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);");
        } else {
            out.line("return " + output + ".toByteArray();");
        }
        out.endBlock();
        out.beginBlock("finally");
        out.line(output + ".recycle();");
        out.endBlock();
    }

    private void emitStreamMethod(JavaWriter out, BindingValue value, String source,
                                  String output, NameAllocator names) {
        String generator = names.newName("generator");

        out.beginBlock("try (" + backend.generatorType() + " " + generator
                + " = this.binder.createGenerator(" + output + "))");
        emitWriteBody(out, value, source, generator, names);
        out.endBlock();
    }

    private void emitWriteBody(JavaWriter out, BindingValue value, String source,
                               String generator, NameAllocator names) {
        ops.start(out, generator);

        // A root codec owns its raw representation; its raw writer applies
        // the configured null policy. Other streaming-only roots retain the
        // existing whole-root fallback rules.
        if (!ops.directOutput() && !value.isCodec()
                && (!includeNulls || !requiresWriteHelper(value))) {
            writeRuntimeValue(out, generator, source);
        } else {
            String nativeGenerator = null;
            String item = "item";
            if (ops.nativeOutput() && (value.helperRequired()
                    ? requiresWriteHelper(value) && StructuralWriteEmitter.needsNativeGenerator(value, ops)
                    : StructuralWriteEmitter.needsNativeValue(value, ops, false))) {
                nativeGenerator = names.newName("nativeGenerator");
                ops.emitNativeGenerator(out, generator, nativeGenerator);
            }
            if (ops.directOutput()) item = names.newName("item");
            emitValue(out, value, source, generator, nativeGenerator, item, ops, false);
        }

        ops.end(out, generator);
    }

    /** Buffer-backed native outputs publish only after successful serialization. */
    private void emitBufferedMethod(JavaWriter out, BindingValue value, String source, String target,
                                    BindingPlan.WriteOutput output, NameAllocator locals) {
        boolean utf8 = output == BindingPlan.WriteOutput.BYTES
                || output == BindingPlan.WriteOutput.OUTPUT_STREAM;
        WriteOperations cursor = ops.forOutput(utf8);
        String generator = locals.newName("generator");
        String nativeGenerator = locals.newName("nativeGenerator");
        out.beginBlock("try (" + cursor.bufferedGeneratorType() + " "
                + generator + " = this.binder." + cursor.createBufferedGenerator() + ")");
        cursor.emitNativeGenerator(out, generator, nativeGenerator);

        out.beginBlock("if (!" + cursor.supportsEncodedNames(nativeGenerator) + ")");
        cursor.start(out, generator);
        writeRuntimeValue(out, generator, source);
        cursor.end(out, generator);
        emitBufferedResult(out, cursor, generator, nativeGenerator, target, output, true);
        out.endBlock();

        emitValue(out, value, source, generator, nativeGenerator, locals.newName("item"), cursor, false);
        emitBufferedResult(out, cursor, generator, nativeGenerator, target, output, false);
        out.endBlock();
    }

    private void emitBufferedResult(JavaWriter out, WriteOperations cursor, String generator,
                                    String nativeGenerator, String target,
                                    BindingPlan.WriteOutput output, boolean fallback) {
        switch (output) {
            case STRING:
            case BYTES:
                out.line("return " + cursor.bufferedResult(generator) + ";");
                break;
            case WRITER:
            case OUTPUT_STREAM:
                cursor.flushBufferedOutput(out, nativeGenerator, target);
                if (fallback) out.line("return;");
                break;
            default:
                throw new AssertionError(output);
        }
    }

    void registerHelpers(GeneratedClass generated, BindingValue value) {
        if (ops.bufferedOutput()) {
            if (byteOutput) registerHelper(generated, value, ops.forOutput(true));
            if (characterOutput) registerHelper(generated, value, ops.forOutput(false));
        } else {
            registerHelper(generated, value, ops);
        }
    }

    private void registerHelper(GeneratedClass generated, BindingValue value, WriteOperations cursor) {
        generated.addHelper(helperName(value, cursor), out -> emitHelper(out, value, cursor));
    }

    private String helperName(BindingValue value, WriteOperations cursor) {
        String mode = cursor.modeSuffix();
        return mode.isEmpty() ? names.primaryHelper(value)
                : names.helper(value, "write:" + mode, "write" + NameHints.type(value.type()) + mode);
    }

    private void emitHelper(JavaWriter out, BindingValue value, WriteOperations cursor) {
        String generatorType = cursor.bufferedOutput() ? cursor.bufferedGeneratorType() : backend.generatorType();
        boolean nativeHelper = cursor.nativeOutput() && StructuralWriteEmitter.needsNativeGenerator(value, cursor);
        boolean wrapper = !nativeHelper || requiresWrapper(value, cursor);
        out.beginBlock("private void " + helperName(value, cursor) + "("
                + (wrapper ? generatorType + " generator, " : "")
                + (nativeHelper ? cursor.nativeGeneratorType() + " nativeGenerator, " : "")
                + value.type() + " value) throws java.io.IOException");
        if (value.kind() == BindingValue.Kind.OPTIONAL) {
            emitOptional(out, value, cursor);
            out.endBlock();
            return;
        }
        if (!cursor.nativeOutput() && !cursor.directOutput() && value.kind() != BindingValue.Kind.JSON_OBJECT
                && value.kind() != BindingValue.Kind.JSON_ARRAY) {
            out.beginBlock("if (value == null)");
            cursor.writeNull(out);
            out.line("return;");
            out.endBlock();
        }
        new StructuralWriteEmitter(this, cursor, names).emitHelperBody(out, value);
        out.endBlock();
    }

    void writeValue(JavaWriter out, BindingValue value, String expression, WriteOperations cursor) {
        emitValue(out, value, expression, "generator", "nativeGenerator", "item", cursor, false);
    }

    void writeNonNullValue(JavaWriter out, BindingValue value, String expression, WriteOperations cursor) {
        // Direct structural writers can use the proven non-null value.
        emitValue(out, value, expression, "generator", "nativeGenerator", "item", cursor, cursor.directOutput());
    }

    /** Shared leaf and helper dispatch. All decisions are made during annotation processing. */
    private void emitValue(JavaWriter out, BindingValue value, String expression, String generator,
                           String nativeGenerator, String item, WriteOperations cursor, boolean knownNonNull) {
        if (value.kind() == BindingValue.Kind.OPTIONAL) {
            emitHelperCall(out, value, expression, generator, nativeGenerator, cursor);
            return;
        }
        if (value.helperRequired()) {
            if (!requiresWriteHelper(value)) {
                writeRuntimeValue(out, generator, expression);
                return;
            }
            boolean guard = cursor.directOutput() && !knownNonNull;
            if (guard) {
                out.beginBlock("if (" + expression + " == null)");
                cursor.writeHelperNull(out, generator, nativeGenerator);
                out.endBlock(" else {");
                out.indent();
            }
            emitHelperCall(out, value, expression, generator, nativeGenerator, cursor);
            if (guard) out.endBlock();
            return;
        }
        switch (value.kind()) {
            case VALUE_CODEC:
                CodecWriteEmitter.emit(out, value, expression, generator,
                        cursor.nativeCodecWriter() ? nativeGenerator : null, cursor, names, runtimeConfig(), knownNonNull);
                return;
            case RUNTIME:
            case JSON_OBJECT:
            case JSON_ARRAY:
                writeRuntimeValue(out, generator, expression);
                return;
            default:
                break;
        }

        Scalar scalar = value.scalar();
        boolean enumeration = value.kind() == BindingValue.Kind.ENUM;
        if (scalar == null && !enumeration) throw new AssertionError("Unsupported write kind " + value.kind());
        if (!enumeration && (!cursor.directOutput() || knownNonNull || value.primitive() || scalar == Scalar.NUMBER)) {
            cursor.writeScalar(out, generator, nativeGenerator, scalar, value.primitive(), expression);
            return;
        }
        if (scalar == Scalar.STRING) {
            out.line(stringHelper() + "(" + (cursor.nativeOutput() ? nativeGenerator : generator) + ", " + expression + ");");
            return;
        }
        if (enumeration && knownNonNull) {
            cursor.writeEnum(out, generator, nativeGenerator, expression, enumField(value, cursor));
            return;
        }

        // Evaluate a nullable native scalar (or Enum) once, as before.
        out.beginBlock("");
        String type = scalar == Scalar.CHARACTER && cursor.bufferedOutput() ? "Character" : value.type().toString();
        out.line(type + " " + item + " = " + expression + ";");
        if (scalar == Scalar.CHARACTER && cursor.nullableCharacter()) {
            cursor.writeNullableCharacter(out, cursor.nativeOutput() ? nativeGenerator : generator, item);
        } else {
            out.beginBlock("if (" + item + " == null)");
            cursor.writeNull(out, cursor.nativeOutput() ? nativeGenerator : generator);
            out.endBlock(" else {");
            out.indent();
            if (enumeration) {
                cursor.writeEnum(out, generator, nativeGenerator, item, enumField(value, cursor));
            } else {
                cursor.writeScalar(out, generator, nativeGenerator, scalar, false, item);
            }
            out.endBlock();
        }
        out.endBlock();
    }

    private void emitHelperCall(JavaWriter out, BindingValue value, String expression, String generator,
                                String nativeGenerator, WriteOperations cursor) {
        boolean nativeHelper = cursor.nativeOutput() && StructuralWriteEmitter.needsNativeGenerator(value, cursor);
        boolean wrapper = !nativeHelper || requiresWrapper(value, cursor);
        out.line(helperName(value, cursor) + "(" + (wrapper ? generator + ", " : "")
                + (nativeHelper ? nativeGenerator + ", " : "") + expression + ");");
    }

    /** A fully native static graph does not need the lifecycle adapter in its helper signature. */
    private boolean requiresWrapper(BindingValue value, WriteOperations cursor) {
        return requiresWrapper(value, cursor, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private boolean requiresWrapper(BindingValue value, WriteOperations cursor, Set<BindingValue> seen) {
        if (value == null) return true;
        if (!seen.add(value)) return false;
        if (value.scalar() != null) return value.scalar() == Scalar.NUMBER && !cursor.nativeNumber();
        switch (value.kind()) {
            case ENUM:
                return false;
            case OPTIONAL:
            case ARRAY:
            case LIST:
            case SET:
                return requiresWrapper(value.elementValue(), cursor, seen);
            case MAP:
                return requiresWrapper(value.mapValue(), cursor, seen);
            case JOJO:
                if (value.writeDynamic()) return true;
                // fall through
            case POJO:
                for (BindingProperty property : value.properties()) {
                    if (requiresWrapper(property.value(), cursor, seen)) return true;
                }
                return false;
            default:
                // Runtime replacement of codecs, dynamic nodes, polymorphic or
                // external values can require the common streaming adapter.
                return true;
        }
    }

    /** Writes one wrapper layer, preserving null at roots and array positions. */
    private void emitOptional(JavaWriter out, BindingValue value, WriteOperations cursor) {
        out.beginBlock("if (!" + OptionalEmitter.isPresent(value.optionalKind(), "value", false) + ")");
        cursor.writeNull(out);
        out.line("return;");
        out.endBlock();
        emitValue(out, value.elementValue(), OptionalEmitter.get(value.optionalKind(), "value"),
                "generator", "nativeGenerator", "item", cursor, true);
    }

    /** Omit an entire member if any declared wrapper layer is empty. */
    void writeOptionalMember(JavaWriter out, BindingValue value, String expression,
                             WriteOperations cursor, NameAllocator locals, Runnable writeName) {
        String local = locals.newName("optional");
        out.line(value.type() + " " + local + " = " + expression + ";");
        out.beginBlock("if (" + OptionalEmitter.isPresent(value.optionalKind(), local, false) + ")");
        BindingValue child = value.elementValue();
        String content = OptionalEmitter.get(value.optionalKind(), local);
        if (child.kind() == BindingValue.Kind.OPTIONAL) {
            writeOptionalMember(out, child, content, cursor, locals, writeName);
        } else if (child.kind() == BindingValue.Kind.RUNTIME) {
            // A raw/Object content may itself contain an undeclared Optional.
            String item = locals.newName("content");
            out.line(child.type() + " " + item + " = " + content + ";");
            out.beginBlock("if (!org.sjf4j.util.Optionals.isNullOrEmpty(" + item + "))");
            writeName.run();
            emitValue(out, child, item, "generator", "nativeGenerator", "item", cursor, true);
            out.endBlock();
        } else {
            writeName.run();
            emitValue(out, child, content, "generator", "nativeGenerator", "item", cursor, true);
        }
        out.endBlock();
    }

    String stringHelper() {
        return names.sharedHelper("writeString");
    }

    String stringMemberHelper() {
        return names.sharedHelper(includeNulls ? "writeStringMemberIncludeNulls"
                : "writeStringMemberOmitNulls");
    }

    void prepareStringHelpers() {
        stringHelper();
        if (ops.supportsStringMember()) {
            stringMemberHelper();
        }
    }

    boolean needsStringHelper(BindingValue value) {
        return ops.directOutput()
                && value.direction() == BindingPlan.Direction.WRITE_TO
                && containsString(value, new HashSet<>());
    }

    private boolean containsString(BindingValue value, Set<BindingValue> visited) {
        if (!visited.add(value)) return false;
        switch (value.kind()) {
            case STRING:
                return true;
            case VALUE_CODEC:
                // Preserve helper eligibility for String codecs with prepared-name writers.
                return ops.supportsStringMember() && value.codecRawType() != null
                        && "java.lang.String".equals(value.codecRawType().toString());
            case ONE_OF:
                for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
                    if (subtype.compiled != null && containsString(subtype.compiled, visited)) return true;
                }
                return false;
            case POJO:
            case JOJO:
                for (BindingProperty property : value.properties()) {
                    if (containsString(property.value(), visited)) return true;
                }
                return false;
            case OPTIONAL:
            case ARRAY:
            case LIST:
            case SET:
                return containsString(value.elementValue(), visited);
            case MAP:
                return containsString(value.mapValue(), visited);
            default:
                return false;
        }
    }

    void registerStringHelpers(GeneratedClass generated) {
        generated.addHelper(stringHelper(), this::emitStringHelper);
        if (ops.supportsStringMember()) {
            String helper = stringMemberHelper();
            generated.addHelper(helper, out -> emitStringMemberHelper(out, helper));
        }
    }

    private void emitStringHelper(JavaWriter out) {
        ops.emitStringHelper(out, stringHelper());
    }

    private void emitStringMemberHelper(JavaWriter out, String helper) {
        ops.emitStringMemberHelper(out, helper, includeNulls);
    }

    static String propertyExpression(BindingProperty property, String owner) {
        return property.constantString() == null
                ? NodeReadEmitter.property(property.access(), owner)
                : JavaWriter.stringLiteral(property.constantString());
    }

    /** Preserves logical-wrapper helper eligibility and whole-root fallback. */
    boolean requiresWriteHelper(BindingValue value) {
        return ops.directOutput() || fullyConcreteGraph(value, new HashSet<>())
                || containsAdaptedValue(value, new HashSet<>());
    }

    /** Logical wrappers may need helpers for adapted descendants. */
    private boolean containsAdaptedValue(BindingValue value, Set<BindingValue> visited) {
        if (!visited.add(value)) return false;
        switch (value.kind()) {
            case OPTIONAL:
            case VALUE_CODEC:
            case ONE_OF:
            case JOJO:
            case JSON_OBJECT:
            case JSON_ARRAY:
                return true;
            case POJO:
                for (BindingProperty property : value.properties()) {
                    if (containsAdaptedValue(property.value(), visited)) return true;
                }
                return false;
            case LIST:
            case SET:
                return containsAdaptedValue(value.elementValue(), visited);
            case MAP:
                return containsAdaptedValue(value.mapValue(), visited);
            default:
                return false;
        }
    }

    private boolean fullyConcreteGraph(BindingValue value, Set<BindingValue> visited) {
        if (!visited.add(value)) return true;
        switch (value.kind()) {
            case RUNTIME:
            case ONE_OF:
            case NUMBER:
            case VALUE_CODEC:
            case JOJO:
            case JSON_OBJECT:
            case JSON_ARRAY:
                return false;
            case POJO:
                for (BindingProperty p : value.properties()) {
                    if (!fullyConcreteGraph(p.value(), visited)) return false;
                }
                return true;
            case OPTIONAL:
            case LIST:
            case SET:
                return fullyConcreteGraph(value.elementValue(), visited);
            case MAP:
                return fullyConcreteGraph(value.mapValue(), visited);
            default:
                return true;
        }
    }
}
