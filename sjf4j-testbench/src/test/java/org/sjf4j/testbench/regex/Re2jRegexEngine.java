package org.sjf4j.testbench.regex;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;

/** Example adapter for RE2/J's regex dialect; not a complete ECMA-262 engine. */
public final class Re2jRegexEngine implements RegexEngine {

    @Override
    public Regex create(String expression, int flags) {
        int translated = translateFlags(flags);
        final Pattern pattern;
        try {
            pattern = Pattern.compile(expression, translated);
        } catch (PatternSyntaxException e) {
            throw new RegexCompileException(e.getMessage(), e);
        }
        return new Regex() {
            @Override public String expression() { return expression; }
            @Override
            public boolean matches(String input) {
                return pattern.matcher(input).matches();
            }

            @Override
            public boolean find(String input) {
                return pattern.matcher(input).find();
            }
        };
    }

    private static int translateFlags(int flags) {
        int supported = java.util.regex.Pattern.CASE_INSENSITIVE
                | java.util.regex.Pattern.MULTILINE | java.util.regex.Pattern.DOTALL;
        if ((flags & ~supported) != 0) {
            throw new RegexCompileException("Unsupported regex flags: " + (flags & ~supported));
        }
        int translated = 0;
        if ((flags & java.util.regex.Pattern.CASE_INSENSITIVE) != 0)
            translated |= Pattern.CASE_INSENSITIVE;
        if ((flags & java.util.regex.Pattern.MULTILINE) != 0)
            translated |= Pattern.MULTILINE;
        if ((flags & java.util.regex.Pattern.DOTALL) != 0)
            translated |= Pattern.DOTALL;
        return translated;
    }
}
