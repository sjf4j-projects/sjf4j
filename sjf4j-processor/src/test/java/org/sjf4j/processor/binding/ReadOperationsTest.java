package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.Scalar;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.io.StringWriter;
import java.io.IOException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import org.sjf4j.annotation.Backend;

import static org.junit.jupiter.api.Assertions.*;

class ReadOperationsTest {

    @Test
    void logicalScalars() {
        ReadOperations reads = ReadOperations.forBackend(Backend.SIMPLE);
        assertFalse(reads.nativeContainers());
        assertEquals("p.readIntValue()", reads.scalarRead("p", Scalar.INT, true, false));
        assertEquals("p.readInt()", reads.scalarRead("p", Scalar.INT, false, false));
        assertEquals("p.readNumberExact()", reads.scalarRead("p", Scalar.NUMBER, false, true));
        assertEquals("p.readCharValue()", reads.scalarRead("p", Scalar.CHARACTER, true, false));
        assertEquals("p.readString()", reads.scalarRead("p", Scalar.STRING, false, false));
        assertEquals("normal", reads.arrayElementReadExpression(Scalar.STRING, false, "normal"));
    }

    @Test
    void logicalCursorExpressions() {
        ReadOperations reads = ReadOperations.forBackend(Backend.SIMPLE);
        assertEquals("p.peek()", reads.peek("p"));
        assertEquals("p.readIfNull()", reads.readIfNull("p"));
        assertEquals("p.nextName()", reads.nextName("p"));
        assertEquals("p.currentName()", reads.currentName("p"));
        assertEquals("p.readRaw(config)", reads.readRaw("p", "config"));
        assertEquals("p.readRawObject(config)", reads.readRawObject("p", "config"));
        assertEquals("p.readRawArray(config)", reads.readRawArray("p", "config"));
        assertEquals("parser.nextNameMatch(matcher, 0)", reads.logicalNameMatch("matcher", "0"));
        assertEquals("parser.nextNameMatch(matcher)", reads.logicalNameMatch("matcher", null));
        assertFalse(reads.packedNames());
        assertFalse(reads.nativeEnums());
    }

    @Test
    void callerOwnsNullBranch() throws IOException {
        for (Backend backend : Arrays.asList(Backend.SIMPLE, Backend.JACKSON2, Backend.JACKSON3, Backend.FASTJSON2)) {
            StringWriter source = new StringWriter();
            try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
                out.beginBlock("class Generated");
                out.beginBlock("void read()");
                ReadOperations.forBackend(backend).emitObjectStart(out, false, "return;");
                out.endBlock();
                out.endBlock();
            }
            assertTrue(source.toString().contains("return;"), backend.name());
            assertFalse(source.toString().contains("return null;"), backend.name());
        }
    }

    @Test
    void packedNamesKeepOrderAndFallback() throws IOException {
        ReadOperations reads = ReadOperations.forBackend(Backend.FASTJSON2);
        StringWriter source = new StringWriter();
        List<Integer> matched = new ArrayList<>();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void read()");
            reads.emitPackedObjectLoopStart(out);
            reads.emitPackedNameDispatch(out, Arrays.asList("abcA", "abcB", "x", "你好", "id"), "littleEndian",
                    index -> {
                        matched.add(index);
                        out.line("read" + index + "();");
                    });
            out.line("fallback();");
            out.endBlock();
            out.endBlock();
            out.endBlock();
        }
        assertEquals(Arrays.asList(0, 1, 4), matched);
        String generated = source.toString();
        assertTrue(generated.contains("nativeParser.getRawInt()"));
        assertTrue(generated.contains("nativeParser.nextIfName4Match4("));
        assertTrue(generated.contains("nativeParser.nextIfName4Match2("));
        assertTrue(generated.contains("fallback();"));
        assertFalse(generated.contains("read2();"));
    }

    @Test
    void nativeJackson3MatcherAndNull() throws IOException {
        ReadOperations nativeReads = ReadOperations.forBackend(Backend.JACKSON3).nativeOperations();
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void read()");
            nativeReads.emitObjectStart(out, false, "return;");
            nativeReads.emitMatchedNameLoopStart(out, "logicalMatcher", "nativeMatcher",
                    () -> out.line("unknown();"));
            out.endBlock();
            out.endBlock();
            out.endBlock();
        }
        String generated = source.toString();
        assertTrue(generated.contains("logicalMatcher.fallback(parser.currentName())"));
        assertTrue(generated.contains("unknown();"));
        assertTrue(generated.contains("return;"));
        assertFalse(generated.contains("return null;"));
    }

    @Test
    void portableDiscriminatorUsesOrdinaryMemberNames() throws IOException {
        ReadOperations reads = ReadOperations.forBackend(Backend.SIMPLE);
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void read()");
            reads.emitDiscriminatorLoopStart(out, null, "kind", null);
            out.line("consume(name);");
            out.endBlock();
            out.endBlock();
            out.endBlock();
        }
        assertTrue(source.toString().contains("parser.nextName()"), source.toString());
        assertTrue(source.toString().contains("\"kind\".equals(name)"), source.toString());
        assertFalse(source.toString().contains("parser.currentName()"), source.toString());
    }

    @Test
    void discriminatorLoopsUseSelectedCursor() throws IOException {
        for (Backend backend : Arrays.asList(Backend.JACKSON2, Backend.JACKSON3, Backend.FASTJSON2)) {
            ReadOperations reads = ReadOperations.forBackend(backend);
            StringWriter source = new StringWriter();
            try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
                out.beginBlock("class Generated");
                out.beginBlock("void read()");
                reads.nativeOperations().emitDiscriminatorLoopStart(out, "matcher", "kind", "littleEndian");
                out.line("consume(nameIndex);");
                out.endBlock();
                out.endBlock();
                out.endBlock();
            }
            String generated = source.toString();
            assertTrue(generated.contains("consume(nameIndex)"), backend.name());
            if (backend == Backend.JACKSON2) {
                assertTrue(generated.contains("parser.nextFieldName(matcher.serializedName(0))"), generated);
            } else if (backend == Backend.JACKSON3) {
                assertTrue(generated.contains("parser.nextNameMatch(matcher.nativeMatcher())"), generated);
            } else {
                assertTrue(generated.contains("nativeParser.nextIfName4Match4("), generated);
                assertTrue(generated.contains("matcher.matchName(parser)"), generated);
            }
        }
    }

    @Test
    void nativeFastPaths() {
        ReadOperations jackson = ReadOperations.forBackend(Backend.JACKSON2);
        assertFalse(jackson.nativeContainers());
        ReadOperations jackson2Native = jackson.nativeOperations();
        assertNotNull(jackson2Native);
        assertTrue(jackson2Native.nativeOnly());
        assertTrue(jackson2Native.usesExpectedNameMatch());
        assertEquals("parser.getIntValue()", jackson2Native.scalarRead("parser", Scalar.INT, true, false));
        assertEquals("org.sjf4j.backend.jackson2.binding.Jackson2NativeReadSupport.readChar(parser)",
                jackson2Native.scalarRead("parser", Scalar.CHARACTER, false, false));
        for (Backend backend : Backend.values()) {
            ReadOperations portable = ReadOperations.forBackend(backend,
                    org.sjf4j.annotation.binding.Implementation.PORTABLE);
            assertNull(portable.nativeOperations(), backend.name());
            assertFalse(portable.nativeContainers(), backend.name());
            assertFalse(portable.packedNames(), backend.name());
            assertFalse(portable.nativeEnums(), backend.name());
        }
        ReadOperations nativeReads = ReadOperations.forBackend(Backend.JACKSON3).nativeOperations();
        assertNotNull(nativeReads);
        assertTrue(nativeReads.nativeOnly());
        assertEquals("org.sjf4j.backend.jackson3.binding.Jackson3NativeReadSupport.readChar(parser)",
                nativeReads.scalarRead("parser", Scalar.CHARACTER, false, false));
        assertFalse(nativeReads.usesExpectedNameMatch());
        assertEquals("normal", jackson.arrayElementReadExpression(Scalar.STRING, false, "normal"));
        assertEquals("normal", jackson.arrayElementReadExpression(Scalar.INT, true, "normal"));
        assertEquals("parser.nextNameMatch(matcher, expectedNameIndex)", jackson.logicalNameMatch("matcher", "expectedNameIndex"));
        ReadOperations fastjson2 = ReadOperations.forBackend(Backend.FASTJSON2);
        assertTrue(fastjson2.nativeContainers());
        assertTrue(fastjson2.packedNames());
        assertTrue(fastjson2.nativeEnums());
        assertEquals("nativeParser.readInt32Value()", fastjson2.arrayElementReadExpression(Scalar.INT, true, "normal"));
        assertEquals("normal", fastjson2.arrayElementReadExpression(Scalar.INT, false, "normal"));
        assertEquals("normal", fastjson2.arrayElementReadExpression(null, false, "normal"));
        assertEquals("parser.getIntValue()", nativeReads.scalarRead("parser", Scalar.INT, true, false));
    }
}
