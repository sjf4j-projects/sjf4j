package org.sjf4j.regex;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.exception.RegexRejectedException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static org.junit.jupiter.api.Assertions.*;

class RegexEngineTest {

    @Test
    void jdkEngineMatchesAndFindsIndependently() {
        Regex regex = RegexEngine.JDK_ENGINE.create("[a-z]+");
        assertTrue(regex.matches("abc"));
        assertFalse(regex.matches("123abc456"));
        assertTrue(regex.find("123abc456"));
        assertFalse(regex.find("123"));
        assertTrue(regex.matches("def"));
        assertFalse(regex.matches(""));
    }

    @Test
    void jdkEngineAndFlags() {
        Regex regex = RegexEngine.JDK_ENGINE.create("^abc$", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
        assertTrue(regex.matches("ABC"));
        assertTrue(regex.find("123\nABC\n456"));
        assertFalse(regex.find("123abc456"));
        assertFalse(RegexEngine.JDK_ENGINE.create("abc").matches("ABC"));
    }

    @Test
    void jdkEnginePreservesSyntaxErrorsAndInvalidFlags() {
        RegexCompileException syntax = assertThrows(RegexCompileException.class,
                () -> RegexEngine.JDK_ENGINE.create("["));
        assertInstanceOf(PatternSyntaxException.class, syntax.getCause());
        RegexCompileException flags = assertThrows(RegexCompileException.class,
                () -> RegexEngine.JDK_ENGINE.create("abc", Integer.MIN_VALUE));
        assertInstanceOf(IllegalArgumentException.class, flags.getCause());
    }

    @Test
    void guardChecksBeforeCompilationAndPreservesFlags() {
        List<String> calls = new ArrayList<>();
        int flags = Pattern.CASE_INSENSITIVE;
        RegexEngine engine = (expression, actualFlags) -> {
            assertEquals("abc", expression);
            assertEquals(flags, actualFlags);
            calls.add("compile");
            return RegexEngine.JDK_ENGINE.create(expression, actualFlags);
        };
        RegexGuard guard = (expression, actualFlags) -> {
            assertEquals("abc", expression);
            assertEquals(flags, actualFlags);
            calls.add("guard");
        };

        Regex regex = engine.guardedBy(guard).create("abc", flags);
        assertEquals(Arrays.asList("guard", "compile"), calls);
        assertTrue(regex.matches("ABC"));
        assertTrue(regex.find("123ABC"));
        assertEquals(Arrays.asList("guard", "compile"), calls);
    }

    @Test
    void rejectionDoesNotCompileOrBecomeMatchFailure() {
        AtomicInteger compilations = new AtomicInteger();
        RegexEngine engine = (expression, flags) -> {
            compilations.incrementAndGet();
            return RegexEngine.JDK_ENGINE.create(expression, flags);
        };
        RegexRejectedException rejection = new RegexRejectedException("Rejected");
        RegexEngine guarded = engine.guardedBy((expression, flags) -> {
            throw rejection;
        });

        assertSame(rejection, assertThrows(NodeException.class,
                () -> guarded.create("abc")));
        assertEquals("Rejected", rejection.getMessage());
        assertEquals(0, compilations.get());

        assertTrue(engine.create("abc").matches("abc"));
        assertEquals(1, compilations.get());
    }

    @Test
    void matchingRejectionIsDistinctFromMismatch() {
        IllegalStateException cause = new IllegalStateException("Budget exhausted");
        RegexRejectedException rejection = new RegexRejectedException("Matching limit exceeded", cause);
        RegexEngine engine = (expression, flags) -> new Regex() {
            @Override
            public boolean matches(String input) {
                throw rejection;
            }

            @Override
            public boolean find(String input) {
                throw rejection;
            }
        };

        Regex regex = engine.guardedBy(RegexGuard.DEFAULT).create("abc");
        assertSame(rejection, assertThrows(RegexRejectedException.class, () -> regex.matches("abc")));
        assertSame(rejection, assertThrows(RegexRejectedException.class, () -> regex.find("abc")));
        assertEquals("Matching limit exceeded", rejection.getMessage());
        assertSame(cause, rejection.getCause());
    }

    @Test
    void guardsComposeWithoutChangingOriginalEngine() {
        List<String> calls = new ArrayList<>();
        RegexEngine original = RegexEngine.JDK_ENGINE;
        RegexEngine inner = original.guardedBy((expression, flags) -> calls.add("inner"));
        RegexEngine outer = inner.guardedBy((expression, flags) -> calls.add("outer"));

        assertTrue(outer.create("abc").matches("abc"));
        assertEquals(Arrays.asList("outer", "inner"), calls);
        calls.clear();
        assertTrue(inner.create("abc").matches("abc"));
        assertEquals(Arrays.asList("inner"), calls);
        calls.clear();
        assertTrue(original.create("abc").matches("abc"));
        assertTrue(calls.isEmpty());
        assertThrows(NullPointerException.class, () -> original.guardedBy(null));
    }

    @Test
    void syntaxValidationPreservesEngineAndGuardContracts() {
        assertTrue(RegexEngine.JDK_ENGINE.isValidSyntax("a+"));
        assertFalse(RegexEngine.JDK_ENGINE.isValidSyntax("["));
        RegexEngine engine = new RegexEngine() {
            @Override public Regex create(String expression, int flags) {
                throw new AssertionError("syntax override should be used");
            }
            @Override public boolean isValidSyntax(String expression) {
                return "custom".equals(expression);
            }
        };
        AtomicInteger checks = new AtomicInteger();
        RegexEngine guarded = engine.guardedBy((expression, flags) -> checks.incrementAndGet());
        assertTrue(guarded.isValidSyntax("custom"));
        assertFalse(guarded.isValidSyntax("other"));
        assertEquals(2, checks.get());
        RegexRejectedException rejected = new RegexRejectedException("policy");
        assertSame(rejected, assertThrows(RegexRejectedException.class,
                () -> engine.guardedBy((expression, flags) -> { throw rejected; }).isValidSyntax("custom")));
        IllegalStateException broken = new IllegalStateException("bug");
        RegexEngine failing = (expression, flags) -> { throw broken; };
        assertSame(broken, assertThrows(IllegalStateException.class, () -> failing.isValidSyntax("a")));
    }

    @Test
    void customEngineFailureIsNotSilentlyReplacedByJdk() {
        RegexCompileException unsupported = new RegexCompileException("Unsupported expression");
        RegexEngine engine = (expression, flags) -> {
            throw unsupported;
        };
        assertSame(unsupported, assertThrows(RegexCompileException.class,
                () -> engine.guardedBy(RegexGuard.DEFAULT).create("abc")));
    }
}
