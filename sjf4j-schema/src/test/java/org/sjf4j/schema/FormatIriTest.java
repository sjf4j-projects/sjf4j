package org.sjf4j.schema;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormatIriTest {

    @Test
    void privateUseCharactersAreAllowedOnlyInQuery() {
        String supplementaryPrivate = codePoint(0xF0000);
        String bmpPrivate = codePoint(0xE000);

        assertTrue(FormatUtil.validateIri("https://example.com/?q=" + supplementaryPrivate));
        assertTrue(FormatUtil.validateIriReference("?q=" + supplementaryPrivate));
        assertTrue(FormatUtil.validateIri("https://example.com/?q=" + bmpPrivate));

        assertFalse(FormatUtil.validateIri("https://example.com/#q=" + supplementaryPrivate));
        assertFalse(FormatUtil.validateIriReference("#q=" + supplementaryPrivate));
        assertFalse(FormatUtil.validateIri("https://example.com/#q=" + bmpPrivate));
        assertFalse(FormatUtil.validateIri("https://example.com/" + supplementaryPrivate));
        assertFalse(FormatUtil.validateIri("https://" + supplementaryPrivate + ".example/path"));
        assertFalse(FormatUtil.validateIri("https://user" + supplementaryPrivate + "@example.com/"));
    }

    @Test
    void ucscharIsAllowedAcrossIriComponents() {
        String supplementary = codePoint(0x10000);

        assertTrue(FormatUtil.validateIri("https://example.com/" + supplementary));
        assertTrue(FormatUtil.validateIri("https://example.com/?q=" + supplementary));
        assertTrue(FormatUtil.validateIri("https://example.com/#" + supplementary));
        assertTrue(FormatUtil.validateIriReference("/" + supplementary));
        assertTrue(FormatUtil.validateIri("https://example.com/" + codePoint(0xA0)));
        assertTrue(FormatUtil.validateIri("https://example.com/" + codePoint(0xD7FF)));
        assertTrue(FormatUtil.validateIri("https://example.com/" + codePoint(0xF900)));
        assertTrue(FormatUtil.validateIri("https://example.com/" + codePoint(0xFDCF)));
        assertTrue(FormatUtil.validateIri("https://example.com/" + codePoint(0xFDF0)));
        assertTrue(FormatUtil.validateIri("https://example.com/" + codePoint(0xFFEF)));
    }

    @Test
    void rejectsCodePointsOutsideRfc3987UcscharAndIprivate() {
        assertFalse(FormatUtil.validateIri("https://example.com/" + codePoint(0xD800)));
        assertFalse(FormatUtil.validateIri("https://example.com/" + codePoint(0xFDD0)));
        assertFalse(FormatUtil.validateIri("https://example.com/" + codePoint(0xFFF0)));
        assertFalse(FormatUtil.validateIri("https://example.com/" + codePoint(0x1FFFE)));
        assertFalse(FormatUtil.validateIri("https://example.com/?q=" + codePoint(0xF0000) + "#"
                + codePoint(0xF0000)));

        // An unpaired UTF-16 surrogate is not a Unicode scalar value.
        assertFalse(FormatUtil.validateIri("https://example.com/" + String.valueOf((char) 0xD800)));
    }

    @Test
    void iriStillRequiresAnAbsoluteReference() {
        assertFalse(FormatUtil.validateIri("?q=" + codePoint(0xF0000)));
        assertTrue(FormatUtil.validateIriReference("?q=" + codePoint(0xF0000)));
    }

    private static String codePoint(int codePoint) {
        return new String(Character.toChars(codePoint));
    }
}
