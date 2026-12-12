package org.sjf4j.schema;

import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.regex.RegexGuard;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Best-effort ECMA-262 compatibility for the JDK regex engine.
 * Only the supported whitespace, control escape and Unicode property aliases
 * are translated; this is not a complete ECMA-262 implementation.
 */
public final class Ecma262RegexEngine {

    private Ecma262RegexEngine() {}

    private static final Pattern UNICODE_PROPERTY_PATTERN = Pattern.compile("\\\\([pP])\\{([^}]+)}");
    private static final String ECMA_WS_CHARS =
            "\\u0009-\\u000D" +
                    "\\u0020" +
                    "\\u00A0" +
                    "\\u1680" +
                    "\\u2000-\\u200A" +
                    "\\u2028\\u2029" +
                    "\\u202F" +
                    "\\u205F" +
                    "\\u3000" +
                    "\\uFEFF";
    private static final String ECMA_WS_CLASS = "[" + ECMA_WS_CHARS + "]";
    private static final String ECMA_NON_WS_CLASS = "[^" + ECMA_WS_CHARS + "]";

    /** Unguarded schema engine. Adapts the expression before JDK compilation. */
    public static final RegexEngine JDK_ENGINE = (expression, flags) -> {
        String normalized = normalizeUnicodeProperties(normalizeEcma262Regex(expression));
        final Pattern pattern;
        try {
            pattern = Pattern.compile(normalized, flags);
        } catch (IllegalArgumentException e) {
            throw new RegexCompileException(e.getMessage(), e);
        }
        return new Regex() {
            @Override public String expression() { return expression; }
            @Override public boolean matches(String input) { return pattern.matcher(input).matches(); }
            @Override public boolean find(String input) { return pattern.matcher(input).find(); }
        };
    };

    /** Default schema engine. Checks the original expression before normalization. */
    public static final RegexEngine DEFAULT = JDK_ENGINE.guardedBy(RegexGuard.DEFAULT);

    private static String normalizeEcma262Regex(String pattern) {
        StringBuilder sb = new StringBuilder(pattern.length() + 16);
        boolean inClass = false;
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '\\' && i + 1 < pattern.length()) {
                char next = pattern.charAt(i + 1);
                // The existing format: regex escape whitelist also applies to schema patterns.
                if (((next >= 'A' && next <= 'Z') || (next >= 'a' && next <= 'z'))
                        && "bBdDsSwWfnrtvpPkKcux".indexOf(next) < 0) {
                    throw new RegexCompileException("unsupported ECMA-262 escape: \\" + next);
                }
                // \c[a-z] -> \c[A-Z]
                if (next == 'c' && i + 2 < pattern.length()) {
                    char ctrl = pattern.charAt(i + 2);
                    if (ctrl >= 'a' && ctrl <= 'z') {
                        sb.append("\\c").append((char) (ctrl - ('a' - 'A')));
                        i += 2;
                        continue;
                    }
                }
                // \s
                if (next == 's') {
                    sb.append(inClass ? ECMA_WS_CHARS : ECMA_WS_CLASS);
                    i++;
                    continue;
                }
                // \S
                if (next == 'S' && !inClass) {
                    sb.append(ECMA_NON_WS_CLASS);
                    i++;
                    continue;
                }
                sb.append(ch).append(next);
                i++;
                continue;
            }
            if (ch == '[') inClass = true;
            else if (ch == ']' && inClass) inClass = false;
            sb.append(ch);
        }
        return sb.toString();
    }


    /**
     * Normalizes long-form Unicode property names to shorter Java-friendly
     * aliases when possible.
     */
    private static String normalizeUnicodeProperties(String pattern) {
        Matcher matcher = UNICODE_PROPERTY_PATTERN.matcher(pattern);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String pOrP = matcher.group(1);
            String prop = matcher.group(2);
            String normalized = normalizeUnicodePropertyName(prop);
            String replacement = "\\" + pOrP + "{" + normalized + "}";
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * Normalizes one Unicode property name used inside a regex escape.
     */
    private static String normalizeUnicodePropertyName(String prop) {
        if (prop == null || prop.isEmpty()) return prop;
        if (prop.length() <= 3) return prop;
        switch (prop) {
            case "Letter": return "L";
            case "Lowercase_Letter": return "Ll";
            case "Uppercase_Letter": return "Lu";
            case "Titlecase_Letter": return "Lt";
            case "Modifier_Letter": return "Lm";
            case "Other_Letter": return "Lo";
            case "Number": return "N";
            case "Decimal_Number": return "Nd";
            case "Letter_Number": return "Nl";
            case "Other_Number": return "No";
            case "Mark": return "M";
            case "Nonspacing_Mark": return "Mn";
            case "Spacing_Mark": return "Mc";
            case "Enclosing_Mark": return "Me";
            case "Separator": return "Z";
            case "Space_Separator": return "Zs";
            case "Line_Separator": return "Zl";
            case "Paragraph_Separator": return "Zp";
            case "Punctuation": return "P";
            case "Connector_Punctuation": return "Pc";
            case "Dash_Punctuation": return "Pd";
            case "Open_Punctuation": return "Ps";
            case "Close_Punctuation": return "Pe";
            case "Initial_Punctuation": return "Pi";
            case "Final_Punctuation": return "Pf";
            case "Other_Punctuation": return "Po";
            case "Symbol": return "S";
            case "Math_Symbol": return "Sm";
            case "Currency_Symbol": return "Sc";
            case "Modifier_Symbol": return "Sk";
            case "Other_Symbol": return "So";
            case "Other": return "C";
            case "Control": return "Cc";
            case "Format": return "Cf";
            case "Private_Use": return "Co";
            case "Surrogate": return "Cs";
            case "Unassigned": return "Cn";
            case "digit": return "Nd";
            default:
                return prop;
        }
    }
}
