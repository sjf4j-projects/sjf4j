package org.sjf4j.processor.binding.jackson;

import org.sjf4j.processor.binding.NativeReadOperations;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.Scalar;

import org.sjf4j.JsonType;
import org.sjf4j.processor.code.JavaWriter;

import java.util.function.BooleanSupplier;

/** Cursor operations for generated helpers that own a native Jackson parser. */
public final class JacksonNativeReadOperations extends NativeReadOperations {

    private static final String MATCHER = "tools.jackson.core.sym.PropertyNameMatcher";
    private final boolean jackson2;
    private final boolean characterInput;
    private final String tokenType;
    private final String nameToken;
    private final String supportType;

    JacksonNativeReadOperations(boolean jackson2) {
        this(jackson2, false);
    }

    public JacksonNativeReadOperations(boolean jackson2, boolean characterInput) {
        this.jackson2 = jackson2;
        this.characterInput = characterInput;
        tokenType = jackson2 ? "com.fasterxml.jackson.core.JsonToken" : "tools.jackson.core.JsonToken";
        nameToken = jackson2 ? "FIELD_NAME" : "PROPERTY_NAME";
        supportType = jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2NativeReadSupport"
                : "org.sjf4j.backend.jackson3.binding.Jackson3NativeReadSupport";
    }

    @Override
    protected boolean nativeOnly() {
        return true;
    }

    @Override
    protected boolean nativeContainers() {
        return true;
    }

    @Override
    public boolean usesNameMatcher() {
        return true;
    }

    @Override
    public boolean usesExpectedNameMatch() {
        return jackson2;
    }

    @Override protected boolean nativeEnums() { return true; }

    @Override protected String nativeEnumRead(TypePlan value, String parser) {
        return supportType + ".readEnum(" + parser + ", " + value.type() + ".class)";
    }

    @Override protected String nativeCodecRead(TypePlan value, String parser) {
        String method;
        switch (nativeCodecConstant(value)) {
            case "UUID_CODEC": method = "readUuid"; break;
            case "LOCAL_DATE": method = "readLocalDate"; break;
            case "LOCAL_TIME": method = "readLocalTime"; break;
            case "LOCAL_DATE_TIME": method = "readLocalDateTime"; break;
            case "OFFSET_DATE_TIME": method = "readOffsetDateTime"; break;
            case "OFFSET_TIME": method = "readOffsetTime"; break;
            case "ZONED_DATE_TIME": method = "readZonedDateTime"; break;
            case "INSTANT_STR": method = "readInstant"; break;
            default: throw new AssertionError(value.type());
        }
        return supportType + "." + method + "(" + parser + ")";
    }

    @Override protected String nativeRawRead(String parser, TypePlan.Kind kind, boolean exactNumbers) {
        String method;
        switch (kind) {
            case RAW_MAP: method = "readRawObject"; break;
            case RAW_LIST: method = "readRawArray"; break;
            case RUNTIME: method = "readRaw"; break;
            default: throw new AssertionError(kind);
        }
        return supportType + "." + method + "(" + parser + ", " + exactNumbers + ")";
    }

    @Override protected void emitNativeMapLoopStart(JavaWriter out, String name) {
        out.beginBlock("while (true)");
        out.line("String " + name + " = parser." + (jackson2 ? "nextFieldName" : "nextName") + "();");
        out.beginBlock("if (" + name + " == null)");
        out.line("if (parser.currentToken() == " + tokenType + ".END_OBJECT) break;");
        out.line("throw new java.io.IOException(\"Expected map member name\");");
        out.endBlock();
        out.line("parser.nextToken();");
    }

    @Override protected void emitNativeRootValueStart(JavaWriter out, String parser) {
        out.beginBlock("if (" + parser + ".nextToken() == null)");
        out.line("throw new java.io.IOException(\"Expected root value\");");
        out.endBlock();
    }

    @Override
    protected void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) emitContainerStart(out, JsonType.OBJECT, onNull);
    }

    @Override
    protected void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) emitContainerStart(out, JsonType.ARRAY, onNull);
    }

    @Override
    protected void emitPropertyNullCheck(JavaWriter out, String onNull) {
        out.beginBlock("if (parser.currentToken() == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
    }

    /** Establishes the current native value before the consumer's null branch. */
    @Override
    protected void emitNullCheck(JavaWriter out, String onNull) {
        emitPendingToken(out);
        out.beginBlock("if (token == null || token == " + tokenType + ".END_OBJECT || token == " + tokenType + ".END_ARRAY)");
        out.line("throw new java.io.IOException(\"Expected value but was \" + token);");
        out.endBlock();
        out.beginBlock("if (token == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
    }

    private void emitPendingToken(JavaWriter out) {
        out.line(tokenType + " token = parser.currentToken();");
        out.beginBlock("if (token == null || token == " + tokenType + "." + nameToken + ")");
        out.line("token = parser.nextToken();");
        out.endBlock();
    }

    @Override
    protected void emitPeekType(JavaWriter out) {
        out.line("org.sjf4j.JsonType jsonType;");
        out.beginBlock("");
        emitPendingToken(out);
        out.line("if (token == null) throw new java.io.IOException(\"Expected value\");");
        out.beginBlock("switch (token)");
        out.line("case START_OBJECT: jsonType = org.sjf4j.JsonType.OBJECT; break;");
        out.line("case START_ARRAY: jsonType = org.sjf4j.JsonType.ARRAY; break;");
        out.line("case VALUE_STRING: jsonType = org.sjf4j.JsonType.STRING; break;");
        out.line("case VALUE_NUMBER_INT: case VALUE_NUMBER_FLOAT: jsonType = org.sjf4j.JsonType.NUMBER; break;");
        out.line("case VALUE_TRUE: case VALUE_FALSE: jsonType = org.sjf4j.JsonType.BOOLEAN; break;");
        out.line("case VALUE_NULL: jsonType = org.sjf4j.JsonType.NULL; break;");
        out.line("default: throw new java.io.IOException(\"Expected value but was \" + token);");
        out.endBlock();
        out.endBlock();
    }

    /** Enters the requested native container or emits the caller's null branch. */
    private void emitContainerStart(JavaWriter out, JsonType type, String onNull) {
        String kind;
        switch (type) {
            case OBJECT: kind = "START_OBJECT"; break;
            case ARRAY: kind = "START_ARRAY"; break;
            default: throw new IllegalArgumentException("Not a container: " + type);
        }
        emitPendingToken(out);
        out.beginBlock("if (token == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
        out.beginBlock("if (token != " + tokenType + "." + kind + ")");
        out.line("throw new java.io.IOException(\"Expected " + kind + " but was \" + token);");
        out.endBlock();
    }

    /** Starts a native array loop and rejects unexpected EOF. */
    @Override
    protected void emitArrayLoopStart(JavaWriter out) {
        out.line(tokenType + " elementToken;");
        out.beginBlock("while ((elementToken = parser.nextToken()) != " + tokenType + ".END_ARRAY)");
        out.beginBlock("if (elementToken == null)");
        out.line("throw new java.io.IOException(\"Unexpected EOF in array\");");
        out.endBlock();
    }

    /** Concrete parser type for a fully native helper. */
    @Override
    protected String nativeParserType() {
        return jackson2 ? "com.fasterxml.jackson.core.JsonParser" : "tools.jackson.core.JsonParser";
    }

    @Override
    protected String nativeParser(String wrapper) {
        return wrapper + ".nativeParser()";
    }

    @Override
    protected boolean hasSeparateNativeMatcher() {
        return !jackson2;
    }

    /** Jackson 3 caches its distinct native matcher; Jackson 2 uses the prepared matcher directly. */
    @Override
    protected void emitNativeMatcherField(JavaWriter out, String field, String logicalMatcher) {
        out.line("private static final " + MATCHER + " "
                + field + " = " + logicalMatcher + ".nativeMatcher();");
    }

    /** Begins a native name loop with a pending value, including alias resolution and unknown-name skip. */
    @Override
    protected void emitMatchedNameLoopStart(JavaWriter out, String logicalMatcher, String nativeMatcher,
                                         BooleanSupplier unknownName) {
        if (jackson2) {
            emitJackson2NameLoop(out, nativeMatcher, unknownName);
            return;
        }
        if (characterInput) out.line("int expectedNameIndex = 0;");
        out.line("int nameIndex;");
        out.beginBlock("while (true)");
        if (characterInput) {
            // Probe the ordered prefix only; after the first miss, use the
            // normal matcher for the remainder of this object.
            out.beginBlock("if (expectedNameIndex < " + logicalMatcher + ".size())");
            out.beginBlock("if (parser.nextName("
                    + logicalMatcher + ".serializedName(expectedNameIndex)))");
            out.line("nameIndex = expectedNameIndex++;");
            out.endBlock(" else {");
            out.indent();
            out.line("expectedNameIndex = " + logicalMatcher + ".size();");
            out.line("nameIndex = parser.currentNameMatch(" + nativeMatcher + ");");
            out.endBlock();
            out.endBlock(" else {");
            out.indent();
            out.line("nameIndex = parser.nextNameMatch(" + nativeMatcher + ");");
            out.endBlock();
        } else if (fusedNameMatch()) {
            out.line("nameIndex = parser.nextNameMatchAndToken(" + nativeMatcher + ");");
            out.line("boolean nameMatched = nameIndex >= 0;");
        } else {
            out.line("nameIndex = parser.nextNameMatch(" + nativeMatcher + ");");
        }
        // Keep alias, unknown and invalid-token handling outside the successful match path.
        out.beginBlock("if (nameIndex < 0)");
        out.line("if (nameIndex == " + MATCHER + ".MATCH_END_OBJECT) break;");
        out.beginBlock("if (nameIndex != " + MATCHER + ".MATCH_UNKNOWN_NAME)");
        emitUnexpectedName(out);
        out.endBlock();
        out.line("nameIndex = " + logicalMatcher + ".fallback(parser.currentName());");
        out.beginBlock("if (nameIndex < 0)");
        out.line("parser.nextToken();");
        if (unknownName.getAsBoolean()) out.line("continue;");
        out.endBlock();
        out.endBlock();
        if (!jackson2 && !characterInput && fusedNameMatch()) {
            // A successful fused match already points at the value. Negative
            // results retain the old fallback/unknown-name cursor handling.
            out.beginBlock("if (!nameMatched)");
            out.line("parser.nextToken();");
            out.endBlock();
        } else {
            out.line("parser.nextToken();");
        }
    }

    private boolean fusedNameMatch() {
        return !jackson2 && !characterInput;
    }

    /** Probe the prepared discriminator on every member; a failed probe already advanced. */
    @Override
    protected void emitDiscriminatorLoopStart(JavaWriter out, String matcher, String key, String endianField) {
        if (!jackson2) {
            emitJackson3DiscriminatorLoop(out, matcher);
            return;
        }
        out.beginBlock("while (true)");
        out.line("int nameIndex;");
        out.beginBlock("if (parser.nextFieldName(" + matcher + ".serializedName(0)))");
        out.line("nameIndex = 0;");
        out.endBlock(" else {");
        out.indent();
        out.line(tokenType + " nameToken = parser.currentToken();");
        out.line("if (nameToken == " + tokenType + ".END_OBJECT) break;");
        out.beginBlock("if (nameToken != " + tokenType + ".FIELD_NAME)");
        out.line("throw new java.io.IOException(\"Expected discriminator field name but was \" + nameToken);");
        out.endBlock();
        out.line("nameIndex = " + matcher + ".fallback(parser.currentName());");
        out.endBlock();
        out.line("parser.nextToken();");
    }

    private void emitJackson3DiscriminatorLoop(JavaWriter out, String matcher) {
        out.beginBlock("while (true)");
        out.line("int nameIndex;");
        if (characterInput) {
            out.beginBlock("if (parser.nextName(" + matcher + ".serializedName(0)))");
            out.line("nameIndex = 0;");
            out.endBlock(" else {");
            out.indent();
            out.line("nameIndex = parser.currentNameMatch(" + matcher + ".nativeMatcher());");
            out.endBlock();
        } else {
            out.line("nameIndex = parser.nextNameMatch(" + matcher + ".nativeMatcher());");
        }
        out.beginBlock("if (nameIndex < 0)");
        out.line("if (nameIndex == " + MATCHER + ".MATCH_END_OBJECT) break;");
        out.beginBlock("if (nameIndex != " + MATCHER + ".MATCH_UNKNOWN_NAME)");
        emitUnexpectedName(out);
        out.endBlock();
        out.line("nameIndex = " + matcher + ".fallback(parser.currentName());");
        out.endBlock();
        out.line("parser.nextToken();");
    }

    /** Uses Jackson 2's prepared expected name, with a fallback for all other names. */
    private void emitJackson2NameLoop(JavaWriter out, String matcher, BooleanSupplier unknownName) {
        out.line("int expectedNameIndex = 0;");
        out.beginBlock("while (true)");
        out.line("int nameIndex;");
        out.beginBlock("if (expectedNameIndex < " + matcher + ".size() && parser.nextFieldName("
                + matcher + ".serializedName(expectedNameIndex)))");
        out.line("nameIndex = expectedNameIndex;");
        out.endBlock(" else {");
        out.indent();
        // A failed nextFieldName already advanced. Only advance when no expected name was available.
        out.beginBlock("if (expectedNameIndex >= " + matcher + ".size())");
        out.line("parser.nextToken();");
        out.endBlock();
        out.line(tokenType + " nameToken = parser.currentToken();");
        out.line("if (nameToken == " + tokenType + ".END_OBJECT) break;");
        out.beginBlock("if (nameToken != " + tokenType + ".FIELD_NAME)");
        out.line("throw new java.io.IOException(\"Expected field name but was \" + nameToken);");
        out.endBlock();
        out.line("nameIndex = " + matcher + ".fallback(parser.currentName());");
        out.endBlock();
        out.line("parser.nextToken();");
        out.beginBlock("if (nameIndex < 0)");
        if (unknownName.getAsBoolean()) out.line("continue;");
        out.endBlock();
    }

    /** Skips the current native value, including its descendants. */
    @Override
    protected void emitSkip(JavaWriter out, String parser) {
        out.line(parser + ".skipChildren();");
    }

    /** Emits the unexpected matcher result branch. */
    @Override
    protected void emitUnexpectedName(JavaWriter out) {
        out.line("throw new java.io.IOException(\"Unexpected property matcher result \" + nameIndex);");
    }

    /** Returns the native scalar expression for the current token. */
    @Override
    protected String nativeCursorScalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        String nullCheck = parser + ".currentToken() == " + tokenType + ".VALUE_NULL";
        switch (scalar) {
            case STRING:
                return supportType + ".readString(" + parser + ")";
            case CHARACTER:
                return supportType + (primitive ? ".readCharValue(" : ".readChar(") + parser + ")";
            case BYTE:
            case SHORT:
                String numeric = "org.sjf4j.util.Numbers.to" + (scalar == Scalar.BYTE ? "Byte" : "Short")
                        + "(" + parser + ".getNumberValue())";
                return primitive ? numeric : "(" + nullCheck + " ? null : " + numeric + ")";
            case NUMBER:
                return "(" + nullCheck + " ? null : " + parser
                        + (exactNumbers ? ".getNumberValueExact())" : ".getNumberValue())");
            case BIG_INTEGER:
                return "(" + nullCheck + " ? null : " + parser + ".getBigIntegerValue())";
            case BIG_DECIMAL:
                return "(" + nullCheck + " ? null : " + parser + ".getDecimalValue())";
            case BOOLEAN:
                return primitive ? parser + ".getBooleanValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getBooleanValue())";
            case INT:
                return primitive ? parser + ".getIntValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getIntValue())";
            case LONG:
                return primitive ? parser + ".getLongValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getLongValue())";
            case FLOAT:
                return primitive ? parser + ".getFloatValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getFloatValue())";
            case DOUBLE:
                return primitive ? parser + ".getDoubleValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getDoubleValue())";
            default:
                throw new AssertionError("Unsupported native Jackson scalar: " + scalar);
        }
    }
}
