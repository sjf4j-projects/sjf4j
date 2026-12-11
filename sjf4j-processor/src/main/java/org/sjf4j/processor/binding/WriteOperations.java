package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.Implementation;

/** Binding-only logical and backend-specialized write code generation strategies. */
class WriteOperations {

    static WriteOperations forBackend(Backend backend) {
        return forBackend(backend, Implementation.NATIVE_FIRST);
    }

    static WriteOperations forBackend(Backend backend, Implementation implementation) {
        if (implementation == Implementation.PORTABLE) {
            return new PortableWriteOperations(backend);
        }
        switch (backend) {
            case JACKSON2:
            case JACKSON3:
                return new JacksonWriteOperations(backend == Backend.JACKSON2);
            case FASTJSON2:
                return fastjson2(true);
            case GSON:
                return new PortableWriteOperations(backend);
            case JSONP:
                return new JsonpWriteOperations();
            case SIMPLE:
                return new WriteOperations("org.sjf4j.binding.CompiledName", true);
            case SNAKE:
                return new WriteOperations("org.sjf4j.binding.CompiledName");
            default:
                return new WriteOperations(null);
        }
    }

    static WriteOperations fastjson2(boolean utf8) {
        return new Fastjson2WriteOperations(utf8);
    }

    private final String compiledNameType;
    private final boolean characterBuffer;

    WriteOperations(String compiledNameType) {
        this(compiledNameType, false);
    }

    WriteOperations(String compiledNameType, boolean characterBuffer) {
        this.compiledNameType = compiledNameType;
        this.characterBuffer = characterBuffer;
    }

    /** Whether byte output is cheaper through a character buffer. */
    boolean characterBuffer() { return characterBuffer; }

    /** Whether output must be accumulated before publishing to a caller-owned sink. */
    boolean bufferedOutput() { return false; }

    /** Selects the output mode; most backends share one strategy for all sinks. */
    WriteOperations forOutput(boolean utf8) { return this; }

    /** A suffix for independently generated output-mode helpers and fields. */
    String modeSuffix() { return ""; }

    boolean encodedEnums() { return false; }

    /** Native helper nulls may use the native writer if it is already required. */
    void writeHelperNull(JavaWriter out, String generator, String nativeGenerator) {
        writeLogicalNull(out, generator);
    }

    /** Whether the native character conversion accepts a nullable value in a single call. */
    boolean nullableCharacter() { return false; }

    void writeNullableCharacter(JavaWriter out, String nativeGenerator, String expression) {
        throw new UnsupportedOperationException("No nullable character write");
    }

    boolean usesCompiledNames() { return compiledNameType != null; }
    boolean nativeOutput() { return false; }

    /** Whether the backend supports direct compiled structural writes independent of native access. */
    boolean directOutput() { return nativeOutput(); }
    boolean writesNullableValues() { return true; }
    boolean indexedListTraversal() { return false; }
    boolean explicitObjectSeparators() { return true; }
    boolean explicitArraySeparators() { return true; }
    boolean supportsStringMember() { return false; }

    void emitCompiledName(JavaWriter out, String field, String name) {
        if (!usesCompiledNames()) throw new UnsupportedOperationException("No compiled names");
        out.line("private static final " + compiledNameType + " " + field + " = new "
                + compiledNameType + "(" + JavaWriter.stringLiteral(name) + ");");
    }

    /** Buffered native output capabilities (used by Fastjson2). */
    String bufferedGeneratorType() {
        throw new UnsupportedOperationException("No buffered generator");
    }

    String createBufferedGenerator() {
        throw new UnsupportedOperationException("No buffered generator");
    }

    String supportsEncodedNames(String nativeGenerator) {
        throw new UnsupportedOperationException("No encoded-name guard");
    }

    void flushBufferedOutput(JavaWriter out, String nativeGenerator, String target) {
        throw new UnsupportedOperationException("No buffered output");
    }

    String bufferedResult(String generator) {
        throw new UnsupportedOperationException("No buffered output");
    }

    String nativeGeneratorType() {
        throw new UnsupportedOperationException("No native generator");
    }

    void emitNativeGenerator(JavaWriter out, String generator, String nativeGenerator) {
        out.line(nativeGeneratorType() + " " + nativeGenerator + " = " + generator + ".nativeGenerator();");
    }

    final void start(JavaWriter out, String generator) { call(out, generator, "start", ""); }
    final void end(JavaWriter out, String generator) { call(out, generator, "end", ""); }

    void beginObject(JavaWriter out) { call(out, "generator", "beginObject", ""); }
    void endObject(JavaWriter out) { call(out, "generator", "endObject", ""); }
    void beginArray(JavaWriter out) { call(out, "generator", "beginArray", ""); }
    void endArray(JavaWriter out) { call(out, "generator", "endArray", ""); }
    void writeNull(JavaWriter out) { writeNull(out, "generator"); }
    void writeNull(JavaWriter out, String generator) { call(out, generator, "writeNull", ""); }
    void writeName(JavaWriter out, String expression) { call(out, "generator", "writeName", expression); }

    /** Writes a declared name using caller-allocated encoded metadata if available. */
    void writeName(JavaWriter out, String name, String field) {
        writeName(out, field == null ? JavaWriter.stringLiteral(name) : field);
    }

    void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        throw new UnsupportedOperationException("No fused string member");
    }

    void beforeObjectMember(JavaWriter out, int ordinal) {
        if (ordinal > 0) call(out, "generator", "writeObjectSeparator", "");
    }

    void beforeObjectMember(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        call(out, "generator", "writeObjectSeparator", "");
        out.endBlock();
    }

    void beforeArrayElement(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        call(out, "generator", "writeArraySeparator", "");
        out.endBlock();
    }

    /** Writes a portable scalar or a non-null native scalar. */
    void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                            Scalar scalar, boolean primitive, String expression) {
        String suffix = scalar.suffix;
        switch (scalar) {
            case STRING:
            case NUMBER:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                break;
            default:
                if (primitive) suffix += "Value";
        }
        call(out, generator, "write" + suffix, expression);
    }

    void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, generator, "writeStringValue", expression + ".name()");
    }

    void emitEnumField(JavaWriter out, String type, String field, String init) {
        throw new UnsupportedOperationException("No encoded enum");
    }

    void emitStringHelper(JavaWriter out, String helper) {
        out.beginBlock("private static void " + helper + "(" + nativeGeneratorType()
                + " nativeGenerator, String value) throws java.io.IOException");
        out.beginBlock("if (value == null)");
        writeNull(out, "nativeGenerator");
        out.endBlock(" else {");
        out.indent();
        writeScalar(out, "generator", "nativeGenerator", Scalar.STRING, false, "value");
        out.endBlock();
        out.endBlock();
    }

    void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        throw new UnsupportedOperationException("No fused string member");
    }

    final void writeRaw(JavaWriter out, String generator, String expression, String config) {
        call(out, generator, "writeRaw", expression + ", " + config);
    }

    /** Wrapper null writes remain valid even when the consumer uses native scalar operations. */
    final void writeLogicalNull(JavaWriter out, String generator) {
        call(out, generator, "writeNull", "");
    }

    /** Typed raw conversion fast path; null means use the generic raw writer. */
    String codecRawMethod(String raw, boolean nativeWriter) {
        if (nativeWriter) return null;
        switch (raw) {
            case "java.lang.String": return "writeStringValue";
            case "java.lang.Boolean": return "writeBooleanValue";
            case "java.lang.Byte": return "writeByteValue";
            case "java.lang.Short": return "writeShortValue";
            case "java.lang.Integer": return "writeIntValue";
            case "java.lang.Long": return "writeLongValue";
            case "java.lang.Float": return "writeFloatValue";
            case "java.lang.Double": return "writeDoubleValue";
            case "java.math.BigInteger": return "writeBigIntegerValue";
            case "java.math.BigDecimal": return "writeBigDecimalValue";
            case "java.lang.Number": return "writeNumberValue";
            default: return null;
        }
    }

    boolean nativeCodecWriter() { return false; }

    boolean nativeNumber() { return false; }

    /** Only the selected built-in codec may bypass its general streaming callback. */
    String nativeCodecConstant(BindingValue value) { return null; }

    void writeNativeCodec(JavaWriter out, String nativeWriter, String constant, String expression) {
        throw new UnsupportedOperationException("No native codec");
    }

    static String standardStringCodec(BindingValue value) {
        if (value.valuePattern() != null) return null;
        String format = value.valueFormat();
        if ("java.util.UUID".equals(value.type().toString())) {
            return format == null || "standard".equals(format) ? "UUID_CODEC" : null;
        }
        if (format != null && !"iso".equals(format)) return null;
        switch (value.type().toString()) {
            case "java.time.LocalDate": return "LOCAL_DATE";
            case "java.time.LocalTime": return "LOCAL_TIME";
            case "java.time.LocalDateTime": return "LOCAL_DATE_TIME";
            case "java.time.OffsetDateTime": return "OFFSET_DATE_TIME";
            case "java.time.OffsetTime": return "OFFSET_TIME";
            case "java.time.ZonedDateTime": return "ZONED_DATE_TIME";
            case "java.time.Instant": return "INSTANT_STR";
            default: return null;
        }
    }

    String codecRawArgument(String raw) {
        String value = "((" + raw + ") rawValue)";
        switch (raw) {
            case "java.lang.Byte": return value + ".byteValue()";
            case "java.lang.Short": return value + ".shortValue()";
            case "java.lang.Integer": return value + ".intValue()";
            case "java.lang.Long": return value + ".longValue()";
            case "java.lang.Float": return value + ".floatValue()";
            case "java.lang.Double": return value + ".doubleValue()";
            case "java.lang.Boolean": return value + ".booleanValue()";
            default: return value;
        }
    }

    final void writeCodecRaw(JavaWriter out, String generator, String nativeWriter, String raw) {
        boolean useNative = nativeWriter != null;
        call(out, useNative ? nativeWriter : generator,
                codecRawMethod(raw, useNative), codecRawArgument(raw));
    }

    protected static void call(JavaWriter out, String generator, String method, String arguments) {
        out.line(generator + "." + method + "(" + arguments + ");");
    }
}
