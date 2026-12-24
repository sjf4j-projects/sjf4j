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

class NativeReadOperationsTest {

    @Test
    void logicalCursorExpressions() {
        NativeReadOperations reads = NativeReadOperations.forBackend(Backend.JACKSON2);
        assertEquals("p.peek()", reads.peek("p"));
        assertEquals("p.readIfNull()", reads.readIfNull("p"));
        assertEquals("p.nextName()", reads.nextName("p"));
        assertEquals("p.currentName()", reads.currentName("p"));
        assertEquals("p.readRaw()", reads.readRaw("p"));
        assertEquals("p.readRawObject()", reads.readRawObject("p"));
        assertEquals("p.readRawArray()", reads.readRawArray("p"));
        assertEquals("parser.nextNameMatch(matcher, 0)", reads.logicalNameMatch("matcher", "0"));
        assertEquals("parser.nextNameMatch(matcher)", reads.logicalNameMatch("matcher", null));
        assertFalse(reads.packedNames());
        assertFalse(reads.nativeEnums());
    }

    @Test
    void callerOwnsNullBranch() throws IOException {
        for (Backend backend : Arrays.asList(Backend.JACKSON2, Backend.JACKSON3, Backend.FASTJSON2)) {
            StringWriter source = new StringWriter();
            try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
                out.beginBlock("class Generated");
                out.beginBlock("void read()");
                NativeReadOperations.forBackend(backend).emitObjectStart(out, false, "return;");
                out.endBlock();
                out.endBlock();
            }
            assertTrue(source.toString().contains("return;"), backend.name());
            assertFalse(source.toString().contains("return null;"), backend.name());
        }
    }

    @Test
    void packedNamesKeepOrderAndFallback() throws IOException {
        NativeReadOperations reads = NativeReadOperations.forBackend(Backend.FASTJSON2);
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
        NativeReadOperations nativeReads = NativeReadOperations.forBackend(Backend.JACKSON3).nativeOperations();
        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "example", "Generated")) {
            out.beginBlock("class Generated");
            out.beginBlock("void read()");
            nativeReads.emitObjectStart(out, false, "return;");
            nativeReads.emitMatchedNameLoopStart(out, "logicalMatcher", "nativeMatcher",
                    () -> {
                        out.line("unknown();");
                        return true;
                    });
            out.endBlock();
            out.endBlock();
            out.endBlock();
        }
        String generated = source.toString();
        assertTrue(generated.contains("parser.nextNameMatchAndToken(nativeMatcher)"));
        assertTrue(generated.contains("boolean nameMatched = nameIndex >= 0;"));
        assertTrue(generated.contains("if (!nameMatched)"));
        assertTrue(generated.contains("logicalMatcher.fallback(parser.currentName())"));
        assertTrue(generated.contains("unknown();"));
        assertTrue(generated.contains("return;"));
        assertFalse(generated.contains("return null;"));
    }

    @Test
    void discriminatorLoopsUseSelectedCursor() throws IOException {
        for (Backend backend : Arrays.asList(Backend.JACKSON2, Backend.JACKSON3, Backend.FASTJSON2)) {
            NativeReadOperations reads = NativeReadOperations.forBackend(backend);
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
        NativeReadOperations jackson = NativeReadOperations.forBackend(Backend.JACKSON2);
        assertFalse(jackson.nativeContainers());
        NativeReadOperations jackson2Native = jackson.nativeOperations();
        assertNotNull(jackson2Native);
        assertTrue(jackson2Native.nativeOnly());
        assertTrue(jackson2Native.usesExpectedNameMatch());
        assertEquals("parser.getIntValue()", jackson2Native.nativeCursorScalarRead("parser", Scalar.INT, true, false));
        assertEquals("org.sjf4j.backend.jackson2.binding.Jackson2NativeReadSupport.readChar(parser)",
                jackson2Native.nativeCursorScalarRead("parser", Scalar.CHARACTER, false, false));
        for (Backend backend : Backend.values()) {
            NativeReadOperations portable = NativeReadOperations.forBackend(backend,
                    org.sjf4j.annotation.binding.Implementation.PORTABLE);
            assertNull(portable, backend.name());
        }
        NativeReadOperations nativeReads = NativeReadOperations.forBackend(Backend.JACKSON3).nativeOperations();
        assertNotNull(nativeReads);
        assertTrue(nativeReads.nativeOnly());
        assertEquals("org.sjf4j.backend.jackson3.binding.Jackson3NativeReadSupport.readChar(parser)",
                nativeReads.nativeCursorScalarRead("parser", Scalar.CHARACTER, false, false));
        assertFalse(nativeReads.usesExpectedNameMatch());
        assertEquals("normal", jackson.arrayElementReadExpression(Scalar.STRING, false, "normal"));
        assertEquals("normal", jackson.arrayElementReadExpression(Scalar.INT, true, "normal"));
        assertEquals("parser.nextNameMatch(matcher, expectedNameIndex)", jackson.logicalNameMatch("matcher", "expectedNameIndex"));
        NativeReadOperations fastjson2 = NativeReadOperations.forBackend(Backend.FASTJSON2);
        assertTrue(fastjson2.nativeContainers());
        assertTrue(fastjson2.packedNames());
        assertTrue(fastjson2.nativeEnums());
        assertEquals("nativeParser.readInt32Value()", fastjson2.arrayElementReadExpression(Scalar.INT, true, "normal"));
        assertEquals("normal", fastjson2.arrayElementReadExpression(Scalar.INT, false, "normal"));
        assertEquals("normal", fastjson2.arrayElementReadExpression(null, false, "normal"));
        assertEquals("parser.getIntValue()", nativeReads.nativeCursorScalarRead("parser", Scalar.INT, true, false));
    }
}
