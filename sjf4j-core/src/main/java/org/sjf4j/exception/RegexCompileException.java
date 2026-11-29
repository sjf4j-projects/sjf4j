package org.sjf4j.exception;

/**
 * Indicates that a regular expression or its flags are invalid or unsupported
 * by the selected regex engine. Distinct from a security policy rejection.
 */
public class RegexCompileException extends NodeException {

    public RegexCompileException(String message) {
        super(message);
    }

    public RegexCompileException(String message, Throwable cause) {
        super(message, cause);
    }
}
