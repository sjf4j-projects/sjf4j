package org.sjf4j.schema;

import org.sjf4j.regex.RegexEngine;
import org.sjf4j.util.Asserts;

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

    /** Engine used to compile schema pattern, patternProperties and format: regex expressions. */
    public RegexEngine getRegexEngine() {
        return regexEngine;
    }

    /** Maximum newly constructed SchemaPlans per registry planning operation, including boolean and empty plans. Includes uncached local references; shared global plans and cached plans do not count. */
    public int getMaxSchemas() {
        return maxSchemas;
    }

    /** Maximum number of active schema construction frames in this registry, including the root. Global planning uses its own context. */
    public int getMaxSchemaDepth() {
        return maxSchemaDepth;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private RegexEngine regexEngine = Ecma262RegexEngine.DEFAULT;
        private int maxSchemas;
        private int maxSchemaDepth;

        private Builder() {
        }

        /** Sets the engine for pattern, patternProperties and format: regex. It receives the original expressions. */
        public Builder regexEngine(RegexEngine regexEngine) {
            this.regexEngine = Asserts.notNull(regexEngine, "regexEngine");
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
