package org.sjf4j.regex;

import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.util.Asserts;

import java.util.regex.Pattern;

/**
 * A pluggable regular expression compiler.
 * Implementations must support concurrent compilation and must not silently
 * fall back to another engine for unsupported expressions or flags.
 */
@FunctionalInterface
public interface RegexEngine {

    /** JDK regex engine without a guard. */
    RegexEngine JDK_ENGINE = (expression, flags) -> {
        final Pattern pattern;
        try {
            pattern = Pattern.compile(expression, flags);
        } catch (IllegalArgumentException e) {
            throw new RegexCompileException(e.getMessage(), e);
        }
        return new Regex() {
            @Override
            public boolean matches(String input) {
                return pattern.matcher(input).matches();
            }

            @Override
            public boolean find(String input) {
                return pattern.matcher(input).find();
            }
        };
    };

    /** Default engine with best-effort compile-time regex protection. */
    RegexEngine DEFAULT = JDK_ENGINE.guardedBy(RegexGuard.DEFAULT);

    /**
     * Compiles an expression with flags defined by {@link java.util.regex.Pattern}.
     * External engines must translate supported flags and reject unsupported ones.
     * They must translate backend syntax and unsupported-flag errors to
     * {@link RegexCompileException}, preserving the cause when available.
     * Unexpected implementation failures must not be translated to this exception.
     *
     * @throws RegexCompileException if the expression or flags are invalid or unsupported
     * @throws RegexRejectedException if the expression is rejected by a security policy
     */
    Regex create(String expression, int flags);

    /**
     * Compiles an expression without additional flags.
     * @throws RegexCompileException if the expression is invalid or unsupported
     * @throws RegexRejectedException if the expression is rejected by a security policy
     */
    default Regex create(String expression) {
        return create(expression, 0);
    }

    /**
     * Tests whether an expression is supported by this engine, without matching
     * any input. Compilation policy rejections and unexpected failures propagate.
     */
    default boolean isValidSyntax(String expression) {
        try {
            create(expression);
            return true;
        } catch (RegexCompileException e) {
            return false;
        }
    }

    /**
     * Returns an engine that checks expressions with the given guard before
     * delegating to this engine. Neither this engine nor the guard is modified.
     */
    default RegexEngine guardedBy(RegexGuard guard) {
        Asserts.notNull(guard, "guard");
        return new RegexEngine() {
            @Override
            public Regex create(String expression, int flags) {
                guard.check(expression, flags);
                return RegexEngine.this.create(expression, flags);
            }

            @Override
            public boolean isValidSyntax(String expression) {
                guard.check(expression, 0);
                return RegexEngine.this.isValidSyntax(expression);
            }
        };
    }
}
