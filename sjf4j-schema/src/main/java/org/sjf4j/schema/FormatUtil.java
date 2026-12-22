package org.sjf4j.schema;

import com.ibm.icu.text.IDNA;
import org.sjf4j.util.Formats;

import java.net.IDN;
import java.net.URI;

final class FormatUtil {

    private static final IcuIdnaBridge ICU = IcuIdnaBridge.create();

    private FormatUtil() {
    }

    static boolean isIcu4jAvailable() {
        return ICU != null;
    }

    static boolean validateIri(String value) {
        return _validateIri(value, true);
    }

    static boolean validateIriReference(String value) {
        return _validateIri(value, false);
    }

    private static boolean _validateIri(String value, boolean requireAbsolute) {
        if (value == null || (requireAbsolute && value.isEmpty())) return false;
        // Every URI is also an IRI. Avoid unnecessary IDNA conversion of
        // valid ASCII reg-names, which need not be DNS hostnames (RFC 3986).
        if (_isAsciiOnly(value)) {
            return requireAbsolute ? validateUri(value) : validateUriReference(value);
        }
        if (!_isValidIriUnicode(value)) return false;
        try {
            // Internationalize only the host; the Java URI parser accepts
            // Unicode in path/query/fragment. Authority grammar is common to
            // RFC 3986 and RFC 3987, so reuse the same validation.
            String normalized = _encodeIriUnicode(convertIriToAscii(value));
            if (_isEmptyAuthorityAndPath(normalized, requireAbsolute)) return true;
            return _validateParsedUri(new URI(normalized), requireAbsolute, true);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks the RFC 3987 Unicode character classes before delegating the
     * URI structure and ASCII grammar to {@link java.net.URI}.
     *
     * <p>UCSCHAR is permitted in every IRI component. IPRIVATE is permitted
     * only in the query component (RFC 3987, sections 2.2 and 2.2.2).
     * Percent-encoded octets remain the URI parser's responsibility.
     */
    private static boolean _isValidIriUnicode(String value) {
        boolean query = false;
        boolean fragment = false;
        for (int i = 0; i < value.length();) {
            char ch = value.charAt(i);
            if (ch == '#') {
                fragment = true;
                query = false;
                i++;
                continue;
            }
            if (ch == '?' && !fragment) {
                query = true;
                i++;
                continue;
            }

            int cp = value.codePointAt(i);
            if (cp > 0x7f) {
                if (_isIPrivate(cp)) {
                    if (!query) return false;
                } else if (!_isUcsChar(cp)) {
                    return false;
                }
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    /**
     * Converts remaining non-ASCII IRI characters to their UTF-8 percent-encoded
     * form after IDNA has converted the internationalized host. This gives
     * {@link java.net.URI} an ASCII URI while preserving RFC 3987 validation.
     */
    private static String _encodeIriUnicode(String value) {
        StringBuilder result = null;
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            int count = Character.charCount(cp);
            if (cp <= 0x7f) {
                if (result != null) result.append(value, i, i + count);
            } else {
                if (result == null) {
                    result = new StringBuilder(value.length() + 16);
                    result.append(value, 0, i);
                }
                if (cp <= 0x7ff) {
                    result.append('%');
                    _appendHexByte(result, 0xC0 | (cp >> 6));
                    result.append('%');
                    _appendHexByte(result, 0x80 | (cp & 0x3F));
                } else if (cp <= 0xffff) {
                    result.append('%');
                    _appendHexByte(result, 0xE0 | (cp >> 12));
                    result.append('%');
                    _appendHexByte(result, 0x80 | ((cp >> 6) & 0x3F));
                    result.append('%');
                    _appendHexByte(result, 0x80 | (cp & 0x3F));
                } else {
                    result.append('%');
                    _appendHexByte(result, 0xF0 | (cp >> 18));
                    result.append('%');
                    _appendHexByte(result, 0x80 | ((cp >> 12) & 0x3F));
                    result.append('%');
                    _appendHexByte(result, 0x80 | ((cp >> 6) & 0x3F));
                    result.append('%');
                    _appendHexByte(result, 0x80 | (cp & 0x3F));
                }
            }
            i += count;
        }
        return result == null ? value : result.toString();
    }

    private static void _appendHexByte(StringBuilder result, int value) {
        result.append("0123456789ABCDEF".charAt((value >> 4) & 0x0F))
                .append("0123456789ABCDEF".charAt(value & 0x0F));
    }

    /** RFC 3987 UCSCHAR ranges (Appendix A), excluding private-use code points. */
    private static boolean _isUcsChar(int cp) {
        return (cp >= 0xA0 && cp <= 0xD7FF)
                || (cp >= 0xF900 && cp <= 0xFDCF)
                || (cp >= 0xFDF0 && cp <= 0xFFEF)
                || (cp >= 0x10000 && cp <= 0x1FFFD)
                || (cp >= 0x20000 && cp <= 0x2FFFD)
                || (cp >= 0x30000 && cp <= 0x3FFFD)
                || (cp >= 0x40000 && cp <= 0x4FFFD)
                || (cp >= 0x50000 && cp <= 0x5FFFD)
                || (cp >= 0x60000 && cp <= 0x6FFFD)
                || (cp >= 0x70000 && cp <= 0x7FFFD)
                || (cp >= 0x80000 && cp <= 0x8FFFD)
                || (cp >= 0x90000 && cp <= 0x9FFFD)
                || (cp >= 0xA0000 && cp <= 0xAFFFD)
                || (cp >= 0xB0000 && cp <= 0xBFFFD)
                || (cp >= 0xC0000 && cp <= 0xCFFFD)
                || (cp >= 0xD0000 && cp <= 0xDFFFD)
                || (cp >= 0xE1000 && cp <= 0xEFFFD);
    }

    /** RFC 3987 IPRIVATE ranges, valid only in the query component. */
    private static boolean _isIPrivate(int cp) {
        return (cp >= 0xE000 && cp <= 0xF8FF)
                || (cp >= 0xF0000 && cp <= 0xFFFFD)
                || (cp >= 0x100000 && cp <= 0x10FFFD);
    }

    static boolean validateUri(String value) {
        if (value == null || value.isEmpty() || !_isAsciiOnly(value)) return false;
        if (_isEmptyAuthorityAndPath(value, true)) return true;
        try {
            return validateUri(new URI(value), true);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean validateUriReference(String value) {
        if (value == null || !_isAsciiOnly(value)) return false;
        // java.net.URI rejects an empty authority without a following path,
        // query or fragment even though RFC 3986 permits it.
        if (_isEmptyAuthorityAndPath(value, false)) return true;
        try {
            return validateUri(new URI(value), false);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Validates an already parsed URI without reparsing its serialized value.
     * Keep the ASCII and authority rules identical to the string validator.
     */
    static boolean validateUri(URI uri, boolean requireAbsolute) {
        return _validateParsedUri(uri, requireAbsolute, true);
    }

    private static boolean _validateParsedUri(URI uri, boolean requireAbsolute, boolean asciiOnly) {
        if (uri == null) return false;
        String raw = uri.toString();
        return (!asciiOnly || _isAsciiOnly(raw))
                && (!requireAbsolute || uri.isAbsolute())
                && _hasValidUriAuthority(_rawUriAuthority(raw, uri));
    }

    static boolean validateHostname(String value, boolean allowUnicode) {
        if (value == null || value.isEmpty()) return false;
        String normalized = allowUnicode ? normalizeIdnHostnameSeparators(value) : value;
        if (normalized.isEmpty() || normalized.length() > 253 || normalized.startsWith(".") || normalized.endsWith(".")) return false;
        // Name conversion is required for Bidi rules that span labels. Label
        // conversion below remains necessary for length and A-label checks.
        boolean ascii = _isAsciiOnly(normalized);
        if (allowUnicode && ICU != null && !ascii && ICU.toAsciiName(normalized) == null) return false;
        if (ascii) return _validateAsciiHostname(normalized);
        String[] parts = normalized.split("\\.", -1);
        int asciiLength = 0;
        for (int i = 0; i < parts.length; i++) {
            String asciiLabel = _validatedHostnameAsciiLabel(parts[i], allowUnicode);
            if (asciiLabel == null || asciiLabel.isEmpty() || asciiLabel.length() > 63) return false;
            asciiLength += asciiLabel.length();
            if (i > 0) asciiLength++;
        }
        return asciiLength <= 253;
    }

    static String convertIriToAscii(String iri) {
        // An authority exists only after leading "//" or a valid scheme followed
        // immediately by "//". A later "://" in a relative path, query, or
        // fragment is ordinary content, never a hostname.
        final int authorityStart;
        if (iri.startsWith("//")) {
            authorityStart = 2;
        } else if (hasIriScheme(iri)) {
            int schemeEnd = iri.indexOf(':') + 1;
            if (!iri.startsWith("//", schemeEnd)) return iri;
            authorityStart = schemeEnd + 2;
        } else {
            return iri;
        }

        int end = _authorityEnd(iri, authorityStart);
        String authority = end < 0 ? iri.substring(authorityStart) : iri.substring(authorityStart, end);
        return iri.substring(0, authorityStart) + _authorityToAscii(authority)
                + (end < 0 ? "" : iri.substring(end));
    }

    static String normalizeIdnHostnameSeparators(String value) {
        StringBuilder sb = null;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            char normalized = (ch == '\u3002' || ch == '\uFF0E' || ch == '\uFF61') ? '.' : ch;
            if (sb != null) sb.append(normalized);
            else if (normalized != ch) {
                sb = new StringBuilder(value.length());
                sb.append(value, 0, i).append(normalized);
            }
        }
        return sb == null ? value : sb.toString();
    }

    static boolean hasUnbracketedIpv6Authority(String value) {
        int start;
        if (value.startsWith("//")) start = 2;
        else {
            int scheme = value.indexOf("://");
            if (scheme < 0) return false;
            start = scheme + 3;
        }
        int end = _authorityEnd(value, start);
        String authority = end >= 0 ? value.substring(start, end) : value.substring(start);
        int at = authority.indexOf('@');
        String hostPort = at >= 0 ? authority.substring(at + 1) : authority;
        if (hostPort.isEmpty() || hostPort.charAt(0) == '[') return false;
        return hostPort.indexOf(':') != hostPort.lastIndexOf(':');
    }

    static boolean hasIriScheme(String value) {
        if (value.isEmpty()) return false;
        char first = value.charAt(0);
        if ((first < 'A' || first > 'Z') && (first < 'a' || first > 'z')) return false;
        for (int i = 1; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == ':') return true;
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || ch == '+' || ch == '-' || ch == '.') continue;
            return false;
        }
        return false;
    }

    private static int _authorityEnd(String value, int offset) {
        for (int i = offset; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') return i;
        }
        return -1;
    }

    private static String _authorityToAscii(String authority) {
        int at = authority.indexOf('@');
        String userInfo = at >= 0 ? authority.substring(0, at + 1) : "";
        String hostPort = at >= 0 ? authority.substring(at + 1) : authority;
        if (hostPort.isEmpty() || hostPort.charAt(0) == '[' || _isAsciiOnly(hostPort)) {
            return authority;
        }
        int colon = hostPort.lastIndexOf(':');
        boolean hasPort = colon >= 0 && hostPort.indexOf(':') == colon;
        String host = hasPort ? hostPort.substring(0, colon) : hostPort;
        String normalized = _toAsciiName(host);
        if (normalized == null || normalized.isEmpty()) {
            throw new IllegalArgumentException("Invalid internationalized host name");
        }
        return userInfo + normalized + (hasPort ? hostPort.substring(colon) : "");
    }

    private static String _validatedHostnameAsciiLabel(String label, boolean allowUnicode) {
        if (label.isEmpty()) return null;
        if (label.startsWith("-") || label.endsWith("-")) return null;
        if (_isAsciiOnly(label)) return _validatedAsciiHostnameLabel(label, 0, label.length());
        if (!allowUnicode) return null;
        if (_hasInvalidZeroWidthJoiner(label)) return null;
        try {
            String ascii = _toAsciiLabel(label);
            return _validatedAsciiHostnameLabel(ascii, 0, ascii.length());
        } catch (Exception e) {
            return null;
        }
    }

    private static String _validatedAsciiHostnameLabel(String label, int start, int end) {
        if (!_isValidAsciiHostnameLabel(label, start, end)) return null;
        return start == 0 && end == label.length() ? label : label.substring(start, end);
    }

    private static boolean _isValidAsciiHostnameLabel(String label, int start, int end) {
        if (start >= end || label.charAt(start) == '-' || label.charAt(end - 1) == '-') return false;
        for (int i = start; i < end; i++) {
            char ch = label.charAt(i);
            if (!((ch >= 'a' && ch <= 'z')
                    || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '-')) return false;
        }
        if (ICU != null && _isAceLabel(label, start, end)) {
            String aceLabel = start == 0 && end == label.length() ? label : label.substring(start, end);
            String unicode = ICU.toUnicodeLabel(aceLabel);
            if (unicode == null || unicode.equals(aceLabel) || !_validateUlabel(unicode)
                    || !aceLabel.equalsIgnoreCase(ICU.toAsciiLabel(unicode))) return false;
        }
        return true;
    }

    private static String _toAsciiName(String value) {
        if (ICU != null) return ICU.toAsciiName(value);
        return IDN.toASCII(value);
    }

    private static String _toAsciiLabel(String value) {
        if (ICU != null) return ICU.toAsciiLabel(value);
        return IDN.toASCII(value);
    }

    private static boolean _isAsciiOnly(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 127) return false;
        }
        return true;
    }

    private static boolean _isEmptyAuthorityAndPath(String value, boolean requireAbsolute) {
        if (!value.endsWith("//")) return false;
        if (value.length() == 2) return !requireAbsolute;
        int schemeEnd = value.length() - 3;
        return schemeEnd > 0 && value.charAt(schemeEnd) == ':'
                && hasIriScheme(value);
    }

    /**
     * java.net.URI can treat an invalid server authority as a registry name,
     * and reports an empty authority as null. Extract the original authority
     * to validate the RFC 3986 subcomponent syntax independently.
     */
    private static String _rawUriAuthority(String value, URI uri) {
        if (uri.isOpaque()) return null;
        int start;
        if (value.startsWith("//")) {
            start = 2;
        } else {
            int schemeEnd = value.indexOf(':');
            if (!uri.isAbsolute() || schemeEnd < 0 || !value.startsWith("//", schemeEnd + 1)) {
                return null;
            }
            start = schemeEnd + 3;
        }
        int end = _authorityEnd(value, start);
        return end < 0 ? value.substring(start) : value.substring(start, end);
    }

    private static boolean _hasValidUriAuthority(String authority) {
        if (authority == null || authority.isEmpty()) return true;
        int at = authority.indexOf('@');
        // RFC 3986 authority = [ userinfo "@" ] host [ ":" port ].
        // A literal second @ is not permitted in either userinfo or host.
        if (at >= 0 && authority.indexOf('@', at + 1) >= 0) return false;
        String hostPort = authority.substring(at + 1);
        if (hostPort.isEmpty()) return true;

        if (hostPort.charAt(0) == '[') {
            int end = hostPort.indexOf(']');
            if (end < 0) return false;
            String literal = hostPort.substring(1, end);
            // IPv4-embedded IPv6 addresses use the dec-octet grammar. The
            // JDK URI parser accepts leading zeroes which RFC 3986 forbids.
            int lastColon = literal.lastIndexOf(':');
            if (lastColon >= 0 && literal.indexOf('.', lastColon + 1) >= 0
                    && !Formats.isIpv4(literal.substring(lastColon + 1))) return false;
            if (end == hostPort.length() - 1) return true;
            return hostPort.charAt(end + 1) == ':' && _isUriPort(hostPort, end + 2);
        }

        int colon = hostPort.lastIndexOf(':');
        if (colon < 0) return true;
        if (hostPort.indexOf(':') != colon) return false;
        return _isUriPort(hostPort, colon + 1);
    }

    private static boolean _isUriPort(String value, int offset) {
        // RFC 3986: port = *DIGIT (zero or more digits).
        for (int i = offset; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    private static boolean _validateAsciiHostname(String value) {
        int labelStart = 0;
        for (int i = 0; i <= value.length(); i++) {
            if (i < value.length() && value.charAt(i) != '.') continue;
            if (i == labelStart || i - labelStart > 63) return false;
            if (!_isValidAsciiHostnameLabel(value, labelStart, i)) return false;
            labelStart = i + 1;
        }
        return true;
    }

    private static boolean _isAceLabel(String label, int start, int end) {
        return end - start > 4 && label.regionMatches(true, start, "xn--", 0, 4);
    }

    private static boolean _hasDoubleHyphenInThirdAndFourth(String label) {
        return label.length() >= 4 && label.charAt(2) == '-' && label.charAt(3) == '-';
    }

    private static boolean _startsWithMark(String label) {
        int type = Character.getType(label.codePointAt(0));
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static boolean _hasInvalidZeroWidthJoiner(String label) {
        int[] cps = label.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            if (cps[i] == 0x200D && (i == 0 || !_isVirama(cps[i - 1]))) return true;
        }
        return false;
    }

    private static boolean _validateUlabel(String label) {
        if (label.isEmpty() || label.startsWith("-") || label.endsWith("-")) return false;
        if (_hasDoubleHyphenInThirdAndFourth(label)) return false;
        if (_startsWithMark(label)) return false;
        boolean hasKatakanaMiddleDot = false;
        boolean hasKanaOrHan = false;
        boolean hasArabicIndic = false;
        boolean hasExtendedArabicIndic = false;
        int[] cps = label.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            int cp = cps[i];
            // UTS 46 maps this to an A-label but it is DISALLOWED by IDNA2008.
            if (cp == 0x00A1 || Character.isISOControl(cp) || Character.isWhitespace(cp)) return false;
            if (cp == 0x302E || cp == 0x302F || cp == 0x0640 || cp == 0x07FA) return false;
            if (cp == 0x00B7) {
                if (i == 0 || i == cps.length - 1 || cps[i - 1] != 'l' || cps[i + 1] != 'l') return false;
            } else if (cp == 0x0375) {
                if (i == cps.length - 1 || !_isGreek(cps[i + 1])) return false;
            } else if (cp == 0x05F3 || cp == 0x05F4) {
                if (i == 0 || !_isHebrew(cps[i - 1])) return false;
            } else if (cp == 0x30FB) {
                hasKatakanaMiddleDot = true;
            } else if (cp == 0x200D) {
                if (i == 0 || !_isVirama(cps[i - 1])) return false;
            }
            if (_isHiragana(cp) || (cp != 0x30FB && _isKatakana(cp)) || _isHan(cp)) hasKanaOrHan = true;
            if (cp >= 0x0660 && cp <= 0x0669) hasArabicIndic = true;
            if (cp >= 0x06F0 && cp <= 0x06F9) hasExtendedArabicIndic = true;
        }
        if (hasKatakanaMiddleDot && !hasKanaOrHan) return false;
        return !hasArabicIndic || !hasExtendedArabicIndic;
    }

    private static boolean _isGreek(int cp) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
        return block == Character.UnicodeBlock.GREEK || block == Character.UnicodeBlock.GREEK_EXTENDED;
    }

    private static boolean _isHebrew(int cp) {
        return Character.UnicodeBlock.of(cp) == Character.UnicodeBlock.HEBREW;
    }

    private static boolean _isHiragana(int cp) {
        return Character.UnicodeBlock.of(cp) == Character.UnicodeBlock.HIRAGANA;
    }

    private static boolean _isKatakana(int cp) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
        return block == Character.UnicodeBlock.KATAKANA || block == Character.UnicodeBlock.KATAKANA_PHONETIC_EXTENSIONS;
    }

    private static boolean _isHan(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN;
    }

    private static boolean _isVirama(int cp) {
        String name = Character.getName(cp);
        return name != null && name.contains("VIRAMA");
    }

    private static final class IcuIdnaBridge {
        private final IDNA uts46 = IDNA.getUTS46Instance(IDNA.CHECK_BIDI | IDNA.CHECK_CONTEXTJ | IDNA.NONTRANSITIONAL_TO_ASCII);

        private IcuIdnaBridge() {
        }

        static IcuIdnaBridge create() {
            ClassLoader loader = FormatUtil.class.getClassLoader();
            try {
                if (loader != null) loader.loadClass("com.ibm.icu.text.IDNA");
                else Class.forName("com.ibm.icu.text.IDNA");
                return new IcuIdnaBridge();
            } catch (ClassNotFoundException | LinkageError e) {
                return null;
            }
        }

        String toAsciiName(String value) {
            return toAscii(value, false);
        }

        String toAsciiLabel(String value) {
            return toAscii(value, true);
        }

        String toUnicodeLabel(String value) {
            try {
                IDNA.Info info = new IDNA.Info();
                StringBuilder out = new StringBuilder(value.length() + 16);
                uts46.labelToUnicode(value, out, info);
                return info.hasErrors() ? null : out.toString();
            } catch (RuntimeException e) {
                return null;
            }
        }

        private String toAscii(String value, boolean label) {
            try {
                IDNA.Info info = new IDNA.Info();
                StringBuilder out = new StringBuilder(value.length() + 16);
                if (label) uts46.labelToASCII(value, out, info);
                else uts46.nameToASCII(value, out, info);
                return info.hasErrors() ? null : out.toString();
            } catch (RuntimeException e) {
                return null;
            }
        }
    }
}
