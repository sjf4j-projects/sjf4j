package org.sjf4j.compiler.codegen;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
        ANY, STRING, BOOLEAN, NUMBER, LIST, MAP, POJO, JOJO
    }

    static final ModelPlan ANY = new ModelPlan(Kind.ANY);
    static final ModelPlan STRING = new ModelPlan(Kind.STRING);
    static final ModelPlan BOOLEAN = new ModelPlan(Kind.BOOLEAN);
    static final ModelPlan NUMBER = new ModelPlan(Kind.NUMBER);

    static final ModelPlan NULLABLE_STRING = new ModelPlan(Kind.STRING, true);
    static final ModelPlan NULLABLE_BOOLEAN = new ModelPlan(Kind.BOOLEAN, true);
    static final ModelPlan NULLABLE_NUMBER = new ModelPlan(Kind.NUMBER, true);

    final Kind kind;
    // Nullability of a typed value, independently of object-member presence.
    final boolean nullable;
    final ModelPlan item;
    final Map<String, ModelPlan> properties;
    // Reader-only metadata: not fields of the generated model.
    final boolean skipUnobserved;
    final Set<String> dynamicMembers;
    final Set<String> forbiddenMembers;
    final Set<String> replayMembers;
    final Set<String> ignoredPrefixes;

    private ModelPlan(Kind kind) {
        this(kind, false);
    }

    private ModelPlan(Kind kind, boolean nullable) {
        this(kind, nullable, null, Collections.emptyMap());
    }

    private ModelPlan(Kind kind, boolean nullable, ModelPlan item, Map<String, ModelPlan> properties) {
        this(kind, nullable, item, properties, false, Collections.emptySet(), Collections.emptySet(), Collections.emptySet(), Collections.emptySet());
    }

    private ModelPlan(Kind kind, boolean nullable, ModelPlan item, Map<String, ModelPlan> properties,
                      boolean skipUnobserved, Set<String> dynamicMembers, Set<String> forbiddenMembers,
                      Set<String> replayMembers, Set<String> ignoredPrefixes) {
        this.kind = kind;
        this.nullable = nullable;
        this.item = item;
        this.properties = properties;
        this.skipUnobserved = skipUnobserved;
        this.dynamicMembers = immutableNames(dynamicMembers);
        this.forbiddenMembers = immutableNames(forbiddenMembers);
        this.replayMembers = immutableNames(replayMembers);
        this.ignoredPrefixes = immutableNames(ignoredPrefixes);
    }

    private static Set<String> immutableNames(Set<String> names) {
        return names.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(names));
    }

    static ModelPlan list(ModelPlan item, boolean nullable) {
        return new ModelPlan(Kind.LIST, nullable, Objects.requireNonNull(item), Collections.emptyMap());
    }

    static ModelPlan map(ModelPlan value, boolean nullable) {
        return new ModelPlan(Kind.MAP, nullable, Objects.requireNonNull(value), Collections.emptyMap());
    }

    static ModelPlan map(ModelPlan value, boolean nullable, Set<String> ignoredPrefixes) {
        return new ModelPlan(Kind.MAP, nullable, Objects.requireNonNull(value), Collections.emptyMap(),
                false, Collections.emptySet(), Collections.emptySet(), Collections.emptySet(), ignoredPrefixes);
    }

    // Adopts a planner-owned map so recursive object edges can be bound after
    // allocating the enclosing plan. The planner completes it before publication.
    static ModelPlan object(boolean dynamic, boolean nullable, Map<String, ModelPlan> properties) {
        return object(dynamic, nullable, properties, false, Collections.emptySet(), Collections.emptySet(), Collections.emptySet());
    }

    static ModelPlan object(boolean dynamic, boolean nullable, Map<String, ModelPlan> properties,
                            boolean skipUnobserved, Set<String> dynamicMembers, Set<String> forbiddenMembers,
                            Set<String> replayMembers) {
        return object(dynamic, nullable, properties, skipUnobserved, dynamicMembers, forbiddenMembers,
                replayMembers, Collections.emptySet());
    }

    static ModelPlan object(boolean dynamic, boolean nullable, Map<String, ModelPlan> properties,
                            boolean skipUnobserved, Set<String> dynamicMembers, Set<String> forbiddenMembers,
                            Set<String> replayMembers, Set<String> ignoredPrefixes) {
        return new ModelPlan(dynamic ? Kind.JOJO : Kind.POJO, nullable, null,
                Collections.unmodifiableMap(Objects.requireNonNull(properties)),
                skipUnobserved, dynamicMembers, forbiddenMembers, replayMembers, ignoredPrefixes);
    }
}
