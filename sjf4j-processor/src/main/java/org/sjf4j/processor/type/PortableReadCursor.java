package org.sjf4j.processor.type;

import org.sjf4j.processor.code.JavaWriter;

/**
 * Optional name-matching acceleration for a portable streaming parser.
 *
 * <p>The type emitter owns read semantics. A consuming Compiled feature may
 * supply a cursor-specific name matcher without moving backend policy into
 * the shared type layer.</p>
 */
public interface PortableReadCursor {

    boolean usesNameMatcher();

    boolean usesExpectedNameMatch();

    void emitMatchedNameLoopStart(JavaWriter out, String matcher, Runnable unknownName);

    void emitDiscriminatorLoopStart(JavaWriter out, String matcher, String key);

    String currentName(String parser);
}
