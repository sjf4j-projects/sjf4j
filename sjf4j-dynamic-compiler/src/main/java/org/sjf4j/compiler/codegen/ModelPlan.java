package org.sjf4j.compiler.codegen;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Internal Java representation plan for dynamic schema validation.
 *
 * <p>Object members retain their original JSON names. The source emitter will
 * assign Java identifiers and annotations independently of type inference.
 * No validation constraints are copied into this representation.</p>
 */
final class ModelPlan {
    enum Kind {
        ANY, STRING, BOOLEAN, NUMBER, LIST, POJO, JOJO
    }

    static final ModelPlan ANY = new ModelPlan(Kind.ANY);
    static final ModelPlan STRING = new ModelPlan(Kind.STRING);
    static final ModelPlan BOOLEAN = new ModelPlan(Kind.BOOLEAN);
    static final ModelPlan NUMBER = new ModelPlan(Kind.NUMBER);

    final Kind kind;
    final ModelPlan item;
    final Map<String, ModelPlan> properties;

    private ModelPlan(Kind kind) {
        this(kind, null, Collections.emptyMap());
    }

    private ModelPlan(Kind kind, ModelPlan item, Map<String, ModelPlan> properties) {
        this.kind = kind;
        this.item = item;
        this.properties = properties;
    }

    static ModelPlan list(ModelPlan item) {
        return new ModelPlan(Kind.LIST, Objects.requireNonNull(item), Collections.emptyMap());
    }

    static ModelPlan object(boolean dynamic, Map<String, ModelPlan> properties) {
        return new ModelPlan(dynamic ? Kind.JOJO : Kind.POJO, null,
                Collections.unmodifiableMap(new LinkedHashMap<>(properties)));
    }
}
