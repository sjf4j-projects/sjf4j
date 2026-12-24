package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.streaming.TypeWriteSupport;
import org.sjf4j.processor.binding.jackson.JacksonWriteOperations;
import org.sjf4j.processor.binding.fastjson2.Fastjson2WriteOperations;
import org.sjf4j.processor.type.Scalar;

import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.binding.Implementation;

/** Binding-only native write strategies, including concrete wrapper optimizations. */
public abstract class NativeWriteOperations {

    static NativeWriteOperations forBackend(Backend backend) {
        return forBackend(backend, Implementation.NATIVE_FIRST);
    }

    static NativeWriteOperations forBackend(Backend backend, Implementation implementation) {
        if (implementation == Implementation.PORTABLE) return null;
        switch (backend) {
            case JACKSON2:
            case JACKSON3:
                return new JacksonWriteOperations(backend == Backend.JACKSON2);
            case FASTJSON2:
                return fastjson2(true);
            case JSONP:
                return new JsonpWriteOperations();
            default:
                return null;
        }
    }

    static NativeWriteOperations fastjson2(boolean utf8) {
        return new Fastjson2WriteOperations(utf8);
    }

    private final String compiledNameType;
    private final boolean nativeOutput;

    protected NativeWriteOperations(String compiledNameType, boolean nativeOutput) {
        this.compiledNameType = compiledNameType;
        this.nativeOutput = nativeOutput;
    }

    protected boolean characterBuffer() { return false; }

    /** Whether output must be accumulated before publishing to a caller-owned sink. */
    protected boolean bufferedOutput() { return false; }

    /** Selects the output mode; most backends share one strategy for all sinks. */
    protected NativeWriteOperations forOutput(boolean utf8) { return this; }

    /** A suffix for independently generated output-mode helpers and fields. */
    protected String modeSuffix() { return ""; }

    protected boolean encodedEnums() { return false; }

    /** Native helper nulls may use the native writer if it is already required. */
    protected void writeHelperNull(JavaWriter out, String generator, String nativeGenerator) {
        writeNull(out, nativeOutput && nativeGenerator != null ? nativeGenerator : generator);
    }

    /** Whether the native character conversion accepts a nullable value in a single call. */
    protected boolean nullableCharacter() { return false; }

    protected void writeNullableCharacter(JavaWriter out, String nativeGenerator, String expression) {
        throw new UnsupportedOperationException("No nullable character write");
    }

    protected boolean usesCompiledNames() { return compiledNameType != null; }
    protected final boolean nativeOutput() { return nativeOutput; }

    protected boolean explicitArraySeparators() { return false; }
    protected boolean supportsStringMember() { return false; }

    /** Whether nullable strings can be written directly without a generated helper. */
    protected boolean directStringWrite() { return false; }

    protected String compiledNameType() { return compiledNameType; }

    /** Buffered native output capabilities (used by Fastjson2). */
    protected String bufferedGeneratorType() {
        throw new UnsupportedOperationException("No buffered generator");
    }

    protected String createBufferedGenerator() {
        throw new UnsupportedOperationException("No buffered generator");
    }

    protected String supportsEncodedNames(String nativeGenerator) {
        throw new UnsupportedOperationException("No encoded-name guard");
    }

    protected void flushBufferedOutput(JavaWriter out, String nativeGenerator, String target) {
        throw new UnsupportedOperationException("No buffered output");
    }

    protected String bufferedResult(String generator) {
        throw new UnsupportedOperationException("No buffered output");
    }

    protected String nativeGeneratorType() {
        throw new UnsupportedOperationException("No native generator");
    }

    protected void emitNativeGenerator(JavaWriter out, String generator, String nativeGenerator) {
        out.line(nativeGeneratorType() + " " + nativeGenerator + " = " + generator + ".nativeGenerator();");
    }

    protected final void beginDocument(JavaWriter out, String generator) { call(out, generator, "beginDocument", ""); }
    protected final void endDocument(JavaWriter out, String generator) { call(out, generator, "endDocument", ""); }

    protected void beginObject(JavaWriter out) { call(out, "generator", "beginObject", ""); }
    protected void endObject(JavaWriter out) { call(out, "generator", "endObject", ""); }
    protected void beginArray(JavaWriter out) { call(out, "generator", "beginArray", ""); }
    protected void endArray(JavaWriter out) { call(out, "generator", "endArray", ""); }
    protected void writeNull(JavaWriter out) { writeNull(out, nativeOutput ? "nativeGenerator" : "generator"); }
    protected void writeNull(JavaWriter out, String generator) { call(out, generator, "writeNull", ""); }
    protected void writeName(JavaWriter out, String expression) { call(out, "generator", "writeName", expression); }

    /** Writes a declared name using caller-allocated encoded metadata if available. */
    protected void writeName(JavaWriter out, String name, String field) {
        writeName(out, field == null ? JavaWriter.stringLiteral(name) : field);
    }

    protected void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        throw new UnsupportedOperationException("No fused string member");
    }

    protected void beforeArrayElement(JavaWriter out, String ordinal) {}

    /** Emits a scalar through a backend-specific writer. */
    protected void writeScalar(JavaWriter out, String generator, String nativeGenerator,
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

    protected void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, generator, "writeStringValue", expression + ".name()");
    }

    protected void emitEnumField(JavaWriter out, String type, String field, String init) {
        throw new UnsupportedOperationException("No encoded enum");
    }

    protected void emitStringHelper(JavaWriter out, String helper) {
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

    protected void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        throw new UnsupportedOperationException("No fused string member");
    }

    /** Wrapper null writes remain valid even when the consumer uses native scalar operations. */
    protected final void writeLogicalNull(JavaWriter out, String generator) {
        call(out, generator, "writeNull", "");
    }

    /** Typed raw conversion fast path; null means use the generic raw writer. */
    protected String codecRawMethod(String raw, boolean nativeWriter) {
        return nativeWriter ? null : TypeWriteSupport.codecRawMethod(raw);
    }

    protected boolean nativeCodecWriter() { return false; }

    protected boolean nativeNumber() { return false; }

    /** Only the selected built-in codec may bypass its general streaming callback. */
    protected String nativeCodecConstant(TypePlan value) { return nativeCodecWriter() ? value.standardStringCodec() : null; }

    protected void writeNativeCodec(JavaWriter out, String nativeWriter, String constant, String expression) {
        throw new UnsupportedOperationException("No native codec");
    }


    protected String codecRawArgument(String raw) {
        return TypeWriteSupport.codecRawArgument(raw);
    }

    protected static void call(JavaWriter out, String generator, String method, String arguments) {
        out.line(generator + "." + method + "(" + arguments + ");");
    }
}
