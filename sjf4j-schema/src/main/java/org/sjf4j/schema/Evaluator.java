package org.sjf4j.schema;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.JsonObject;
import org.sjf4j.InternalAccess;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.binding.FastStringReader;
import org.sjf4j.binding.simple.SimpleJsonParser;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.Numbers;
import org.sjf4j.path.PathSegment;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.util.Asserts;
import org.sjf4j.exception.NodeException;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;


/**
 * Per-keyword evaluator used by compiled schemas.
 * <p>
 * Implementations validate one keyword (or tightly related keyword group)
 * against the current instance representation and report messages via context.
 * For {@code @NodeValue} inputs this is the raw OBNT representation encoded by
 * the configured value binding, not the domain instance. Parsing, resource
 * registration, and reference binding happen earlier in {@link SchemaPlanner}. Code generators may inspect the
 * read-only constraint parameters on these same planned evaluators; execution
 * remains internal to the schema package. Borrowed schema literal nodes must
 * not be modified. Evaluators do not write the input graph,
 * but getters, value bindings, and user extensions they invoke can have side effects.
 */
public interface Evaluator {

    /**
     * Evaluates a keyword against the given instance.
     *
     * @return true when keyword validation succeeds for current instance branch
     */
    boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx);


    /*
     * --------------------------------------------------------------
     * Built-In Evaluators
     * --------------------------------------------------------------
     */

    // $ref
    final class RefEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final String ref;
        SchemaPlan plan;

        /**
         * Creates evaluator for $ref target.
         */
        public RefEvaluator(PathSegment keywordPs, URI schemaUri, String ref) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.ref = ref;

        }

        /** Target bound by SchemaPlanner before the plan is published. */
        public SchemaPlan target() { return plan; }

        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (plan != null) {
                instance.enterRef(plan, keywordPs);
                try {
                    return plan.evaluate(instance, ps, ctx);
                } finally {
                    instance.leaveRef();
                }
            }
            throw new AssertionError(RefEvaluator.class);
        }
    }

    // $dynamicRef
    final class DynamicRefEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final String ref;
        SchemaPlan initialPlan;
        String dynamicAnchorName;

        /**
         * Creates evaluator for $dynamicRef target.
         * <p>
         * The final target is resolved in two phases: first to an initial static
         * plan during compilation, then optionally rebound at runtime using the
         * active dynamic-anchor scope stack.
         */
        public DynamicRefEvaluator(PathSegment keywordPs, URI schemaUri, String ref) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.ref = ref;
        }

        public String keyword() { return ((PathSegment.Name) keywordPs).name; }

        /** Resolves the already-bound target in an outermost-first lexical scope. */
        public SchemaPlan target(Iterator<SchemaPlan> outerToInner) {
            return SchemaPlan.findDynamicTarget(initialPlan, dynamicAnchorName, outerToInner);
        }

        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (initialPlan != null) {
                SchemaPlan plan = initialPlan;
                if (dynamicAnchorName != null) {
                    // JSON Pointer fragments behave like plain $ref targets.
                    // Only anchor-like fragments participate in dynamic rebinding.
                    Deque<SchemaPlan> planStack = ctx.planStack();
                    if (planStack != null) {
                        plan = SchemaPlan.findDynamicTarget(initialPlan, dynamicAnchorName,
                                planStack.descendingIterator());
                    }
                }

                instance.enterRef(plan, keywordPs);
                try {
                    return plan.evaluate(instance, ps, ctx);
                } finally {
                    instance.leaveRef();
                }
            }
            throw new AssertionError(DynamicRefEvaluator.class);
        }
    }


    // type
    final class TypeEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final String type;
        final JsonType jsonType;
        final String[] types;
        final JsonType[] jsonTypes;

        /**
         * Creates evaluator for type keyword value.
         */
        public TypeEvaluator(PathSegment keywordPs, URI schemaUri, Object type) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            Asserts.notNull(type, "type");
            JsonType jt = JsonType.of(type);
            if (jt.isString()) {
                this.type = NodeMapper.toString(type, NodeConfig.DEFAULT);
                this.jsonType = JsonType.ofSchema(this.type);
                this.types = null;
                this.jsonTypes = null;
            } else if (jt.isArray()) {
                this.type = null;
                this.jsonType = null;
                this.types = NodeMapper.toArray(type, String.class, NodeConfig.DEFAULT);
                this.jsonTypes = (JsonType[]) Array.newInstance(JsonType.class, types.length);
                for (int i = 0; i < types.length; i++) this.jsonTypes[i] = JsonType.ofSchema(types[i]);
            } else {
                throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                        "invalid 'type' keyword: expected string or array, found '" +
                                type.getClass().getName() + "'",
                        keywordPs, schemaUri));
            }
        }

        /** Normalized JSON Schema type names in an independent array. */
        public String[] types() {
            return type != null ? new String[]{type} : types.clone();
        }

        /**
         * Validates instance type against a single or union type.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (jsonType != null) {
                if (!_matches(jsonType, instance)) {
                    ctx.addError(instance, ps, keywordPs, schemaUri, "type",
                            ctx.needsErrorDetail() ? ("expected type " + type + ", found " + instance.jsonType()) : null);
                    return false;
                }
                return true;
            }
            if (jsonTypes != null) {
                for (JsonType expected : jsonTypes) {
                    if (_matches(expected, instance)) {
                        return true;
                    }
                }
                ctx.addError(instance, ps, keywordPs, schemaUri, "type",
                        ctx.needsErrorDetail() ? ("expected one of " + Arrays.toString(types) + ", found " + instance.jsonType()) : null);
                return false;
            }
            return true;
        }

        private boolean _matches(JsonType expected, Instance instance) {
            JsonType jt = instance.jsonType();
            if (expected != jt) {
                // JSON Schema compatibility: integer ⊂ number
                if (expected == JsonType.INTEGER && jt == JsonType.NUMBER) {
                    Object node = instance.raw();
                    Number number = NodeMapper.toNumber(node, NodeConfig.DEFAULT);
                    return Numbers.isSemanticInteger(number);
                }
                return false;
            }
            return true;
        }
    }

    // const
    final class ConstEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final Object constValue;
        
        /**
         * Creates evaluator for const keyword.
         */
        public ConstEvaluator(PathSegment keywordPs, URI schemaUri, Object constValue) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.constValue = constValue;
        }

        /** Borrowed schema literal; callers must not mutate it. */
        public Object constValue() { return constValue; }

        /**
         * Ensures the instance equals the const value using node semantics.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            Object node = instance.raw();
            if (!NodeWalker.equals(constValue, node, NodeConfig.DEFAULT)) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "const",
                        ctx.needsErrorDetail() ? ("expected constant " + NodeWalker.inspect(constValue, NodeConfig.DEFAULT) + ", found " + NodeWalker.inspect(node, NodeConfig.DEFAULT)) : null);
                return false;
            }
            return true;
        }
    }

    // enum
    final class EnumEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final Object[] enumValues;
        /**
         * Creates evaluator for enum keyword values.
         */
        public EnumEvaluator(PathSegment keywordPs, URI schemaUri, Object[] enumValues) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.enumValues = Asserts.notNull(enumValues,  "enumValues");
        }

        /** A defensive array copy; the schema literal nodes are read-only. */
        public Object[] enumValues() { return enumValues.clone(); }

        /**
         * Checks whether the instance matches any value in the enum.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            Object node = instance.raw();
            for (Object allowed : enumValues) {
                if (NodeWalker.equals(allowed, node, NodeConfig.DEFAULT)) return true;
            }
            ctx.addError(instance, ps, keywordPs, schemaUri, "enum",
                    ctx.needsErrorDetail() ? ("expected one of " + NodeWalker.inspect(enumValues, NodeConfig.DEFAULT) + ", found " + NodeWalker.inspect(node, NodeConfig.DEFAULT)) : null);
            return false;
        }
    }


    // minimum / maximum / exclusiveMinimum / exclusiveMaximum
    final class NumberEvaluator implements Evaluator {
        final PathSegment minimumKeywordPs;
        final PathSegment maximumKeywordPs;
        final PathSegment exclusiveMinimumKeywordPs;
        final PathSegment exclusiveMaximumKeywordPs;
        final URI schemaUri;
        final Number minimum;
        final Number maximum;
        final Number exclusiveMinimum;
        final Number exclusiveMaximum;
        public NumberEvaluator(PathSegment minimumKeywordPs, PathSegment maximumKeywordPs,
                               PathSegment exclusiveMinimumKeywordPs, PathSegment exclusiveMaximumKeywordPs,
                               URI schemaUri, Number minimum, Number maximum,
                               Number exclusiveMinimum, Number exclusiveMaximum) {
            this.minimumKeywordPs = minimumKeywordPs;
            this.maximumKeywordPs = maximumKeywordPs;
            this.exclusiveMinimumKeywordPs = exclusiveMinimumKeywordPs;
            this.exclusiveMaximumKeywordPs = exclusiveMaximumKeywordPs;
            this.schemaUri = schemaUri;
            this.minimum = minimum;
            this.maximum = maximum;
            this.exclusiveMinimum = exclusiveMinimum;
            this.exclusiveMaximum = exclusiveMaximum;
        }

        public Number minimum() { return minimum; }
        public Number maximum() { return maximum; }
        public Number exclusiveMinimum() { return exclusiveMinimum; }
        public Number exclusiveMaximum() { return exclusiveMaximum; }

        /**
         * Enforces min/max and exclusive bounds for numbers.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            JsonType jt = instance.jsonType();
            if (jt != JsonType.NUMBER && jt != JsonType.INTEGER) {
                return true;
            }
            Number node = NodeMapper.toNumber(instance.raw(), NodeConfig.DEFAULT);
            if (minimum != null && Numbers.compare(node, minimum) < 0) {
                ctx.addError(instance, ps, minimumKeywordPs, schemaUri, "minimum",
                        ctx.needsErrorDetail() ? ("expected number >= " + minimum + ", found " + node) : null);
                return false;
            } else if (maximum != null && Numbers.compare(node, maximum) > 0) {
                ctx.addError(instance, ps, maximumKeywordPs, schemaUri, "maximum",
                        ctx.needsErrorDetail() ? ("expected number <= " + maximum + ", found " + node) : null);
                return false;
            } else if (exclusiveMinimum != null && Numbers.compare(node, exclusiveMinimum) <= 0) {
                ctx.addError(instance, ps, exclusiveMinimumKeywordPs, schemaUri, "exclusiveMinimum",
                        ctx.needsErrorDetail() ? ("expected number > " + exclusiveMinimum + ", found " + node) : null);
                return false;
            } else if (exclusiveMaximum != null && Numbers.compare(node, exclusiveMaximum) >= 0) {
                ctx.addError(instance, ps, exclusiveMaximumKeywordPs, schemaUri, "exclusiveMaximum",
                        ctx.needsErrorDetail() ? ("expected number < " + exclusiveMaximum + ", found " + node) : null);
                return false;
            }
            return true;
        }
    }

    // multipleOf
    final class MultipleOfEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final Number multipleOf;
        final BigDecimal divisor;
        final long divisorLong;
        /**
         * Creates evaluator for multipleOf divisor.
         */
        public MultipleOfEvaluator(PathSegment keywordPs, URI schemaUri, Number multipleOf) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.multipleOf = multipleOf;
            this.divisor = Numbers.normalizeDecimal(multipleOf);
            if (divisor.signum() <= 0)
                throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                        "invalid 'multipleOf' keyword: value must be > 0", keywordPs, schemaUri));
            // Only use long arithmetic when the divisor fits exactly.
            // Larger integer divisors must keep the BigDecimal path.
            this.divisorLong = divisor.scale() <= 0
                    && divisor.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) <= 0
                    ? divisor.longValueExact() : 0L;
        }

        public Number multipleOf() { return multipleOf; }

        /**
         * Validates that a numeric instance is a multiple of the divisor.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            JsonType jt = instance.jsonType();
            if (jt != JsonType.NUMBER && jt != JsonType.INTEGER) {
                return true;
            }
            Number node = NodeMapper.toNumber(instance.raw(), NodeConfig.DEFAULT);
            if (!Numbers.isMultipleOf(node, divisor, divisorLong)) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "multipleOf",
                        ctx.needsErrorDetail() ? ("expected a multiple of " + multipleOf + ", found " + node) : null);
                return false;
            }
            return true;
        }
    }

    // minLength / maxLength
    final class StringEvaluator implements Evaluator {
        final PathSegment minLengthKeywordPs;
        final PathSegment maxLengthKeywordPs;
        final URI schemaUri;
        final int minLength;
        final int maxLength;
        /**
         * Creates evaluator for string length constraints.
         */
        public StringEvaluator(PathSegment minLengthKeywordPs, PathSegment maxLengthKeywordPs,
                               URI schemaUri, Integer minLength, Integer maxLength) {
            this.minLengthKeywordPs = minLengthKeywordPs;
            this.maxLengthKeywordPs = maxLengthKeywordPs;
            this.schemaUri = schemaUri;
            if (minLength != null) {
                this.minLength = minLength.intValue();
                if (minLength < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'minLength' keyword: value must be >= 0", minLengthKeywordPs, schemaUri));
                }
            } else {
                this.minLength = -1;
            }
            if (maxLength != null) {
                this.maxLength = maxLength.intValue();
                if (maxLength < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'maxLength' keyword: value must be >= 0", maxLengthKeywordPs, schemaUri));
                }
            } else {
                this.maxLength = -1;
            }
        }

        /** Returns -1 when the minimum is absent. */
        public int minLength() { return minLength; }
        /** Returns -1 when the maximum is absent. */
        public int maxLength() { return maxLength; }

        /**
         * Enforces minLength/maxLength for strings.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.STRING) return true;

            String node = NodeMapper.toString(instance.raw(), NodeConfig.DEFAULT);
            int length = SchemaUtil.stringIcuLength(node);
            if (minLength >= 0 && length < minLength) {
                ctx.addError(instance, ps, minLengthKeywordPs, schemaUri, "minLength",
                        ctx.needsErrorDetail() ? ("expected string length >= " + minLength + ", found " + length) : null);
                return false;
            }
            if (maxLength >= 0 && length > maxLength) {
                ctx.addError(instance, ps, maxLengthKeywordPs, schemaUri, "maxLength",
                        ctx.needsErrorDetail() ? ("expected string length <= " + maxLength + ", found " + length) : null);
                return false;
            }
            return true;
        }
    }

    // pattern
    final class PatternEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final Regex regex;
        /**
         * Creates evaluator for pattern keyword.
         */
        public PatternEvaluator(PathSegment keywordPs, URI schemaUri, String pattern, RegexEngine engine) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.regex = SchemaUtil.compileRegex(Asserts.notNull(pattern, "pattern"),
                    "pattern", keywordPs, schemaUri, engine);
        }

        public String pattern() { return regex.expression(); }

        /**
         * Ensures a string matches the configured regex pattern.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.STRING) return true;

            String node = NodeMapper.toString(instance.raw(), NodeConfig.DEFAULT);
            if (!regex.find(node)) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "pattern",
                        ctx.needsErrorDetail() ? ("expected string matching pattern '" + regex.expression() + "'") : null);
                return false;
            }
            return true;
        }
    }

    // format
    final class FormatEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final String format;
        final FormatValidator formatValidator;
        final boolean assertion;
        /**
         * Creates evaluator for format keyword.
         */
        public FormatEvaluator(PathSegment keywordPs, URI schemaUri, String format, boolean assertion,
                               RegexEngine regexEngine) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.format = Asserts.notNull(format, "format");
            this.formatValidator = FormatValidator.of(format, regexEngine);
            this.assertion = assertion;
        }

        public String format() { return format; }
        /** Whether format is asserted even without strictFormat. */
        public boolean assertion() { return assertion; }

        /**
         * Validates a string against the configured format when assertion is enabled.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.STRING) return true;
            if (!assertion && !ctx.isStrictFormat()) return true;

            Object node = instance.node();
            Object raw = instance.raw();
            boolean valid;
            // The fast paths are safe even with custom codecs: they apply only
            // when the encoded JSON text is the Java type's standard spelling.
            if (instance.kind().isValueCodec() && raw instanceof String && "uuid".equals(format)
                    && node instanceof UUID && raw.equals(node.toString())) {
                valid = true;
            } else if (instance.kind().isValueCodec() && raw instanceof String
                    && node instanceof URI
                    && ("uri".equals(format) || "uri-reference".equals(format))
                    && raw.equals(node.toString())) {
                valid = FormatValidator.validateUri((URI) node, "uri".equals(format));
            } else {
                valid = formatValidator.validate(NodeMapper.toString(raw, NodeConfig.DEFAULT));
            }
            if (!valid) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "format",
                        ctx.needsErrorDetail() ? ("expected format " + format
                                + ", found '" + NodeMapper.toString(raw, NodeConfig.DEFAULT) + "'") : null);
                return false;
            }
            return true;
        }
    }

    // contentEncoding / contentMediaType
    final class ContentEvaluator implements Evaluator {
        final PathSegment contentEncodingKeywordPs;
        final PathSegment contentMediaTypeKeywordPs;
        final URI schemaUri;
        final String contentEncoding;
        final String contentMediaType;

        public ContentEvaluator(PathSegment contentEncodingKeywordPs, PathSegment contentMediaTypeKeywordPs,
                                URI schemaUri, String contentEncoding, String contentMediaType) {
            this.contentEncodingKeywordPs = contentEncodingKeywordPs;
            this.contentMediaTypeKeywordPs = contentMediaTypeKeywordPs;
            this.schemaUri = schemaUri;
            this.contentEncoding = contentEncoding;
            this.contentMediaType = contentMediaType;
        }

        public String contentEncoding() { return contentEncoding; }
        public String contentMediaType() { return contentMediaType; }

        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.STRING) return true;

            String content = NodeMapper.toString(instance.raw(), NodeConfig.DEFAULT);
            byte[] decoded = null;
            if (contentEncoding != null) {
                if (!"base64".equalsIgnoreCase(contentEncoding)) return true;
                try {
                    decoded = Base64.getDecoder().decode(content);
                } catch (IllegalArgumentException e) {
                    ctx.addError(instance, ps, contentEncodingKeywordPs, schemaUri, "contentEncoding",
                            ctx.needsErrorDetail() ? ("expected base64-encoded content") : null);
                    return false;
                }
            }

            if (contentMediaType != null) {
                if (!"application/json".equalsIgnoreCase(contentMediaType)) return true;
                try {
                    if (decoded != null) {
                        content = StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(decoded)).toString();
                    }
                    SimpleJsonParser parser = new SimpleJsonParser(new FastStringReader(content));
                    parser.beginDocument();
                    parser.skip();
                    parser.endDocument();
                } catch (Exception e) {
                    ctx.addError(instance, ps, contentMediaTypeKeywordPs, schemaUri, "contentMediaType",
                            ctx.needsErrorDetail() ? ("expected valid JSON content") : null);
                    return false;
                }
            }
            return true;
        }
    }

    // minProperties / maxProperties
    final class ObjectEvaluator implements Evaluator {
        final PathSegment minPropertiesKeywordPs;
        final PathSegment maxPropertiesKeywordPs;
        final URI schemaUri;
        final int minProperties;
        final int maxProperties;
        /**
         * Creates evaluator for object size constraints.
         */
        public ObjectEvaluator(PathSegment minPropertiesKeywordPs, PathSegment maxPropertiesKeywordPs,
                               URI schemaUri, Integer minProperties, Integer maxProperties) {
            this.minPropertiesKeywordPs = minPropertiesKeywordPs;
            this.maxPropertiesKeywordPs = maxPropertiesKeywordPs;
            this.schemaUri = schemaUri;
            if (minProperties != null) {
                this.minProperties = minProperties;
                if (minProperties < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'minProperties' keyword: value must be >= 0",
                            minPropertiesKeywordPs, schemaUri));
                }
            } else {
                this.minProperties = -1;
            }
            if (maxProperties != null) {
                this.maxProperties = maxProperties;
                if (maxProperties < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'maxProperties' keyword: value must be >= 0",
                            maxPropertiesKeywordPs, schemaUri));
                }
            } else {
                this.maxProperties = -1;
            }
        }

        public int minProperties() { return minProperties; }
        public int maxProperties() { return maxProperties; }

        /**
         * Enforces minProperties/maxProperties for objects.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.OBJECT) return true;

            Object node = instance.raw();
            int size = instance.objectSize();
            if (minProperties >= 0 && size < minProperties) {
                ctx.addError(instance, ps, minPropertiesKeywordPs, schemaUri, "minProperties",
                        ctx.needsErrorDetail() ? ("expected at least " + minProperties + " properties, found " + size) : null);
                return false;
            }
            if (maxProperties >= 0 && size > maxProperties) {
                ctx.addError(instance, ps, maxPropertiesKeywordPs, schemaUri, "maxProperties",
                        ctx.needsErrorDetail() ? ("expected at most " + maxProperties + " properties, found " + size) : null);
                return false;
            }
            return true;
        }
    }

    // properties / patternProperties / additionalProperties
    final class PropertiesEvaluator implements Evaluator {
        final Map<String, SchemaPlan> properties;
        final Regex[] patterns;
        final SchemaPlan[] patternPlans;
        final SchemaPlan additionalPropertiesPlan;
        public PropertiesEvaluator(PathSegment patternPropertiesKeywordPs, URI schemaUri,
                                   Map<String, SchemaPlan> properties,
                                   Map<String, SchemaPlan> patternProperties,
                                   SchemaPlan additionalPropertiesPlan, RegexEngine engine) {
            this.properties = properties;
            if (patternProperties != null) {
                this.patterns = new Regex[patternProperties.size()];
                this.patternPlans = new SchemaPlan[patternProperties.size()];
                int i = 0;
                for (Map.Entry<String, SchemaPlan> entry : patternProperties.entrySet()) {
                    this.patterns[i] = SchemaUtil.compileRegex(entry.getKey(), "patternProperties",
                            new PathSegment.Name(patternPropertiesKeywordPs, entry.getKey()), schemaUri, engine);
                    this.patternPlans[i] = entry.getValue();
                    i++;
                }
            } else {
                this.patterns = null;
                this.patternPlans = null;
            }
            this.additionalPropertiesPlan = additionalPropertiesPlan;
        }

        /** The planned schema for an explicitly named property, if present. */
        public SchemaPlan property(String name) {
            return properties == null ? null : properties.get(name);
        }

        /** Independent map of named child plans. */
        public Map<String, SchemaPlan> properties() {
            return properties == null ? Collections.emptyMap() : new LinkedHashMap<>(properties);
        }

        /** Original expressions paired with their already planned schemas. */
        public Map<String, SchemaPlan> patternProperties() {
            if (patternPlans == null) return Collections.emptyMap();
            Map<String, SchemaPlan> result = new LinkedHashMap<>();
            for (int i = 0; i < patternPlans.length; i++) result.put(patterns[i].expression(), patternPlans[i]);
            return result;
        }

        public SchemaPlan additionalPropertiesPlan() { return additionalPropertiesPlan; }

        /**
         * Validates properties, patternProperties, and additionalProperties.
         * <p>
         * Successful property validations mark indices as evaluated for later
         * unevaluatedProperties processing.
         */
        @Override
        @SuppressWarnings("unchecked")
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.OBJECT) return true;

            Object node = instance.raw();
            if (node instanceof Map) {
                return evaluateEntries(instance, ((Map<String, Object>) node).entrySet(), ps, ctx);
            }
            if (node.getClass() == JsonObject.class) {
                return evaluateEntries(instance, ((JsonObject) node).entrySet(), ps, ctx);
            }

            TypeInfo typeInfo = instance.typeInfo();
            if (typeInfo.pojoInfo != null) {
                return evaluatePojo(instance, typeInfo.pojoInfo, ps, ctx);
            }
            if (typeInfo.externalNode != null) {
                return evaluateEntries(instance, typeInfo.externalNode.entrySetInObject(node), ps, ctx);
            }
            throw new NodeException("expected object node");
        }

        /** Map, plain JsonObject, and external object members use their native entries. */
        private boolean evaluateEntries(Instance instance, Iterable<? extends Map.Entry<String, Object>> entries,
                                        PathSegment ps, ValidationContext ctx) {
            boolean result = true;
            int propIdx = 0;
            for (Map.Entry<String, Object> entry : entries) {
                boolean valid = evaluateProperty(instance, propIdx++, entry.getKey(), entry.getValue(),
                        null, ps, ctx);
                result &= valid;
                if (!valid && ctx.isFailFast()) return false;
            }
            return result;
        }

        /** POJO/JOJO declared fields are traversed directly, followed by JOJO dynamic members. */
        private boolean evaluatePojo(Instance instance, PojoInfo pojo, PathSegment ps, ValidationContext ctx) {
            Object node = instance.raw();
            boolean result = true;
            int propIdx = 0;
            for (PropertyInfo property : pojo.gettableProperties) {
                if (!instance.containsProperty(propIdx)) {
                    propIdx++;
                    continue;
                }
                boolean valid = evaluateProperty(instance, propIdx++, property.name,
                        property.invokeGetter(node), property, ps, ctx);
                result &= valid;
                if (!valid && ctx.isFailFast()) return false;
            }
            if (pojo.isJojo) {
                Map<String, Object> dynamic = InternalAccess.dynamicMembers((JsonObject) node);
                if (dynamic != null) {
                    for (Map.Entry<String, Object> entry : dynamic.entrySet()) {
                        boolean valid = evaluateProperty(instance, propIdx++, entry.getKey(),
                                entry.getValue(), null, ps, ctx);
                        result &= valid;
                        if (!valid && ctx.isFailFast()) return false;
                    }
                }
            }
            return result;
        }

        /** Evaluate a single property without eagerly encoding unvalidated members. */
        private boolean evaluateProperty(Instance instance, int propIdx, String key, Object value,
                                         PropertyInfo property, PathSegment ps, ValidationContext ctx) {
            boolean matched = false;
            boolean result = true;
            if (properties != null) {
                SchemaPlan plan = properties.get(key);
                if (plan != null) {
                    Instance subInstance = instance.inferSubByKey(key, value, property, ctx.reusedLeaf());
                    PathSegment cps = ps == null ? null : new PathSegment.Name(ps, key);
                    boolean subResult = plan.evaluate(subInstance, cps, ctx);
                    if (subResult) instance.markEvaluated(propIdx);
                    result &= subResult;
                    if (!subResult && ctx.isFailFast()) return false;
                    matched = true;
                }
            }

            if (patterns != null) {
                for (int i = 0; i < patterns.length; i++) {
                    if (patterns[i].find(key)) {
                        SchemaPlan plan = patternPlans[i];
                        if (plan != null) {
                            Instance subInstance = instance.inferSubByKey(key, value, property, ctx.reusedLeaf());
                            PathSegment cps = ps == null ? null : new PathSegment.Name(ps, key);
                            boolean subResult = plan.evaluate(subInstance, cps, ctx);
                            if (subResult) instance.markEvaluated(propIdx);
                            result &= subResult;
                            if (!subResult && ctx.isFailFast()) return false;
                            matched = true;
                        }
                    }
                }
            }

            if (additionalPropertiesPlan != null && !matched) {
                Instance subInstance = instance.inferSubByKey(key, value, property, ctx.reusedLeaf());
                PathSegment cps = ps == null ? null : new PathSegment.Name(ps, key);
                boolean subResult = additionalPropertiesPlan.evaluate(subInstance, cps, ctx);
                if (subResult) instance.markEvaluated(propIdx);
                result &= subResult;
            }
            return result;
        }
    }

    // required / dependentRequired
    final class RequiredEvaluator implements Evaluator {
        final PathSegment requiredKeywordPs;
        final PathSegment dependentRequiredKeywordPs;
        final URI schemaUri;
        final String[] required;
        final Map<String, String[]> dependentRequired;
        /**
         * Creates evaluator for required/dependentRequired.
         */
        public RequiredEvaluator(PathSegment requiredKeywordPs, PathSegment dependentRequiredKeywordPs,
                                 URI schemaUri, String[] required, Map<String, String[]> dependentRequired) {
            this.requiredKeywordPs = requiredKeywordPs;
            this.dependentRequiredKeywordPs = dependentRequiredKeywordPs;
            this.schemaUri = schemaUri;
            this.required = required;
            this.dependentRequired = dependentRequired;
        }
        public boolean requires(String name) {
            if (required != null) {
                for (String key : required) if (key.equals(name)) return true;
            }
            return false;
        }

        public String[] required() {
            return required == null ? new String[0] : required.clone();
        }

        public Map<String, String[]> dependentRequired() {
            return copyRequired(dependentRequired);
        }

        /** Defensive dependency snapshot, including each mutable name array. */
        static Map<String, String[]> copyRequired(Map<String, String[]> source) {
            if (source == null) return Collections.emptyMap();
            Map<String, String[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, String[]> entry : source.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return copy;
        }

        /**
         * Validates required and dependentRequired keys.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.OBJECT) return true;

            Object node = instance.raw();
            boolean result = true;
            if (required != null) {
                for (String key : required) {
                    if (!instance.containsProperty(key)) {
                        ctx.addError(instance, ps, requiredKeywordPs, schemaUri, "required",
                                ctx.needsErrorDetail() ? ("missing required property '" + key + "'") : null);
                        result = false;
                    }
                }
                if (!result && ctx.isFailFast()) return false;
            }

            if (dependentRequired != null) {
                for (Map.Entry<String, String[]> entry : dependentRequired.entrySet()) {
                    String key = entry.getKey();
                    if (instance.containsProperty(key)) {
                        String[] required = entry.getValue();
                        for (String property : required) {
                            if (!instance.containsProperty(property)) {
                                ctx.addError(instance, ps, dependentRequiredKeywordPs, schemaUri, "dependentRequired",
                                        ctx.needsErrorDetail() ? ("missing property '" + property + "' required when '" + key + "' is present") : null);
                                result = false;
                            }
                        }
                        if (!result && ctx.isFailFast()) return false;
                    }
                }
            }
            return result;
        }
    }

    // dependencies
    final class DependenciesEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final Map<String, String[]> dependentRequired;
        final Map<String, SchemaPlan> dependentPlans;
        /**
         * Creates evaluator for legacy dependencies keyword.
         */
        public DependenciesEvaluator(PathSegment keywordPs, URI schemaUri,
                                     Map<String, String[]> dependentRequired,
                                     Map<String, SchemaPlan> dependentPlans) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.dependentRequired = dependentRequired;
            this.dependentPlans = dependentPlans;
        }
        public Map<String, String[]> dependentRequired() {
            return RequiredEvaluator.copyRequired(dependentRequired);
        }

        public Map<String, SchemaPlan> dependentPlans() {
            return dependentPlans == null ? Collections.emptyMap() : new LinkedHashMap<>(dependentPlans);
        }

        /**
         * Applies array and schema forms of legacy dependencies.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.OBJECT) return true;

            Object node = instance.raw();
            boolean result = true;
            if (dependentRequired != null) {
                for (Map.Entry<String, String[]> entry : dependentRequired.entrySet()) {
                    String key = entry.getKey();
                    if (instance.containsProperty(key)) {
                        for (String property : entry.getValue()) {
                            if (!instance.containsProperty(property)) {
                                ctx.addError(instance, ps, keywordPs, schemaUri, "dependencies",
                                        ctx.needsErrorDetail() ? ("missing property '" + property + "' required when '" + key + "' is present") : null);
                                result = false;
                            }
                        }
                        if (!result && ctx.isFailFast()) return false;
                    }
                }
            }
            if (dependentPlans != null) {
                for (Map.Entry<String, SchemaPlan> entry : dependentPlans.entrySet()) {
                    String key = entry.getKey();
                    if (instance.containsProperty(key)) {
                        boolean subResult = entry.getValue().evaluate(instance, ps, ctx);
                        result = result && subResult;
                        if (!subResult && ctx.isFailFast()) return false;
                    }
                }
            }
            return result;
        }
    }

    // dependentSchemas
    final class DependentSchemasEvaluator implements Evaluator {
        final Map<String, SchemaPlan> dependentPlans;
        /**
         * Creates evaluator for dependentSchemas.
         */
        public DependentSchemasEvaluator(Map<String, SchemaPlan> dependentPlans) {
            this.dependentPlans = dependentPlans;
        }
        public Map<String, SchemaPlan> dependentPlans() {
            return new LinkedHashMap<>(dependentPlans);
        }

        /**
         * Applies schemas when dependent properties are present.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.OBJECT) return true;

            Object node = instance.raw();
            boolean result = true;
            for (Map.Entry<String, SchemaPlan> entry : dependentPlans.entrySet()) {
                String key = entry.getKey();
                if (instance.containsProperty(key)) {
                    SchemaPlan plan = dependentPlans.get(key);
                    boolean subResult = plan.evaluate(instance, ps, ctx);
                    result = result && subResult;
                    if (!subResult && ctx.isFailFast()) return false;
                }
            }
            return result;
        }
    }

    // propertyNames
    final class PropertyNamesEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final SchemaPlan propertyNamesPlan;
        /**
         * Creates evaluator for propertyNames schema.
         */
        public PropertyNamesEvaluator(PathSegment keywordPs, URI schemaUri, SchemaPlan propertyNamesPlan) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.propertyNamesPlan = propertyNamesPlan;
        }
        public SchemaPlan plan() { return propertyNamesPlan; }

        /**
         * Validates each property name against propertyNames schema.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.OBJECT) return true;

            Object node = instance.raw();
            boolean result = true;
            for (String key : NodeWalker.keySetInObject(node)) {
                if (!instance.containsProperty(key)) continue;
                int annotationMark = ctx.isCollectAnnotations() ? ctx.annotationMark() : -1;
                ctx.pushIgnoreError();
                boolean probed;
                try {
                    probed = propertyNamesPlan.evaluate(Instance.infer(key, ctx.reusedLeaf()), ps, ctx);
                } finally {
                    if (annotationMark >= 0) ctx.rollbackAnnotations(annotationMark);
                    ctx.popIgnoreError();
                }
                if (!probed) {
                    PathSegment instanceKeywordPs = ps == null
                            ? new PathSegment.Name(instance.materializePath(), key)
                            : new PathSegment.Name(ps, key);
                    ctx.addError(instance, instanceKeywordPs, keywordPs, schemaUri, "propertyNames",
                            ctx.needsErrorDetail() ? ("invalid property name '" + key + "'") : null);
                    result = false;
                    if (!result && ctx.isFailFast()) return false;
                }
            }
            return result;
        }
    }

    // minItems / maxItems / uniqueItems
    final class ArrayEvaluator implements Evaluator {

        final PathSegment minItemsKeywordPs;
        final PathSegment maxItemsKeywordPs;
        final PathSegment uniqueItemsKeywordPs;
        final URI schemaUri;
        final int minItems;
        final int maxItems;
        final boolean uniqueItems;
        /**
         * Creates evaluator for array size/uniqueness constraints.
         */
        public ArrayEvaluator(PathSegment minItemsKeywordPs, PathSegment maxItemsKeywordPs,
                              PathSegment uniqueItemsKeywordPs, URI schemaUri,
                              Integer minItems, Integer maxItems, Boolean uniqueItems) {
            this.minItemsKeywordPs = minItemsKeywordPs;
            this.maxItemsKeywordPs = maxItemsKeywordPs;
            this.uniqueItemsKeywordPs = uniqueItemsKeywordPs;
            this.schemaUri = schemaUri;
            if (minItems != null) {
                this.minItems = minItems;
                if (minItems < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'minItems' keyword: value must be >= 0", minItemsKeywordPs, schemaUri));
                }
            } else {
                this.minItems = -1;
            }
            if (maxItems != null) {
                this.maxItems = maxItems;
                if (maxItems < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'maxItems' keyword: value must be >= 0", maxItemsKeywordPs, schemaUri));
                }
            } else {
                this.maxItems = -1;
            }
            this.uniqueItems = Boolean.TRUE.equals(uniqueItems);
        }

        public int minItems() { return minItems; }
        public int maxItems() { return maxItems; }
        public boolean uniqueItems() { return uniqueItems; }

        /**
         * Enforces minItems/maxItems/uniqueItems for arrays.
         * <p>
         * Uniqueness uses OBNT equality and hashing across Java representations.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.ARRAY) return true;

            Object node = instance.raw();
            boolean result = true;
            int size = NodeWalker.sizeInArray(node);
            if (minItems >= 0 && size < minItems) {
                ctx.addError(instance, ps, minItemsKeywordPs, schemaUri, "minItems",
                        ctx.needsErrorDetail() ? ("expected at least " + minItems + " items, found " + size) : null);
                result = false;
            }
            if (maxItems >= 0 && size > maxItems) {
                ctx.addError(instance, ps, maxItemsKeywordPs, schemaUri, "maxItems",
                        ctx.needsErrorDetail() ? ("expected at most " + maxItems + " items, found " + size) : null);
                result = false;
            }
            if (!result && ctx.isFailFast()) return false;
            if (uniqueItems && size > 1) {
                if (NodeWalker.hasDuplicateInArray(node, NodeConfig.DEFAULT)) {
                    ctx.addError(instance, ps, uniqueItemsKeywordPs, schemaUri, "uniqueItems",
                            ctx.needsErrorDetail() ? ("expected unique array items") : null);
                    result = false;
                }
            }
            return result;
        }



    }

    // items / prefixItems
    final class ItemsEvaluator implements Evaluator {
        final SchemaPlan itemsPlan;
        final SchemaPlan[] prefixItemsPlans;
        /**
         * Creates evaluator for items/prefixItems schemas.
         */
        public ItemsEvaluator(SchemaPlan itemsPlan, SchemaPlan[] prefixItemsPlans) {
            this.itemsPlan = itemsPlan;
            this.prefixItemsPlans = prefixItemsPlans;
        }
        public SchemaPlan itemsPlan() { return itemsPlan; }
        public SchemaPlan[] prefixItemsPlans() {
            return prefixItemsPlans == null ? new SchemaPlan[0] : prefixItemsPlans.clone();
        }

        /**
         * Validates prefixItems and items schemas for array elements.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.ARRAY) return true;
            if (prefixItemsPlans == null && itemsPlan == null) return true;

//            final boolean[] result = new boolean[] {true};
//            boolean shouldAbort = NodeWalker.anyMatchInArray(instance.raw(), (i, sub) -> {
//                if (prefixItemsPlans != null && i < prefixItemsPlans.length) {
//                    InstancedNode subInstance = instance.inferSubByIndex(i, sub, ctx.reusedLeaf());
//                    PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
//                    boolean subResult = prefixItemsPlans[i].evaluate(subInstance, cps, ctx);
//                    result[0] = result[0] && subResult;
//                    if (!subResult && ctx.isFailFast()) return true;
//                    if (result[0]) instance.markEvaluated(i);
//                } else if (itemsPlan != null) {
//                    InstancedNode subInstance = instance.inferSubByIndex(i, sub, ctx.reusedLeaf());
//                    PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
//                    boolean subResult = itemsPlan.evaluate(subInstance, cps, ctx);
//                    result[0] = result[0] && subResult;
//                    if (!subResult && ctx.isFailFast()) return true;
//                    if (result[0]) instance.markEvaluated(i);
//                }
//                return false;
//            });
//            if (shouldAbort) return false;

            boolean result = true;
            Iterator<Object> it = NodeWalker.iteratorInArray(instance.raw());
            int i = 0;
            if (prefixItemsPlans != null) {
                for (; i < prefixItemsPlans.length && it.hasNext(); i++) {
                    Instance subInstance = instance.inferSubByIndex(i, it.next(), ctx.reusedLeaf());
                    PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
                    boolean subResult = prefixItemsPlans[i].evaluate(subInstance, cps, ctx);
                    result = result && subResult;
                    if (!subResult && ctx.isFailFast()) return false;
                }
                if (result) instance.markEvaluated(0, i);
            }

            if (itemsPlan != null) {
                for (; it.hasNext(); i++) {
                    Instance subInstance = instance.inferSubByIndex(i, it.next(), ctx.reusedLeaf());
                    PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
                    boolean subResult = itemsPlan.evaluate(subInstance, cps, ctx);
                    result = result && subResult;
                    if (!subResult && ctx.isFailFast()) return false;
                }
                if (result) instance.markEvaluated(0, i);
            }
            return result;
        }
    }


    // contains / minContains / maxContains
    final class ContainsEvaluator implements Evaluator {
        final PathSegment minContainsKeywordPs;
        final PathSegment maxContainsKeywordPs;
        final URI schemaUri;
        final SchemaPlan containsPlan;
        final int minContains;
        final int maxContains;
        final boolean explicitMinContains;
        /**
         * Creates evaluator for contains/minContains/maxContains.
         */
        public ContainsEvaluator(PathSegment minContainsKeywordPs, PathSegment maxContainsKeywordPs,
                                 URI schemaUri, SchemaPlan containsPlan, Integer minContains, Integer maxContains) {
            this.minContainsKeywordPs = minContainsKeywordPs;
            this.maxContainsKeywordPs = maxContainsKeywordPs;
            this.schemaUri = schemaUri;
            this.containsPlan = containsPlan;
            this.explicitMinContains = minContains != null;
            if (minContains != null) {
                this.minContains = minContains;
                if (minContains < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'minContains' keyword: value must be >= 0",
                            minContainsKeywordPs, schemaUri));
                }
            } else {
                this.minContains = 1;
            }
            if (maxContains != null) {
                this.maxContains = maxContains;
                if (maxContains < 0) {
                    throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                            "invalid 'maxContains' keyword: value must be >= 0",
                            maxContainsKeywordPs, schemaUri));
                }
            } else {
                this.maxContains = -1;
            }
        }
        public SchemaPlan containsPlan() { return containsPlan; }
        public int minContains() { return minContains; }
        public int maxContains() { return maxContains; }
        public boolean explicitMinContains() { return explicitMinContains; }

        /**
         * Validates contains/minContains/maxContains for arrays.
         * <p>
         * Per-item contains failures are probed in ignore-error mode; only final
         * aggregate cardinality errors are reported.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (instance.jsonType() != JsonType.ARRAY) return true;
            if (containsPlan == null) return true;

//            final int[] matches = new int[] {0};
//            NodeWalker.anyMatchInArray(instance.raw(), (i, sub) -> {
//                ctx.pushIgnoreError();
//                InstancedNode subInstance = instance.inferSubByIndex(i, sub, null);
//                PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
//                boolean result = containsPlan.evaluate(subInstance, cps, ctx);
//                ctx.popIgnoreError();
//                if (result) {
//                    instance.markEvaluated(i);
//                    matches[0]++;
//                    // Early exit: once minContains is met without an upper bound,
//                    // and no unevaluated tracking is active, further scanning is
//                    // unnecessary for contains semantics.
//                    if (matches[0] >= minContains && maxContains == -1 && instance.peekEvaluated() == null) {
//                        return true;
//                    }
//                }
//                return false;
//            });


            int matches = 0;
            Iterator<Object> it = NodeWalker.iteratorInArray(instance.raw());
            for (int i = 0; it.hasNext(); i++) {
                Object subActual = it.next();
                ctx.pushIgnoreError();
                boolean result;
                try {
                    Instance subInstance = instance.inferSubByIndex(i, subActual, ctx.reusedLeaf());
                    PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
                    result = containsPlan.evaluate(subInstance, cps, ctx);
                } finally {
                    ctx.popIgnoreError();
                }
                if (result) {
                    instance.markEvaluated(i);
                    matches++;
                    // Early exit: once minContains is met without an upper bound,
                    // and no unevaluated tracking is active, further scanning is
                    // unnecessary for contains semantics.
                    if (matches >= minContains && maxContains == -1
                            && instance.peekEvaluated() == null
                            && !ctx.isCollectAnnotations()) {
                        return true;
                    }
                }
            }

            if (matches < minContains) {
                ctx.addError(instance, ps, minContainsKeywordPs, schemaUri, "minContains",
                        ctx.needsErrorDetail() ? ("expected at least " + minContains + " matching items, found " + matches) : null);
                return false;
            }
            if (maxContains >= 0 && matches > maxContains) {
                ctx.addError(instance, ps, maxContainsKeywordPs, schemaUri, "maxContains",
                        ctx.needsErrorDetail() ? ("expected at most " + maxContains + " matching items, found " + matches) : null);
                return false;
            }
            return true;
        }
    }

    // if / then / else
    final class IfThenElseEvaluator implements Evaluator {
        final SchemaPlan ifPlan;
        final SchemaPlan thenPlan;
        final SchemaPlan elsePlan;
        /**
         * Creates evaluator for if/then/else keywords.
         */
        public IfThenElseEvaluator(SchemaPlan ifPlan, SchemaPlan thenPlan, SchemaPlan elsePlan) {
            this.ifPlan = ifPlan;
            this.thenPlan = thenPlan;
            this.elsePlan = elsePlan;
        }

        public SchemaPlan ifPlan() { return ifPlan; }
        public SchemaPlan thenPlan() { return thenPlan; }
        public SchemaPlan elsePlan() { return elsePlan; }

        /**
         * Applies then/else depending on whether if schema matches.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            if (ifPlan == null) return true;

            boolean result = true;
            EvaluationBits cousinEvaluated = instance.popEvaluated();
            instance.pushEvaluated();
            ctx.pushIgnoreError();
            boolean tested;
            try {
                tested = ifPlan.evaluate(instance, ps, ctx);
            } finally {
                ctx.popIgnoreError();
            }
            if (tested) {
                if (thenPlan != null) {
                    result = thenPlan.evaluate(instance, ps, ctx);
                }
                EvaluationBits ifThenEvaluated = instance.popEvaluated();
                if (result && cousinEvaluated != null && ifThenEvaluated != null)
                    cousinEvaluated.or(ifThenEvaluated);
            } else {
                EvaluationBits droppedEvaluated = instance.popEvaluated();
                if (elsePlan != null) {
                    instance.pushEvaluated();
                    result = elsePlan.evaluate(instance, ps, ctx);
                    EvaluationBits elseEvaluated = instance.popEvaluated();
                    if (result && cousinEvaluated != null && elseEvaluated != null)
                        cousinEvaluated.or(elseEvaluated);
                }
            }
            if (cousinEvaluated != null) instance.pushEvaluated(cousinEvaluated);
            return result;
        }
    }

    // allOf
    final class AllOfEvaluator implements Evaluator {
        final SchemaPlan[] allOfPlans;
        /**
         * Creates evaluator for allOf keyword.
         */
        public AllOfEvaluator(SchemaPlan[] allOfPlans) {
            this.allOfPlans = allOfPlans;
        }
        /** Returns a shallow copy of the planned branches. */
        public SchemaPlan[] plans() {
            return allOfPlans.clone();
        }

        /**
         * Requires all subschemas to match.
         * <p>
         * Evaluated-location marks are merged only when all branches succeed.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            boolean result = true;
            EvaluationBits[] evaluatedArr = null;
            EvaluationBits cousinEvaluated = instance.popEvaluated();
            if (cousinEvaluated != null) {
                evaluatedArr = new EvaluationBits[allOfPlans.length];
            }
            for (int i = 0; i < allOfPlans.length; i++) {
                SchemaPlan plan = allOfPlans[i];
                instance.pushEvaluated();
                boolean subResult = plan.evaluate(instance, ps, ctx);
                EvaluationBits childEvaluated = instance.popEvaluated();
                if (subResult && evaluatedArr != null && childEvaluated != null) evaluatedArr[i] = childEvaluated;
                result = result && subResult;
                if (!subResult && ctx.isFailFast()) {
                    if (cousinEvaluated != null) instance.pushEvaluated(cousinEvaluated);
                    return false;
                }
            }
            if (cousinEvaluated != null)
                instance.pushEvaluated(cousinEvaluated);
            if (result && evaluatedArr != null) {
                for (EvaluationBits evaluated : evaluatedArr) {
                    if (evaluated != null) cousinEvaluated.or(evaluated);
                }
            }
            return result;
        }
    }

    // anyOf
    final class AnyOfEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final SchemaPlan[] anyOfPlans;
        /**
         * Creates evaluator for anyOf keyword.
         */
        public AnyOfEvaluator(PathSegment keywordPs, URI schemaUri, SchemaPlan[] anyOfPlans) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.anyOfPlans = anyOfPlans;
        }
        /** Returns a shallow copy of the planned branches. */
        public SchemaPlan[] plans() {
            return anyOfPlans.clone();
        }

        /**
         * Requires at least one subschema to match.
         * <p>
         * Branch errors are probed in ignore-error mode; a single aggregate error
         * is emitted when no branch matches.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            boolean result = false;
            EvaluationBits[] evaluatedArr = null;
            EvaluationBits cousinEvaluated = instance.popEvaluated();
            if (cousinEvaluated != null) {
                evaluatedArr = new EvaluationBits[anyOfPlans.length];
            }
            for (int i = 0; i < anyOfPlans.length; i++) {
                SchemaPlan plan = anyOfPlans[i];
                instance.pushEvaluated();
                ctx.pushIgnoreError();
                boolean subResult;
                try {
                    subResult = plan.evaluate(instance, ps, ctx);
                } finally {
                    ctx.popIgnoreError();
                }
                EvaluationBits childEvaluated = instance.popEvaluated();
                if (subResult && evaluatedArr != null && childEvaluated != null) {
                    evaluatedArr[i] = childEvaluated;
                }
                if (subResult) {
                    result = true;
                    // Without evaluated tracking, one successful branch is enough.
                    if (cousinEvaluated == null && !ctx.isCollectAnnotations()) break;
                }
            }
            if (cousinEvaluated != null)
                instance.pushEvaluated(cousinEvaluated);
            if (result && evaluatedArr != null) {
                for (EvaluationBits evaluated : evaluatedArr) {
                    if (evaluated != null) cousinEvaluated.or(evaluated);
                }
            }
            if (!result) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "anyOf",
                        ctx.needsErrorDetail() ? ("expected at least one matching schema") : null);
            }
            return result;
        }
    }

    // oneOf
    final class OneOfEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final SchemaPlan[] oneOfPlans;
        /**
         * Creates evaluator for oneOf keyword.
         */
        public OneOfEvaluator(PathSegment keywordPs, URI schemaUri, SchemaPlan[] oneOfPlans) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.oneOfPlans = oneOfPlans;
        }
        /** Returns a shallow copy of the planned branches. */
        public SchemaPlan[] plans() {
            return oneOfPlans.clone();
        }

        /**
         * Requires exactly one subschema to match.
         * <p>
         * Branch errors are probed in ignore-error mode; evaluated-location marks
         * are merged only for successful single-match result.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            int matches = 0;
            EvaluationBits[] evaluatedArr = null;
            EvaluationBits cousinEvaluated = instance.popEvaluated();
            if (cousinEvaluated != null) {
                evaluatedArr = new EvaluationBits[oneOfPlans.length];
            }
            for (int i = 0; i < oneOfPlans.length; i++) {
                SchemaPlan plan = oneOfPlans[i];
                instance.pushEvaluated();
                ctx.pushIgnoreError();
                boolean subResult;
                try {
                    subResult = plan.evaluate(instance, ps, ctx);
                } finally {
                    ctx.popIgnoreError();
                }
                EvaluationBits childEvaluated = instance.popEvaluated();
                if (subResult && evaluatedArr != null && childEvaluated != null) evaluatedArr[i] = childEvaluated;
                if (subResult) {
                    matches++;
                    if (matches > 1) break;
                }
            }
            if (cousinEvaluated != null)
                instance.pushEvaluated(cousinEvaluated);
            if (matches == 1 && evaluatedArr != null) {
                for (EvaluationBits evaluated : evaluatedArr) {
                    if (evaluated != null) cousinEvaluated.or(evaluated);
                }
            }
            if (matches == 0) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "oneOf",
                        ctx.needsErrorDetail() ? ("expected exactly 1 matching schema, found 0") : null);
                return false;
            } else if (matches > 1) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "oneOf",
                        ctx.needsErrorDetail() ? ("expected exactly 1 matching schema, found at least " + matches) : null);
                return false;
            }
            return true;
        }
    }

    // not
    final class NotEvaluator implements Evaluator {
        final PathSegment keywordPs;
        final URI schemaUri;
        final SchemaPlan notPlan;
        /**
         * Creates evaluator for not keyword.
         */
        public NotEvaluator(PathSegment keywordPs, URI schemaUri, SchemaPlan notPlan) {
            this.keywordPs = keywordPs;
            this.schemaUri = schemaUri;
            this.notPlan = notPlan;
        }
        public SchemaPlan plan() { return notPlan; }

        /**
         * Fails when the subschema matches.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            instance.pushEvaluated();
            ctx.pushIgnoreError();
            boolean result;
            try {
                result = notPlan.evaluate(instance, ps, ctx);
            } finally {
                ctx.popIgnoreError();
            }
            instance.popEvaluated();

            if (result) {
                ctx.addError(instance, ps, keywordPs, schemaUri, "not",
                        ctx.needsErrorDetail() ? ("schema in 'not' matched") : null);
                return false;
            }
            return true;
        }
    }

    // unevaluatedProperties / unevaluatedItems
    final class UnevaluatedEvaluator implements Evaluator {
        final SchemaPlan unevaluatedPropertiesPlan;
        final SchemaPlan unevaluatedItemsPlan;
        public UnevaluatedEvaluator(SchemaPlan unevaluatedPropertiesPlan,
                                    SchemaPlan unevaluatedItemsPlan) {
            this.unevaluatedPropertiesPlan = unevaluatedPropertiesPlan;
            this.unevaluatedItemsPlan = unevaluatedItemsPlan;
        }
        public SchemaPlan unevaluatedPropertiesPlan() { return unevaluatedPropertiesPlan; }
        public SchemaPlan unevaluatedItemsPlan() { return unevaluatedItemsPlan; }

        /**
         * Validates unevaluated properties/items against fallback schemas.
         * <p>
         * Uses merged evaluated bitset from prior keywords and propagates newly
         * evaluated marks back to parent scope.
         */
        @Override
        public boolean evaluate(Instance instance, PathSegment ps, ValidationContext ctx) {
            EvaluationBits merged = instance.mergedEvaluated();
            boolean result = true;

            try {
                if (unevaluatedPropertiesPlan != null && instance.jsonType() == JsonType.OBJECT) {
                    // A fully evaluated object requires neither a second traversal nor getters.
                    if (!merged.covers(NodeWalker.sizeInObject(instance.raw()))) {
                        result = evaluateObject(instance, merged, ps, ctx);
                    }
                    if (!result && ctx.isFailFast()) return false;
                }

                if (unevaluatedItemsPlan != null && instance.jsonType() == JsonType.ARRAY) {
                    Iterator<Object> it = NodeWalker.iteratorInArray(instance.raw());
                    for (int i = 0; it.hasNext(); i++) {
                        Object subActual = it.next();
                        if (!merged.get(i)) {
                            Instance subInstance = instance.inferSubByIndex(i, subActual, ctx.reusedLeaf());
                            PathSegment cps = ps == null ? null : new PathSegment.Index(ps, i);
                            boolean subResult = unevaluatedItemsPlan.evaluate(subInstance, cps, ctx);
                            if (subResult) instance.markEvaluated(i);
                            result &= subResult;
                            if (!subResult && ctx.isFailFast()) return false;
                        }
                    }
                }
                return result;
            } finally {
                EvaluationBits curEvaluated = instance.popEvaluated();
                EvaluationBits parentEvaluated = instance.peekEvaluated();
                if (parentEvaluated != null && curEvaluated != null) parentEvaluated.or(curEvaluated);
            }
        }

        @SuppressWarnings("unchecked")
        private boolean evaluateObject(Instance instance, EvaluationBits merged,
                                       PathSegment ps, ValidationContext ctx) {
            Object node = instance.raw();
            if (node instanceof Map) {
                return evaluateEntries(instance, ((Map<String, Object>) node).entrySet(), merged, ps, ctx);
            }
            if (node.getClass() == JsonObject.class) {
                return evaluateEntries(instance, ((JsonObject) node).entrySet(), merged, ps, ctx);
            }
            TypeInfo typeInfo = instance.typeInfo();
            if (typeInfo.pojoInfo != null) {
                return evaluatePojo(instance, typeInfo.pojoInfo, merged, ps, ctx);
            }
            if (typeInfo.externalNode != null) {
                return evaluateEntries(instance, typeInfo.externalNode.entrySetInObject(node), merged, ps, ctx);
            }
            throw new NodeException("expected object node");
        }

        private boolean evaluateEntries(Instance instance, Iterable<? extends Map.Entry<String, Object>> entries,
                                        EvaluationBits merged, PathSegment ps, ValidationContext ctx) {
            boolean result = true;
            int propIdx = 0;
            for (Map.Entry<String, Object> entry : entries) {
                if (!merged.get(propIdx)) {
                    boolean valid = evaluateProperty(instance, propIdx, entry.getKey(), entry.getValue(),
                            null, ps, ctx);
                    result &= valid;
                    if (!valid && ctx.isFailFast()) return false;
                }
                propIdx++;
            }
            return result;
        }

        private boolean evaluatePojo(Instance instance, PojoInfo pojo, EvaluationBits merged,
                                     PathSegment ps, ValidationContext ctx) {
            Object node = instance.raw();
            boolean result = true;
            int propIdx = 0;
            for (PropertyInfo property : pojo.gettableProperties) {
                if (instance.containsProperty(propIdx) && !merged.get(propIdx)) {
                    // Avoid invoking getters for properties already evaluated.
                    boolean valid = evaluateProperty(instance, propIdx, property.name,
                            property.invokeGetter(node), property, ps, ctx);
                    result &= valid;
                    if (!valid && ctx.isFailFast()) return false;
                }
                propIdx++;
            }
            if (pojo.isJojo) {
                Map<String, Object> dynamic = InternalAccess.dynamicMembers((JsonObject) node);
                if (dynamic != null) {
                    for (Map.Entry<String, Object> entry : dynamic.entrySet()) {
                        if (!merged.get(propIdx)) {
                            boolean valid = evaluateProperty(instance, propIdx, entry.getKey(),
                                    entry.getValue(), null, ps, ctx);
                            result &= valid;
                            if (!valid && ctx.isFailFast()) return false;
                        }
                        propIdx++;
                    }
                }
            }
            return result;
        }

        private boolean evaluateProperty(Instance instance, int propIdx, String key, Object value,
                                         PropertyInfo property, PathSegment ps, ValidationContext ctx) {
            Instance subInstance = instance.inferSubByKey(key, value, property, ctx.reusedLeaf());
            PathSegment cps = ps == null ? null : new PathSegment.Name(ps, key);
            boolean valid = unevaluatedPropertiesPlan.evaluate(subInstance, cps, ctx);
            if (valid) instance.markEvaluated(propIdx);
            return valid;
        }
    }

}
