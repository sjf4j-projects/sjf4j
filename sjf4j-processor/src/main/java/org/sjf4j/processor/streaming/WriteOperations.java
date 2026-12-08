package org.sjf4j.processor.streaming;

import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.annotation.binding.Backend;

/** Compile-time output instructions, independent of the consumer's structural plan. */
public class WriteOperations {

    public static WriteOperations forBackend(Backend backend) {
        switch (backend) {
            case JACKSON2:
            case JACKSON3:
                return new JacksonWriteOperations(backend == Backend.JACKSON2);
            case FASTJSON2:
                return fastjson2(true);
            case GSON:
            case JSONP:
                return new OtherNativeWriteOperations(backend == Backend.GSON);
            case SIMPLE:
                return new WriteOperations("org.sjf4j.binding.CompiledName", true);
            case SNAKE:
                return new WriteOperations("org.sjf4j.binding.CompiledName");
            default:
                return new WriteOperations(null);
        }
    }

    public static WriteOperations fastjson2(boolean utf8) {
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
    public boolean characterBuffer() { return characterBuffer; }

    /** Whether output must be accumulated before publishing to a caller-owned sink. */
    public boolean bufferedOutput() { return false; }

    /** Selects the output mode; most backends share one strategy for all sinks. */
    public WriteOperations forOutput(boolean utf8) { return this; }

    /** A suffix for independently generated output-mode helpers and fields. */
    public String modeSuffix() { return ""; }

    public boolean encodedEnums() { return false; }

    /** Native helper nulls may use the native writer if it is already required. */
    public void writeHelperNull(JavaWriter out, String generator, String nativeGenerator) {
        writeLogicalNull(out, generator);
    }

    /** Whether the native character conversion accepts a nullable value in a single call. */
    public boolean nullableCharacter() { return false; }

    public void writeNullableCharacter(JavaWriter out, String nativeGenerator, String expression) {
        throw new UnsupportedOperationException("No nullable character write");
    }

    public boolean usesCompiledNames() { return compiledNameType != null; }
    public boolean nativeOutput() { return false; }
    public boolean writesNullableValues() { return true; }
    public boolean indexedListTraversal() { return false; }
    public boolean explicitObjectSeparators() { return true; }
    public boolean explicitArraySeparators() { return true; }
    public boolean supportsStringMember() { return false; }

    public void emitCompiledName(JavaWriter out, String field, String name) {
        if (!usesCompiledNames()) throw new UnsupportedOperationException("No compiled names");
        out.line("private static final " + compiledNameType + " " + field + " = new "
                + compiledNameType + "(" + JavaWriter.stringLiteral(name) + ");");
    }

    /** Buffered native output capabilities (used by Fastjson2). */
    public String bufferedGeneratorType() {
        throw new UnsupportedOperationException("No buffered generator");
    }

    public String createBufferedGenerator() {
        throw new UnsupportedOperationException("No buffered generator");
    }

    public String supportsEncodedNames(String nativeGenerator) {
        throw new UnsupportedOperationException("No encoded-name guard");
    }

    public void flushBufferedOutput(JavaWriter out, String nativeGenerator, String target) {
        throw new UnsupportedOperationException("No buffered output");
    }

    public String bufferedResult(String generator, boolean utf8) {
        throw new UnsupportedOperationException("No buffered output");
    }

    public String nativeGeneratorType() {
        throw new UnsupportedOperationException("No native generator");
    }

    public void emitNativeGenerator(JavaWriter out, String generator, String nativeGenerator) {
        out.line(nativeGeneratorType() + " " + nativeGenerator + " = " + generator + ".nativeGenerator();");
    }

    public final void start(JavaWriter out, String generator) { call(out, generator, "start", ""); }
    public final void end(JavaWriter out, String generator) { call(out, generator, "end", ""); }

    public void beginObject(JavaWriter out) { call(out, "generator", "beginObject", ""); }
    public void endObject(JavaWriter out) { call(out, "generator", "endObject", ""); }
    public void beginArray(JavaWriter out) { call(out, "generator", "beginArray", ""); }
    public void endArray(JavaWriter out) { call(out, "generator", "endArray", ""); }
    public void writeNull(JavaWriter out) { writeNull(out, "generator"); }
    public void writeNull(JavaWriter out, String generator) { call(out, generator, "writeNull", ""); }
    public void writeName(JavaWriter out, String expression) { call(out, "generator", "writeName", expression); }

    /** Writes a declared name using caller-allocated encoded metadata if available. */
    public void writeName(JavaWriter out, String name, String field) {
        writeName(out, field == null ? JavaWriter.stringLiteral(name) : field);
    }

    public void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        throw new UnsupportedOperationException("No fused string member");
    }

    public void beforeObjectMember(JavaWriter out, int ordinal) {
        if (ordinal > 0) call(out, "generator", "writeObjectSeparator", "");
    }

    public void beforeObjectMember(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        call(out, "generator", "writeObjectSeparator", "");
        out.endBlock();
    }

    public void beforeArrayElement(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        call(out, "generator", "writeArraySeparator", "");
        out.endBlock();
    }

    /** Writes a logical scalar or a non-null native scalar. */
    public void writeScalar(JavaWriter out, String generator, String nativeGenerator,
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

    public void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, generator, "writeStringValue", expression + ".name()");
    }

    public void emitEnumField(JavaWriter out, String type, String field, String init) {
        throw new UnsupportedOperationException("No encoded enum");
    }

    public void emitStringHelper(JavaWriter out, String helper) {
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

    public void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        throw new UnsupportedOperationException("No fused string member");
    }

    public final void writeRaw(JavaWriter out, String generator, String expression, String config) {
        call(out, generator, "writeRaw", expression + ", " + config);
    }

    public final void writeRuntimeValue(JavaWriter out, String generator, String expression, String config) {
        out.line("org.sjf4j.binding.StreamingIO.writeNode(" + generator + ", " + expression + ", " + config + ");");
    }

    /** Wrapper null writes remain valid even when the consumer uses native scalar operations. */
    public final void writeLogicalNull(JavaWriter out, String generator) {
        call(out, generator, "writeNull", "");
    }

    /** Typed raw conversion fast path; null means use the generic raw writer. */
    public String codecRawMethod(String raw, boolean nativeWriter) {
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

    public boolean nativeCodecWriter() { return false; }

    public String codecRawArgument(String raw, boolean nativeWriter) {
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

    public final void writeCodecRaw(JavaWriter out, String generator, String nativeWriter, String raw) {
        boolean useNative = nativeWriter != null;
        call(out, useNative ? nativeWriter : generator,
                codecRawMethod(raw, useNative), codecRawArgument(raw, useNative));
    }

    protected static void call(JavaWriter out, String generator, String method, String arguments) {
        out.line(generator + "." + method + "(" + arguments + ");");
    }
}
