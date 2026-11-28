package org.sjf4j.schema;

import org.sjf4j.regex.RegexEngine;

import java.util.Objects;

/** Immutable schema planning options. Zero disables a resource limit. */
public final class PlanningOptions {
    public static final PlanningOptions DEFAULT = builder().build();

    private final RegexEngine regexEngine;
    private final int maxSchemas;
    private final int maxSchemaDepth;

    private PlanningOptions(Builder builder) {
        this.regexEngine = builder.regexEngine;
        this.maxSchemas = builder.maxSchemas;
        this.maxSchemaDepth = builder.maxSchemaDepth;
    }

    /** Engine used to compile schema pattern and patternProperties expressions. */
    public RegexEngine getRegexEngine() {
        return regexEngine;
    }

    /** Maximum newly constructed SchemaPlans per operation, including boolean and empty plans. Includes uncached referenced resources; cached plans do not count again. */
    public int getMaxSchemas() {
        return maxSchemas;
    }

    /** Maximum number of active schema construction frames, including the root. */
    public int getMaxSchemaDepth() {
        return maxSchemaDepth;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private RegexEngine regexEngine = RegexEngine.JDK_ENGINE;
        private int maxSchemas;
        private int maxSchemaDepth;

        private Builder() {
        }

        /** Sets the engine for all regex keywords planned in this registry. */
        public Builder regexEngine(RegexEngine regexEngine) {
            this.regexEngine = Objects.requireNonNull(regexEngine, "regexEngine");
            return this;
        }

        public Builder maxSchemas(int maxSchemas) {
            if (maxSchemas < 0) throw new IllegalArgumentException("maxSchemas must be non-negative");
            this.maxSchemas = maxSchemas;
            return this;
        }

        public Builder maxSchemaDepth(int maxSchemaDepth) {
            if (maxSchemaDepth < 0) throw new IllegalArgumentException("maxSchemaDepth must be non-negative");
            this.maxSchemaDepth = maxSchemaDepth;
            return this;
        }

        public PlanningOptions build() {
            return new PlanningOptions(this);
        }
    }
}
