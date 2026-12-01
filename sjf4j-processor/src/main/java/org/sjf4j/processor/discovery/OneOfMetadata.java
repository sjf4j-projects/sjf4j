package org.sjf4j.processor.discovery;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.node.OneOf;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.List;

/** A validated OneOf declaration. Unknown raw shapes do not imply an invalid declaration. */
public final class OneOfMetadata {
    public final OneOf.Scope scope;
    public final OneOf.OnNoMatch onNoMatch;
    public final String discriminatorKey;
    public final String discriminatorPath;
    public final List<Case> cases;

    OneOfMetadata(OneOf annotation, List<Case> cases) {
        this.scope = annotation.scope();
        this.onNoMatch = annotation.onNoMatch();
        this.discriminatorKey = annotation.discriminatorKey();
        this.discriminatorPath = annotation.discriminatorPath();
        this.cases = Collections.unmodifiableList(cases);
    }

    public static final class Case {
        public final TypeMirror type;
        public final String[] when;
        public final JsonType rawShape;

        Case(TypeMirror type, String[] when, JsonType rawShape) {
            this.type = type;
            this.when = when;
            this.rawShape = rawShape;
        }
    }
}
