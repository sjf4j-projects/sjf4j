package org.sjf4j.processor.binding;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.streaming.PortableWriteEmitter;
import org.sjf4j.processor.streaming.StreamingMetadataEmitter;
import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.Scalar;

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

    private final BindingBackendPlan backend;
    private final WriteOperations ops;
    private final PortableWriteEmitter portable;
    private final TypeNames names;
    private final BindingCompiler compiler;
    private final boolean includeNulls;
    private boolean byteOutput;
    private boolean characterOutput;

    private final Map<String, TypePlan> enumFields = new LinkedHashMap<>();

    WriteEmitter(CompilationContext context, BindingBackendPlan backend, TypeNames names, BindingCompiler compiler, boolean includeNulls) {
        this.backend = backend;
        this.ops = backend.writeOperations();
        this.portable = ops instanceof PortableWriteOperations
                ? new PortableWriteEmitter(context, names, backend.backend(), includeNulls) : null;
        this.names = names;
        this.compiler = compiler;
        this.includeNulls = includeNulls;
    }

    void registerEnums(TypePlan root) {
        if (!ops.encodedEnums()) return;
        Set<TypePlan> seen = Collections.newSetFromMap(
                new IdentityHashMap<>());
        registerEnums(root, seen);
    }

    private void registerEnums(TypePlan value, Set<TypePlan> seen) {
        if (value == null || !seen.add(value)
                || value.direction() != TypePlan.Direction.WRITE_TO) return;
        if (value.kind() == TypePlan.Kind.ENUM) {
            String type = value.type().toString();
            if (!enumFields.containsKey(type)) enumFields.put(type, value);
        }
        for (TypeProperty property : value.properties()) registerEnums(property.value(), seen);
        registerEnums(value.elementValue(), seen);
        registerEnums(value.mapValue(), seen);
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) registerEnums(subtype.compiled, seen);
    }

    private String enumField(TypePlan value, WriteOperations cursor) {
        if (!cursor.encodedEnums()) return null;
        if (!enumFields.containsKey(value.type().toString()))
            throw new IllegalStateException("Unregistered Enum: " + value.type());
        String mode = cursor.modeSuffix();
        return mode.isEmpty()
                ? names.enumField(value.type(), "encoded", TypeNames.fieldType(value.type()) + "_ENUM")
                : names.enumField(value.type(), "encoded:" + mode,
                        TypeNames.fieldType(value.type()) + "_ENUM_" + TypeNames.upperSnake(mode));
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

    void registerEnumFields(GeneratedClass generated) {
        for (TypePlan value : enumFields.values()) {
            if (ops.bufferedOutput()) {
                if (byteOutput) registerEnumField(generated, value, ops.forOutput(true));
                if (characterOutput) registerEnumField(generated, value, ops.forOutput(false));
            } else {
                registerEnumField(generated, value, ops);
            }
        }
    }

    private void registerEnumField(GeneratedClass generated, TypePlan value, WriteOperations cursor) {
        String mode = cursor.modeSuffix();
        String field = enumField(value, cursor);
        String init = names.enumHelper(value.type(), mode.isEmpty() ? "writeInit" : "init:" + mode,
                "init" + TypeNames.simpleType(value.type()) + mode + "Enum");
        generated.addHelper(field, out -> cursor.emitEnumField(out, value.type().toString(), field, init));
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

    void prepareCompiledNames(TypePlan value) {
        StreamingMetadataEmitter.prepareCompiledNames(names, value);
    }

    void registerCompiledNames(GeneratedClass generated, TypePlan value) {
        StreamingMetadataEmitter.registerCompiledNames(generated, names, value, ops.compiledNameType());
    }

    boolean registerPortable(GeneratedClass generated, TypePlan value) {
        if (portable == null) return false;
        portable.register(generated, value);
        return true;
    }

    String compiledNameField(TypePlan value, int index) {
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
                emitStringMethod(out, compiled, source, names);
                break;

            case BYTES:
                emitBytesMethod(out, compiled, source, names);
                break;

            case WRITER:
            case OUTPUT_STREAM:
                emitStreamMethod(out, compiled, source,
                        BindingSource.parameterName(plan, 1), names);
                break;

            default:
                throw new AssertionError(plan.writeOutput());
        }

        BindingSource.endOverride(out, plan);
    }

    private void emitStringMethod(JavaWriter out, BindingCompiler.CompiledMethod compiled, String source,
                                  NameAllocator names) {
        String output = names.newName("output");
        String generator = names.newName("generator");

        out.line("org.sjf4j.binding.PooledStringWriter " + output
                + " = new org.sjf4j.binding.PooledStringWriter();");
        out.beginBlock("try");
        out.beginBlock("try (" + backend.generatorType() + " " + generator
                + " = this.binder.createGenerator(" + output + "))");
        emitWriteBody(out, compiled, source, generator, names);
        out.endBlock();
        out.line("return " + output + ".toString();");
        out.endBlock();
        out.beginBlock("finally");
        out.line(output + ".recycle();");
        out.endBlock();
    }

    private void emitBytesMethod(JavaWriter out, BindingCompiler.CompiledMethod compiled, String source,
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
        emitWriteBody(out, compiled, source, generator, names);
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

    private void emitStreamMethod(JavaWriter out, BindingCompiler.CompiledMethod compiled, String source,
                                  String output, NameAllocator names) {
        String generator = names.newName("generator");

        out.beginBlock("try (" + backend.generatorType() + " " + generator
                + " = this.binder.createGenerator(" + output + "))");
        emitWriteBody(out, compiled, source, generator, names);
        out.endBlock();
    }

    private void emitWriteBody(JavaWriter out, BindingCompiler.CompiledMethod compiled, String source,
                               String generator, NameAllocator names) {
        TypePlan value = compiled.value();
        ops.start(out, generator);

        // A root codec owns its raw representation; its raw writer applies
        // the configured null policy. Other streaming-only roots retain the
        // existing whole-root fallback rules.
        if (compiled.writeRuntimeRoot()) {
            writeRuntimeValue(out, generator, source);
        } else if (portable != null) {
            portable.writeValue(out, value, source, generator, names.newName("item"), false);
        } else {
            String nativeGenerator = null;
            String item = "item";
            if (ops.nativeOutput() && (value.helperRequired()
                    ? compiler.writeHelper(value) && StructuralWriteEmitter.needsNativeGenerator(value)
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
    private void emitBufferedMethod(JavaWriter out, TypePlan value, String source, String target,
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

    void registerHelpers(GeneratedClass generated, TypePlan value) {
        if (ops.bufferedOutput()) {
            if (byteOutput) registerHelper(generated, value, ops.forOutput(true));
            if (characterOutput) registerHelper(generated, value, ops.forOutput(false));
        } else {
            registerHelper(generated, value, ops);
        }
    }

    private void registerHelper(GeneratedClass generated, TypePlan value, WriteOperations cursor) {
        generated.addHelper(helperName(value, cursor), out -> emitHelper(out, value, cursor));
    }

    private String helperName(TypePlan value, WriteOperations cursor) {
        String mode = cursor.modeSuffix();
        return mode.isEmpty() ? names.primaryHelper(value)
                : names.helper(value, "write:" + mode, "write" + NameHints.type(value.type()) + mode);
    }

    private void emitHelper(JavaWriter out, TypePlan value, WriteOperations cursor) {
        String generatorType = cursor.bufferedOutput() ? cursor.bufferedGeneratorType() : backend.generatorType();
        boolean nativeHelper = cursor.nativeOutput() && StructuralWriteEmitter.needsNativeGenerator(value);
        out.beginBlock("private void " + helperName(value, cursor) + "(" + generatorType + " generator, "
                + (nativeHelper ? cursor.nativeGeneratorType() + " nativeGenerator, " : "")
                + value.type() + " value) throws java.io.IOException");
        if (value.kind() == TypePlan.Kind.OPTIONAL) {
            emitOptional(out, value, cursor);
            out.endBlock();
            return;
        }
        if (!cursor.nativeOutput() && !cursor.directOutput() && value.kind() != TypePlan.Kind.JSON_OBJECT
                && value.kind() != TypePlan.Kind.JSON_ARRAY) {
            out.beginBlock("if (value == null)");
            cursor.writeNull(out);
            out.line("return;");
            out.endBlock();
        }
        new StructuralWriteEmitter(this, cursor, names).emitHelperBody(out, value);
        out.endBlock();
    }

    void writeValue(JavaWriter out, TypePlan value, String expression, WriteOperations cursor) {
        emitValue(out, value, expression, "generator", "nativeGenerator", "item", cursor, false);
    }

    void writeNonNullValue(JavaWriter out, TypePlan value, String expression, WriteOperations cursor) {
        // Direct structural writers can use the proven non-null value.
        emitValue(out, value, expression, "generator", "nativeGenerator", "item", cursor, cursor.directOutput());
    }

    /** Shared leaf and helper dispatch. All decisions are made during annotation processing. */
    private void emitValue(JavaWriter out, TypePlan value, String expression, String generator,
                           String nativeGenerator, String item, WriteOperations cursor, boolean knownNonNull) {
        if (value.kind() == TypePlan.Kind.OPTIONAL) {
            emitHelperCall(out, value, expression, generator, nativeGenerator, cursor);
            return;
        }
        if (value.helperRequired()) {
            if (!compiler.writeHelper(value)) {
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
        boolean enumeration = value.kind() == TypePlan.Kind.ENUM;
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

    private void emitHelperCall(JavaWriter out, TypePlan value, String expression, String generator,
                                String nativeGenerator, WriteOperations cursor) {
        boolean nativeHelper = cursor.nativeOutput() && StructuralWriteEmitter.needsNativeGenerator(value);
        out.line(helperName(value, cursor) + "(" + generator + ", "
                + (nativeHelper ? nativeGenerator + ", " : "") + expression + ");");
    }

    /** Writes one wrapper layer, preserving null at roots and array positions. */
    private void emitOptional(JavaWriter out, TypePlan value, WriteOperations cursor) {
        out.beginBlock("if (!" + OptionalEmitter.isPresent(value.optionalKind(), "value", false) + ")");
        cursor.writeNull(out);
        out.line("return;");
        out.endBlock();
        emitValue(out, value.elementValue(), OptionalEmitter.get(value.optionalKind(), "value"),
                "generator", "nativeGenerator", "item", cursor, true);
    }

    /** Omit an entire member if any declared wrapper layer is empty. */
    void writeOptionalMember(JavaWriter out, TypePlan value, String expression,
                             WriteOperations cursor, NameAllocator locals, Runnable writeName) {
        String local = locals.newName("optional");
        out.line(value.type() + " " + local + " = " + expression + ";");
        out.beginBlock("if (" + OptionalEmitter.isPresent(value.optionalKind(), local, false) + ")");
        TypePlan child = value.elementValue();
        String content = OptionalEmitter.get(value.optionalKind(), local);
        if (child.kind() == TypePlan.Kind.OPTIONAL) {
            writeOptionalMember(out, child, content, cursor, locals, writeName);
        } else if (child.kind() == TypePlan.Kind.RUNTIME) {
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

    boolean needsStringHelper(TypePlan value) {
        return ops.directOutput()
                && value.direction() == TypePlan.Direction.WRITE_TO
                && containsString(value, new HashSet<>());
    }

    private boolean containsString(TypePlan value, Set<TypePlan> visited) {
        if (!visited.add(value)) return false;
        switch (value.kind()) {
            case STRING:
                return true;
            case VALUE_CODEC:
                // Preserve helper eligibility for String codecs with prepared-name writers.
                return ops.supportsStringMember() && value.codecRawType() != null
                        && "java.lang.String".equals(value.codecRawType().toString());
            case ONE_OF:
                for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) {
                    if (subtype.compiled != null && containsString(subtype.compiled, visited)) return true;
                }
                return false;
            case POJO:
            case JOJO:
                for (TypeProperty property : value.properties()) {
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
        if (portable != null) {
            portable.registerStringHelper(generated);
            return;
        }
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

    static String propertyExpression(TypeProperty property, String owner) {
        return property.constantString() == null
                ? NodeReadEmitter.property(property.access(), owner)
                : JavaWriter.stringLiteral(property.constantString());
    }


}
