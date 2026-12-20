package org.sjf4j.compiler.codegen;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Internal Java representation plan for dynamic schema validation.
 *
 * <p>Object members retain their original JSON names. The source emitter will
 * assign Java identifiers and annotations independently of type inference.
 * No validation constraints are copied into this representation. Object plans
 * are graph nodes: their owned member maps are populated during planning and
 * exposed only through read-only views.</p>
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

    // Adopts a planner-owned map so recursive object edges can be bound after
    // allocating the enclosing plan. The planner completes it before publication.
    static ModelPlan object(boolean dynamic, Map<String, ModelPlan> properties) {
        return new ModelPlan(dynamic ? Kind.JOJO : Kind.POJO, null,
                Collections.unmodifiableMap(Objects.requireNonNull(properties)));
    }
}
