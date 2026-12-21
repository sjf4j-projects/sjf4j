package org.sjf4j.schema;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.path.PathSegment;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.exception.NodeException;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;


/**
 * Compilation helpers that translate schema keywords into evaluator pipelines.
 * <p>
 * These utilities normalize subschema nodes, resolve references, and build the
 * ordered evaluator list executed at validation time. Planning errors throw
 * {@link SchemaException} with a keyword location and schema resource URI;
 * ordinary instance mismatches are reported later as validation messages.
 */
public final class SchemaPlanner {

    private static final AtomicLong ANONYMOUS_SCHEMA_IDS = new AtomicLong(10000);

    static SchemaPlan buildPlan(SchemaResource resource, SchemaRegistry registry) {
        if (resource.schema instanceof BooleanSchema) {
            return SchemaPlan.of(resource.canonicalUri, PathSegment.Root.INSTANCE, (BooleanSchema) resource.schema);
        }
        PlanningContext context = new PlanningContext(registry == null ? new SchemaRegistry() : registry);
        return _buildPlan(resource, context);
    }

    private static SchemaPlan _buildPlan(SchemaResource resource, PlanningContext context) {
        URI retrievalUri = resource.retrievalUri;
        URI resourceUri = resource.canonicalUri;
        if (retrievalUri == null && (resourceUri == null || !resourceUri.isAbsolute())) {
            URI base = URI.create("sjf4j:/schema-" + ANONYMOUS_SCHEMA_IDS.incrementAndGet() + "/");
            resourceUri = SchemaUtil.resolveUri(base, resourceUri);
            resource = resource.withCanonicalUri(resourceUri);
        }
        String key = SchemaUtil.normalizeUriKey(resourceUri);
        SchemaPlan plan = context.findPlan(key);
        return plan != null ? plan : _buildAndBind(resource.schema, resource, PathSegment.Root.INSTANCE,
                null, key, context);
    }

    /** Constructs and binds a resource or an explicitly selected pointer target. */
    private static SchemaPlan _buildAndBind(Object node, SchemaResource resource, PathSegment ps,
                                            SchemaPlan ancestor, String key, PlanningContext context) {
        context.enter();
        int refStart = context.refEvaluators.size();
        int dynamicRefStart = context.dynamicRefEvaluators.size();
        try {
            boolean root = ancestor == null;
            Map<String, SchemaPlan> paths = new HashMap<>();
            SchemaPlan plan = _buildNodePlan(node, resource, ps,
                    root ? new HashMap<>() : new HashMap<>(ancestor.byAnchorPlans),
                    root ? new HashMap<>() : new HashMap<>(ancestor.byDynamicAnchorPlans),
                    paths, context, root ? context.registry.getDefaultDialect() : ancestor.dialect,
                    root ? null : ancestor.vocabulary);
            if (root) {
                context.putPlan(resource.canonicalUri, plan);
                if (resource.retrievalUri != null && !resource.retrievalUri.equals(resource.canonicalUri)) {
                    context.putPlan(resource.retrievalUri, plan);
                }
            } else {
                // Unindexed pointers cannot introduce new resources.
                for (SchemaPlan child : paths.values()) {
                    if (child.resource != null && child.resource != resource) return null;
                }
                context.putPlan(key, plan);
            }
            _bindDeferredRefs(context, refStart, dynamicRefStart);
            return plan;
        } finally {
            context.clearRefs(refStart, dynamicRefStart);
            context.leave();
        }
    }

    /** Plans an uncached resource and publishes it only after fragment resolution succeeds. */
    static SchemaPlan resolve(SchemaRegistry registry, String id, String fragment,
                              SchemaLoader loader) {
        PlanningContext context = new PlanningContext(registry, loader);
        SchemaPlan root = _resolveResource(id, context);
        if (root == null) return null;
        SchemaPlan plan = _resolveFragment(root, fragment, context);
        if (plan == null) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                    "cannot resolve schema fragment '#" + fragment + "'",
                    PathSegment.Root.INSTANCE, root.resourceUri));
        }
        context.register();
        SchemaPlan published = registry.findPlan(id);
        SchemaPlan indexed = registry.findFragment(published, fragment);
        return indexed == null ? plan : indexed;
    }

    private static SchemaPlan _resolveResource(String id, PlanningContext context) {
        SchemaPlan plan = context.findPlan(id);
        if (plan != null) return plan;
        SchemaRegistry registry = context.registry;
        plan = registry.findPlan(id);
        if (plan != null) return plan;

        SchemaResource resource = registry.findResource(id);
        if (resource == null && context.loader != null) {
            URI uri = URI.create(id);
            JsonSchema schema = context.loader.supports(uri) ? context.loader.load(uri) : null;
            if (schema != null) {
                registry.index(uri, schema);
                // Boolean schemas are indexed directly as plans.
                plan = registry.findPlan(id);
                if (plan != null) return plan;
                resource = registry.findResource(id);
            }
        }
        if (resource == null) {
            return registry == GlobalSchemas.REGISTRY
                    ? null : GlobalSchemas.REGISTRY.resolve(id, null);
        }
        if (resource.schema instanceof BooleanSchema) {
            plan = SchemaPlan.of(resource.canonicalUri, PathSegment.Root.INSTANCE, (BooleanSchema) resource.schema);
            context.putPlan(resource.canonicalUri, plan);
            return plan;
        }

        // An indexed alias may point to an already planned canonical resource.
        String canonical = SchemaUtil.normalizeUriKey(resource.canonicalUri);
        plan = context.findPlan(canonical);
        if (plan == null) {
            plan = registry.findPlan(canonical);
        }
        if (plan != null && !resource.sameResource(plan.resource)) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_CONFLICT,
                    "duplicate schema uri '" + canonical + "'", PathSegment.Root.INSTANCE, URI.create(canonical)));
        }
        if (plan == null) plan = _buildPlan(resource, context);
        context.putPlan(URI.create(id), plan);
        return plan;
    }

    /**
     * Compiles one schema object into an ordered evaluator list.
     * <p>
     * Order matters because some keywords produce evaluated-location marks that
     * are consumed by later keywords (for example unevaluated*). All plans in
     * the same schema resource share the same anchor, dynamic-anchor, and
     * pointer lookup maps. Named anchors and dynamic anchors share one fragment
     * namespace, so duplicate names in the same resource are rejected.
     */
    private static SchemaPlan _buildPlan(ObjectSchema schema, SchemaResource resource, PathSegment ps,
                                         Map<String, SchemaPlan> byAnchorPlans,
                                         Map<String, SchemaPlan> byDynamicAnchorPlans,
                                         Map<String, SchemaPlan> byPathPlans,
                                         PlanningContext context, SchemaDialect dialect,
                                         Map<String, Boolean> vocabulary) {
        URI resourceUri = resource.canonicalUri;

        // $defs / definitions
        if (_allowsKeyword(dialect, vocabulary, "$defs")) {
            _buildPlanMapByKey("$defs", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
        }
        _buildPlanMapByKey("definitions", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);

        // $anchor
        String anchor = schema.getString("$anchor");
        if (anchor == null) {
            String id = schema.getId();
            if (id != null && id.contains("#")) {
                anchor = URI.create(id).getFragment();
            }
        }

        // $dynamicAnchor / $recursiveAnchor
        String dynamicAnchor = schema.getString("$dynamicAnchor");
        if (dynamicAnchor == null && dialect == SchemaDialect.DRAFT_2019_09 &&
                _allowsKeyword(dialect, vocabulary, "$recursiveAnchor") && Boolean.TRUE.equals(schema.getBoolean("$recursiveAnchor"))) {
            dynamicAnchor = "";
        }

        // Build evaluators
        List<Evaluator> evaluators = new ArrayList<>();

        // $ref
        String ref = schema.getString("$ref");
        if (ref != null && _allowsKeyword(dialect, vocabulary, "$ref")) {
            Evaluator.RefEvaluator evaluator = new Evaluator.RefEvaluator(new PathSegment.Name(ps, "$ref"), resourceUri, ref);
            evaluators.add(evaluator);
            context.refEvaluators.add(evaluator);

            if (dialect == SchemaDialect.DRAFT_07) {
                // end up
                SchemaPlan plan = SchemaPlan.of(resourceUri, ps, evaluators, dynamicAnchor,
                        byAnchorPlans, byDynamicAnchorPlans, byPathPlans,
                        schema, dialect, vocabulary, null, resource);
                byPathPlans.put(ps.rootedPointerExpr(), plan);
                return plan;
            }
        }

        // $dynamicRef / $recursiveRef
        String dynamicRef = schema.getString("$dynamicRef");
        if (dynamicRef == null && dialect == SchemaDialect.DRAFT_2019_09
                && _allowsKeyword(dialect, vocabulary, "$recursiveRef")) {
            dynamicRef = schema.getString("$recursiveRef");
        }
        if (dynamicRef != null && _allowsKeyword(dialect, vocabulary, "$dynamicRef")) {
            Evaluator.DynamicRefEvaluator evaluator = new Evaluator.DynamicRefEvaluator(
                    new PathSegment.Name(ps, "$dynamicRef"), resourceUri, dynamicRef);
            evaluators.add(evaluator);
            context.dynamicRefEvaluators.add(evaluator);
        } else if (dynamicRef != null && dialect == SchemaDialect.DRAFT_2019_09
                && _allowsKeyword(dialect, vocabulary, "$recursiveRef")) {
            Evaluator.DynamicRefEvaluator evaluator = new Evaluator.DynamicRefEvaluator(
                    new PathSegment.Name(ps, "$recursiveRef"), resourceUri, dynamicRef);
            evaluators.add(evaluator);
            context.dynamicRefEvaluators.add(evaluator);
        }

        // format
        String format = schema.getString("format");
        if (format != null && _allowsFormatKeyword(vocabulary)) {
            evaluators.add(new Evaluator.FormatEvaluator(new PathSegment.Name(ps, "format"), resourceUri,
                    format, _isFormatAssertionEnabled(vocabulary), context.regexEngine));
        }

        // contentEncoding / contentMediaType (draft7 optional support)
        if (dialect == SchemaDialect.DRAFT_07) {
            String contentEncoding = _allowsKeyword(dialect, vocabulary, "contentEncoding")
                    ? schema.getString("contentEncoding")
                    : null;
            String contentMediaType = _allowsKeyword(dialect, vocabulary, "contentMediaType")
                    ? schema.getString("contentMediaType")
                    : null;
            if (contentEncoding != null || contentMediaType != null) {
                evaluators.add(new Evaluator.ContentEvaluator(
                        new PathSegment.Name(ps, "contentEncoding"),
                        new PathSegment.Name(ps, "contentMediaType"),
                        resourceUri, contentEncoding, contentMediaType));
            }
        }

        // type
        Object type = schema.getNode("type");
        if (type != null && _allowsKeyword(dialect, vocabulary, "type")) {
            evaluators.add(new Evaluator.TypeEvaluator(new PathSegment.Name(ps, "type"), resourceUri, type));
        }

        // const
        if (schema.containsKey("const") && _allowsKeyword(dialect, vocabulary, "const")) {
            evaluators.add(new Evaluator.ConstEvaluator(new PathSegment.Name(ps, "const"), resourceUri,
                    schema.getNode("const")));
        }

        // enum
        Object[] enumValues = schema.getArray("enum");
        if (enumValues != null && _allowsKeyword(dialect, vocabulary, "enum")) {
            evaluators.add(new Evaluator.EnumEvaluator(new PathSegment.Name(ps, "enum"), resourceUri, enumValues));
        }

        // minimum maximum exclusiveMinimum exclusiveMaximum
        Number minimum = schema.getNumber("minimum");
        Number maximum = schema.getNumber("maximum");
        Number exclusiveMinimum = schema.getNumber("exclusiveMinimum");
        Number exclusiveMaximum = schema.getNumber("exclusiveMaximum");
        if (_allowsKeyword(dialect, vocabulary, "minimum") &&
                (minimum != null || maximum != null || exclusiveMinimum != null || exclusiveMaximum != null)) {
            evaluators.add(new Evaluator.NumberEvaluator(
                    new PathSegment.Name(ps, "minimum"),
                    new PathSegment.Name(ps, "maximum"),
                    new PathSegment.Name(ps, "exclusiveMinimum"),
                    new PathSegment.Name(ps, "exclusiveMaximum"),
                    resourceUri, minimum, maximum, exclusiveMinimum, exclusiveMaximum));
        }

        // multipleOf
        Number multipleOf = schema.getNumber("multipleOf");
        if (multipleOf != null && _allowsKeyword(dialect, vocabulary, "multipleOf")) {
            evaluators.add(new Evaluator.MultipleOfEvaluator(new PathSegment.Name(ps, "multipleOf"), resourceUri,
                    multipleOf));
        }

        // minLength maxLength
        Integer minLength = schema.getInt("minLength");
        Integer maxLength = schema.getInt("maxLength");
        if (_allowsKeyword(dialect, vocabulary, "minLength") && (minLength != null || maxLength != null)) {
            evaluators.add(new Evaluator.StringEvaluator(new PathSegment.Name(ps, "minLength"),
                    new PathSegment.Name(ps, "maxLength"), resourceUri, minLength, maxLength));
        }

        // pattern
        String pattern = schema.getString("pattern");
        if (pattern != null && _allowsKeyword(dialect, vocabulary, "pattern")) {
            evaluators.add(new Evaluator.PatternEvaluator(new PathSegment.Name(ps, "pattern"), resourceUri,
                    pattern, context.regexEngine));
        }

        // minProperties / maxProperties
        Integer minProperties = schema.getInt("minProperties");
        Integer maxProperties = schema.getInt("maxProperties");
        if (_allowsKeyword(dialect, vocabulary, "minProperties") && (minProperties != null || maxProperties != null)) {
            evaluators.add(new Evaluator.ObjectEvaluator(
                    new PathSegment.Name(ps, "minProperties"),
                    new PathSegment.Name(ps, "maxProperties"),
                    resourceUri, minProperties, maxProperties));
        }

        // required / dependentRequired
        String[] required = _allowsKeyword(dialect, vocabulary, "required")
                ? schema.getArray("required", String.class)
                : null;
        Map<String, String[]> dependentRequired = _allowsKeyword(dialect, vocabulary, "dependentRequired")
                ? schema.getMap("dependentRequired", String[].class)
                : null;
        if (required != null || dependentRequired != null) {
            evaluators.add(new Evaluator.RequiredEvaluator(
                    new PathSegment.Name(ps, "required"),
                    new PathSegment.Name(ps, "dependentRequired"),
                    resourceUri, required, dependentRequired));
        }

        // properties / patternProperties / additionalProperties
        Map<String, SchemaPlan> properties = _allowsKeyword(dialect, vocabulary, "properties")
                ? _buildPlanMapByKey("properties", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        Map<String, SchemaPlan> patternProperties = _allowsKeyword(dialect, vocabulary, "patternProperties")
                ? _buildPlanMapByKey("patternProperties", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        SchemaPlan additionalProperties = _allowsKeyword(dialect, vocabulary, "additionalProperties")
                ? _buildPlanByKey("additionalProperties", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (properties != null || patternProperties != null || additionalProperties != null) {
            evaluators.add(new Evaluator.PropertiesEvaluator(new PathSegment.Name(ps, "patternProperties"), resourceUri,
                    properties, patternProperties, additionalProperties, context.regexEngine));
        }

        // dependentSchemas
        Map<String, SchemaPlan> dependentPlans = _allowsKeyword(dialect, vocabulary, "dependentSchemas")
                ? _buildPlanMapByKey("dependentSchemas", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (dependentPlans != null) {
            evaluators.add(new Evaluator.DependentSchemasEvaluator(dependentPlans));
        }

        // dependencies
        Object dependenciesNode = schema.getNode("dependencies");
        Map<String, String[]> dependenciesRequired = null;
        Map<String, SchemaPlan> dependenciesPlans = null;
        if (dependenciesNode != null && JsonType.of(dependenciesNode).isObject()) {
            PathSegment cps = new PathSegment.Name(ps, "dependencies");
            for (Map.Entry<String, Object> entry : NodeWalker.entrySetInObject(dependenciesNode)) {
                Object value = entry.getValue();
                JsonType valueType = JsonType.of(value);
                if (valueType.isArray()) {
                    if (dependenciesRequired == null) dependenciesRequired = new LinkedHashMap<>();
                    dependenciesRequired.put(entry.getKey(), NodeMapper.toArray(value, String.class, NodeConfig.DEFAULT));
                } else if (valueType.isObject() || valueType.isBoolean()) {
                    if (dependenciesPlans == null) dependenciesPlans = new LinkedHashMap<>();
                    PathSegment ccps = new PathSegment.Name(cps, entry.getKey());
                    SchemaPlan childPlan = _buildPlanFromNode(value, resource, ccps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
                    dependenciesPlans.put(entry.getKey(), childPlan);
                }
            }
        }
        if (dependenciesRequired != null || dependenciesPlans != null) {
            evaluators.add(new Evaluator.DependenciesEvaluator(new PathSegment.Name(ps, "dependencies"), resourceUri,
                    dependenciesRequired, dependenciesPlans));
        }

        // propertyNames
        SchemaPlan propertyNamesPlan = _allowsKeyword(dialect, vocabulary, "propertyNames")
                ? _buildPlanByKey("propertyNames", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (propertyNamesPlan != null) {
            evaluators.add(new Evaluator.PropertyNamesEvaluator(new PathSegment.Name(ps, "propertyNames"), resourceUri,
                    propertyNamesPlan));
        }

        // minItems / maxItems / uniqueItems
        Integer minItems = schema.getInt("minItems");
        Integer maxItems = schema.getInt("maxItems");
        Boolean uniqueItems = schema.getBoolean("uniqueItems");
        if (_allowsKeyword(dialect, vocabulary, "minItems")
                && (minItems != null || maxItems != null || uniqueItems != null)) {
            evaluators.add(new Evaluator.ArrayEvaluator(
                    new PathSegment.Name(ps, "minItems"),
                    new PathSegment.Name(ps, "maxItems"),
                    new PathSegment.Name(ps, "uniqueItems"),
                    resourceUri, minItems, maxItems, uniqueItems));
        }

        // items / prefixItems
        SchemaPlan itemsPlan = null;
        Object itemsNode = schema.getNode("items");
        if (_allowsKeyword(dialect, vocabulary, "items") && schema.containsKey("items")) {
            if (!((dialect == SchemaDialect.DRAFT_2019_09 || dialect == SchemaDialect.DRAFT_07)
                    && itemsNode != null && JsonType.of(itemsNode).isArray())) {
                itemsPlan = _buildPlanFromNode(itemsNode, resource, new PathSegment.Name(ps, "items"),
                        byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
            }
        }
        SchemaPlan[] prefixItemsPlans = _allowsKeyword(dialect, vocabulary, "prefixItems")
                ? _buildPlanArrayByKey("prefixItems", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if ((dialect == SchemaDialect.DRAFT_2019_09 || dialect == SchemaDialect.DRAFT_07)
                && prefixItemsPlans == null && _allowsKeyword(dialect, vocabulary, "items")) {
            if (itemsNode != null && JsonType.of(itemsNode).isArray()) {
                prefixItemsPlans = _buildPlanArrayByKey("items", schema, resource, ps,
                        byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
            }
            if (prefixItemsPlans != null && itemsPlan == null && _allowsKeyword(dialect, vocabulary, "items")) {
                itemsPlan = _buildPlanByKey("additionalItems", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
            }
        }
        if (itemsPlan != null || prefixItemsPlans != null) {
            evaluators.add(new Evaluator.ItemsEvaluator(itemsPlan, prefixItemsPlans));
        }

        // contains / minContains / maxContains
        SchemaPlan containsPlan = _allowsKeyword(dialect, vocabulary, "contains")
                ? _buildPlanByKey("contains", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        Integer minContains = _allowsKeyword(dialect, vocabulary, "minContains")
                ? schema.getInt("minContains") : null;
        Integer maxContains = _allowsKeyword(dialect, vocabulary, "maxContains")
                ? schema.getInt("maxContains") : null;
        if ((_allowsKeyword(dialect, vocabulary, "contains") || _allowsKeyword(dialect, vocabulary, "minContains")) &&
                (containsPlan != null || minContains != null || maxContains != null)) {
            evaluators.add(new Evaluator.ContainsEvaluator(
                    new PathSegment.Name(ps, "minContains"),
                    new PathSegment.Name(ps, "maxContains"),
                    resourceUri, containsPlan, minContains, maxContains));
        }

        // if / then / else
        SchemaPlan ifPlan = _allowsKeyword(dialect, vocabulary, "if")
                ? _buildPlanByKey("if", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        SchemaPlan thenPlan = _allowsKeyword(dialect, vocabulary, "then")
                ? _buildPlanByKey("then", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        SchemaPlan elsePlan = _allowsKeyword(dialect, vocabulary, "else")
                ? _buildPlanByKey("else", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (ifPlan != null || thenPlan != null || elsePlan != null) {
            evaluators.add(new Evaluator.IfThenElseEvaluator(ifPlan, thenPlan, elsePlan));
        }

        // allOf
        SchemaPlan[] allOfPlans = _allowsKeyword(dialect, vocabulary, "allOf")
                ? _buildPlanArrayByKey("allOf", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (allOfPlans != null) {
            evaluators.add(new Evaluator.AllOfEvaluator(allOfPlans));
        }

        // anyOf
        SchemaPlan[] anyOfPlans = _allowsKeyword(dialect, vocabulary, "anyOf")
                ? _buildPlanArrayByKey("anyOf", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (anyOfPlans != null) {
            evaluators.add(new Evaluator.AnyOfEvaluator(new PathSegment.Name(ps, "anyOf"), resourceUri, anyOfPlans));
        }

        // oneOf
        SchemaPlan[] oneOfPlans = _allowsKeyword(dialect, vocabulary, "oneOf")
                ? _buildPlanArrayByKey("oneOf", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (oneOfPlans != null) {
            evaluators.add(new Evaluator.OneOfEvaluator(new PathSegment.Name(ps, "oneOf"), resourceUri, oneOfPlans));
        }

        // not
        SchemaPlan notPlan = _allowsKeyword(dialect, vocabulary, "not")
                ? _buildPlanByKey("not", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (notPlan != null) {
            evaluators.add(new Evaluator.NotEvaluator(new PathSegment.Name(ps, "not"), resourceUri, notPlan));
        }

        // Static annotations are planned once and never enter the evaluator loop.
        // The content vocabulary only annotates string instances; contentSchema
        // additionally requires a declared, active contentMediaType.
        List<SchemaPlan.Annotation> annotationEntries = null;
        for (String key : VocabularyRegistry.ANNOTATION_KEYWORDS) {
            if (!schema.containsKey(key)) continue;
            boolean enabled = "format".equals(key)
                    ? _allowsFormatKeyword(vocabulary)
                    : _allowsKeyword(dialect, vocabulary, key);
            if (!enabled) continue;
            if ("contentSchema".equals(key)
                    && (!schema.containsKey("contentMediaType")
                    || !_allowsKeyword(dialect, vocabulary, "contentMediaType"))) {
                continue;
            }
            if (annotationEntries == null) annotationEntries = new ArrayList<>();
            boolean stringOnly = "format".equals(key) || key.startsWith("content");
            annotationEntries.add(new SchemaPlan.Annotation(
                    key, schema.getNode(key), new PathSegment.Name(ps, key),
                    resourceUri, stringOnly));
        }

        // Unrecognized keywords are annotations regardless of their spelling.
        // Known keywords disabled by the dialect/vocabulary are not unknown.
        for (Map.Entry<String, Object> entry : schema.entrySet()) {
            String key = entry.getKey();
            if (VocabularyRegistry.isKnownKeyword(key)) continue;
            if (annotationEntries == null) annotationEntries = new ArrayList<>();
            annotationEntries.add(new SchemaPlan.Annotation(
                    key, entry.getValue(), new PathSegment.Name(ps, key),
                    resourceUri, false));
        }

        SchemaPlan.Annotation[] annotations = annotationEntries == null
                ? null
                : annotationEntries.toArray(new SchemaPlan.Annotation[0]);

        // unevaluatedProperties / unevaluatedItems
        SchemaPlan unevaluatedPropertiesPlan = _allowsKeyword(dialect, vocabulary, "unevaluatedProperties")
                ? _buildPlanByKey("unevaluatedProperties", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        SchemaPlan unevaluatedItemsPlan = _allowsKeyword(dialect, vocabulary, "unevaluatedItems")
                ? _buildPlanByKey("unevaluatedItems", schema, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary)
                : null;
        if (unevaluatedPropertiesPlan != null || unevaluatedItemsPlan != null) {
            evaluators.add(new Evaluator.UnevaluatedEvaluator(unevaluatedPropertiesPlan, unevaluatedItemsPlan));
        }

        // end up
        SchemaPlan plan = SchemaPlan.of(resourceUri, ps, evaluators, dynamicAnchor,
                byAnchorPlans, byDynamicAnchorPlans, byPathPlans,
                schema, dialect, vocabulary, annotations, resource);
        if (anchor != null) _putNamedFragment(byAnchorPlans, anchor, plan, "$anchor", resourceUri, ps);
        if (dynamicAnchor != null) {
            _putNamedFragment(byAnchorPlans, dynamicAnchor, plan, "$dynamicAnchor", resourceUri, ps);
            byDynamicAnchorPlans.put(dynamicAnchor, plan);
        }
        byPathPlans.put(ps.rootedPointerExpr(), plan);
        return plan;
    }

    private static void _putNamedFragment(Map<String, SchemaPlan> byAnchorPlans, String fragment,
                                          SchemaPlan plan, String keyword, URI resourceUri, PathSegment ps) {
        SchemaPlan old = byAnchorPlans.putIfAbsent(fragment, plan);
        if (old != null) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_CONFLICT,
                    "duplicate named fragment '" + fragment + "' from " + keyword,
                    ps, resourceUri));
        }
    }

    /**
     * Compiles a map of subschemas from the given keyword.
     * <p>
     * Returned plans stay in the current schema resource unless a child schema
     * declares its own {@code $id}, in which case that child starts a new
     * resource with its own fragment space.
     */
    private static Map<String, SchemaPlan> _buildPlanMapByKey(String key, ObjectSchema schema, SchemaResource resource, PathSegment ps,
                                                              Map<String, SchemaPlan> byAnchorPlans,
                                                              Map<String, SchemaPlan> byDynamicAnchorPlans,
                                                              Map<String, SchemaPlan> byPathPlans,
                                                              PlanningContext context,
                                                              SchemaDialect dialect, Map<String, Boolean> vocabulary) {
        URI resourceUri = resource.canonicalUri;
        Object objectNode = schema.getNode(key);
        if (objectNode == null) return null;

        PathSegment cps = new PathSegment.Name(ps, key);
        if (!JsonType.of(objectNode).isObject()) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                    "invalid schema node: expected JSON object, but found '" + objectNode.getClass().getName() + "'",
                    cps, resourceUri));
        }

        Map<String, SchemaPlan> planMap = new LinkedHashMap<>();
        NodeWalker.forEachObject(objectNode, (k, subNode) -> {
            PathSegment ccps = new PathSegment.Name(cps, k);
            SchemaPlan plan = _buildPlanFromNode(subNode, resource, ccps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
            planMap.put(k, plan);
        });
        return planMap;
    }

    /**
     * Compiles an array of subschemas from the given keyword.
     * <p>
     * Returned plans stay in the current schema resource unless an item schema
     * declares its own {@code $id}, in which case that item starts a new
     * resource with its own fragment space.
     */
    private static SchemaPlan[] _buildPlanArrayByKey(String key, ObjectSchema schema, SchemaResource resource, PathSegment ps,
                                                     Map<String, SchemaPlan> byAnchorPlans,
                                                     Map<String, SchemaPlan> byDynamicAnchorPlans,
                                                     Map<String, SchemaPlan> byPathPlans,
                                                     PlanningContext context,
                                                     SchemaDialect dialect, Map<String, Boolean> vocabulary) {
        URI resourceUri = resource.canonicalUri;
        Object arrayNode = schema.getNode(key);
        if (arrayNode == null) return null;

        PathSegment cps = new PathSegment.Name(ps, key);
        if (!JsonType.of(arrayNode).isArray()) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                    "invalid schema node: expected JSON array, but found '" + arrayNode.getClass().getName() + "'",
                    cps, resourceUri));
        }
        int size = NodeWalker.sizeInArray(arrayNode);
        context.checkRemainingSchemas(size);
        SchemaPlan[] planArr = new SchemaPlan[size];
        Iterator<Object> items = NodeWalker.iteratorInArray(arrayNode);
        for (int i = 0; i < size; i++) {
            Object subNode = items.next();
            PathSegment ccps = new PathSegment.Index(cps, i);
            planArr[i] = _buildPlanFromNode(subNode, resource, ccps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
        }
        return planArr;
    }

    /**
     * Compiles one subschema from the given keyword and writes back if needed.
     */
    private static SchemaPlan _buildPlanByKey(String key, ObjectSchema schema, SchemaResource resource, PathSegment ps,
                                              Map<String, SchemaPlan> byAnchorPlans,
                                              Map<String, SchemaPlan> byDynamicAnchorPlans,
                                              Map<String, SchemaPlan> byPathPlans,
                                              PlanningContext context,
                                              SchemaDialect dialect, Map<String, Boolean> vocabulary) {
        if (!schema.containsKey(key)) return null;
        Object subNode = schema.getNode(key);
        PathSegment cps = new PathSegment.Name(ps, key);
        return _buildPlanFromNode(subNode, resource, cps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
    }

    /**
     * Compiles a schema node into a {@link SchemaPlan}.
     * <p>
     * Boolean nodes compile as inline boolean plans. Object nodes stay in the
     * current resource unless they declare {@code $id}; a nested {@code $id}
     * starts a new schema resource and resets fragment lookup to that resource
     * root. Null/other types are invalid for schema positions.
     */
    private static SchemaPlan _buildPlanFromNode(Object node, SchemaResource resource, PathSegment ps,
                                                    Map<String, SchemaPlan> byAnchorPlans, Map<String, SchemaPlan> byDynamicAnchorPlans,
                                                    Map<String, SchemaPlan> byPathPlans,
                                                    PlanningContext context, SchemaDialect inheritedDialect,
                                                    Map<String, Boolean> inheritedVocabulary) {
        context.enter();
        try {
            return _buildNodePlan(node, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans,
                    context, inheritedDialect, inheritedVocabulary);
        } finally {
            context.leave();
        }
    }

    private static SchemaPlan _buildNodePlan(Object node, SchemaResource resource, PathSegment ps,
                                              Map<String, SchemaPlan> byAnchorPlans,
                                              Map<String, SchemaPlan> byDynamicAnchorPlans,
                                              Map<String, SchemaPlan> byPathPlans,
                                              PlanningContext context, SchemaDialect inheritedDialect,
                                              Map<String, Boolean> inheritedVocabulary) {
        URI resourceUri = resource.canonicalUri;
        if (node == null) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                    "invalid schema node: schema is null", ps, resourceUri));
        }

        JsonSchema schema;
        if (node instanceof JsonSchema) {
            schema = (JsonSchema) node;
        } else {
            try {
                schema = NodeMapper.to(node, JsonSchema.class, NodeConfig.DEFAULT);
            } catch (Exception e) {
                throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_INVALID,
                        "invalid schema node type '" + node.getClass().getName() + "'", ps, resourceUri), e);
            }
        }

        SchemaPlan plan;
        String path = ps.rootedPointerExpr();
        if (schema instanceof BooleanSchema) {
            plan = SchemaPlan.of(resourceUri, ps, (BooleanSchema) schema);
        } else {
            ObjectSchema os = (ObjectSchema) schema;
            String metaSchema = os.getString("$schema");
            Map<String, Boolean> declaredVocabulary = os.getVocabulary();
            SchemaDialect declaredDialect = SchemaDialect.detect(metaSchema);
            SchemaDialect dialect = declaredDialect == null ? inheritedDialect : declaredDialect;
            ObjectSchema meta = metaSchema == null ? null :
                    _resolveMetaSchema(metaSchema, declaredDialect == null, context, resourceUri, ps);
            if (metaSchema != null && declaredDialect == null && meta != null) {
                Set<String> visited = new HashSet<>();
                visited.add(SchemaUtil.normalizeUriKey(metaSchema));
                ObjectSchema current = meta;
                while (current != null) {
                    String parent = current.getString("$schema");
                    if (parent == null) break;
                    SchemaDialect base = SchemaDialect.detect(parent);
                    if (base != null) {
                        dialect = base;
                        break;
                    }
                    if (!visited.add(SchemaUtil.normalizeUriKey(parent))) {
                        throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                                "cyclic custom metaschema dialect: " + parent,
                                new PathSegment.Name(ps, "$schema"), resourceUri));
                    }
                    current = _resolveMetaSchema(parent, true, context, resourceUri, ps);
                }
            }
            Map<String, Boolean> vocabulary = declaredVocabulary;
            if (vocabulary == null && meta != null) vocabulary = meta.getVocabulary();
            if (vocabulary != null) {
                for (Map.Entry<String, Boolean> entry : vocabulary.entrySet()) {
                    if (Boolean.TRUE.equals(entry.getValue()) && !VocabularyRegistry.isSupportedVocabulary(entry.getKey())) {
                        throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                                "unsupported required vocabulary '" + entry.getKey() + "'",
                                new PathSegment.Name(ps, declaredVocabulary != null ? "$vocabulary" : "$schema"), resourceUri));
                    }
                }
            } else {
                vocabulary = inheritedVocabulary;
            }

            // A resource root already has its resolved canonical URI.
            String id = ps == PathSegment.Root.INSTANCE ? null : SchemaUtil.stripFragment(os.getId());
            String ref = os.getString("$ref");
            if ((dialect == SchemaDialect.DRAFT_07 && ref != null) || id == null || id.isEmpty()) {
                plan = _buildPlan(os, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
            } else {
                URI childResourceUri = SchemaUtil.resolveUri(resourceUri, URI.create(id));
                if (childResourceUri.equals(resourceUri)) {
                    plan = _buildPlan(os, resource, ps, byAnchorPlans, byDynamicAnchorPlans, byPathPlans, context, dialect, vocabulary);
                } else {
                    plan = _buildPlan(os, resource.nested(os, childResourceUri, path), PathSegment.Root.INSTANCE,
                            new HashMap<>(), new HashMap<>(), new HashMap<>(), context, dialect, vocabulary);
                    context.putPlan(childResourceUri, plan);

                    for (Map.Entry<String, SchemaPlan> entry : plan.byPathPlans.entrySet()) {
                        byPathPlans.put(path + entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        byPathPlans.put(path, plan);
        return plan;
    }

    private static void _bindDeferredRefs(PlanningContext context, int refStart, int dynamicRefStart) {
        int refEnd = context.refEvaluators.size();
        int dynamicRefEnd = context.dynamicRefEvaluators.size();
        for (int i = refStart; i < refEnd; i++) {
            Evaluator.RefEvaluator evaluator = context.refEvaluators.get(i);
            URI refUri = _resolveRefUri(evaluator.schemaUri, evaluator.ref, evaluator.keywordPs, "$ref");
            evaluator.plan = _resolveRef(refUri, evaluator.schemaUri, evaluator.ref, evaluator.keywordPs, "$ref", context);
        }
        for (int i = dynamicRefStart; i < dynamicRefEnd; i++) {
            Evaluator.DynamicRefEvaluator evaluator = context.dynamicRefEvaluators.get(i);
            URI refUri = _resolveRefUri(evaluator.schemaUri, evaluator.ref, evaluator.keywordPs, "$dynamicRef");
            SchemaPlan refPlan = _resolveRef(refUri, evaluator.schemaUri, evaluator.ref, evaluator.keywordPs, "$dynamicRef", context);
            evaluator.initialPlan = refPlan;
            // Only the initial target's dynamic anchor can trigger runtime rebinding.
            String fragment = refUri.getFragment();
            evaluator.dynamicAnchorName = fragment != null
                    && !fragment.startsWith("/") && fragment.equals(refPlan.dynamicAnchor)
                    ? fragment : null;
        }
    }

    private static URI _resolveRefUri(URI schemaUri, String ref, PathSegment keywordPs, String keyword) {
        try {
            return SchemaUtil.resolveUri(schemaUri, URI.create(ref));
        } catch (SchemaException e) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                    "cannot resolve " + keyword + " URI '" + ref + "': base='"
                            + schemaUri + "', ref='" + ref + "'",
                    keywordPs, schemaUri), e);
        }
    }

    /** Resolves the initial target of either a static or dynamic reference. */
    private static SchemaPlan _resolveRef(URI refUri, URI schemaUri, String ref, PathSegment keywordPs,
                                          String keyword, PlanningContext context) {
        String resource = SchemaUtil.documentUri(refUri).toString();
        SchemaPlan resourcePlan = _resolveResource(SchemaUtil.normalizeUriKey(refUri), context);
        if (resourcePlan == null) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                    "cannot resolve schema resource '" + resource + "' while resolving " + keyword + " '"
                            + ref + "' -> '" + refUri + "'; preload or register the referenced schema",
                    keywordPs, schemaUri));
        }
        String fragment = refUri.getFragment();
        SchemaPlan refPlan = _resolveFragment(resourcePlan, fragment, context);
        if (refPlan == null) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                    "cannot resolve schema fragment '#" + fragment + "' in resource '" + resource
                            + "' while resolving " + keyword + " '" + ref + "' -> '" + refUri + "'",
                    keywordPs, schemaUri));
        }
        return refPlan;
    }

    private static SchemaPlan _resolveFragment(SchemaPlan root, String fragment, PlanningContext context) {
        SchemaPlan plan = root.findFragment(fragment);
        return plan != null ? plan : _resolveUnindexedFragment(root, fragment, context);
    }

    /**
     * Optional compatibility for explicit JSON Pointers into non-schema keywords.
     * Only a miss reaches this method. Use the ordinary pending/published
     * plan indexes, with a full pointer key rather than a resource key.
     */
    private static SchemaPlan _resolveUnindexedFragment(SchemaPlan root, String fragment,
                                                        PlanningContext context) {
        if (fragment == null || !fragment.startsWith("/") || root.resource == null) return null;
        String id = SchemaUtil.normalizeUriKey(root.resourceUri);
        // Do not cache a global resource's fragment in a registry which may
        // subsequently index a local resource at the same URI.
        if (context.findPlan(id) != root && context.registry.findPlan(id) != root) return null;
        String key = SchemaUtil.fragmentKey(id, fragment);
        SchemaPlan cached = context.findPlan(key);
        if (cached == null) cached = context.registry.findPlan(key);
        if (cached != null) return cached;

        // Inherit the nearest recognized schema, without crossing resource boundaries.
        SchemaPlan ancestor = root;
        for (int slash = fragment.lastIndexOf('/'); slash > 0; slash = fragment.lastIndexOf('/', slash - 1)) {
            SchemaPlan candidate = root.findFragment(fragment.substring(0, slash));
            if (candidate == null) continue;
            ancestor = candidate;
            break;
        }
        if (ancestor.resource != root.resource) return null;

        JsonPointer pointer;
        Object node;
        try {
            pointer = JsonPointer.parse(fragment);
            node = pointer.getNode(root.resource.schema);
        } catch (NodeException e) {
            return null;
        }
        if (node == null) return null;
        JsonType type = JsonType.of(node);
        if (!(node instanceof JsonSchema) && !type.isObject() && !type.isBoolean()) return null;

        return _buildAndBind(node, root.resource, pointer.tail(), ancestor, key, context);
    }

    private static ObjectSchema _resolveMetaSchema(String schemaUri, boolean customMetaSchema,
                                                   PlanningContext context, URI resourceUri, PathSegment ps) {
        SchemaRegistry registry = context.registry;
        String id = SchemaUtil.normalizeUriKey(URI.create(schemaUri));
        SchemaResource resource = registry.findResource(id);
        if (resource == null && registry.findPlan(id) == null) {
            if (context.loader != null) {
                URI uri = URI.create(id);
                JsonSchema schema = context.loader.supports(uri) ? context.loader.load(uri) : null;
                if (schema != null) {
                    registry.index(uri, schema);
                    resource = registry.findResource(id);
                }
            }
            if (resource == null && registry.findPlan(id) == null)
                resource = GlobalSchemas.REGISTRY.findResource(id);
        }
        ObjectSchema metaSchema = resource != null && resource.schema instanceof ObjectSchema
                ? (ObjectSchema) resource.schema : null;
        if (metaSchema == null && customMetaSchema) {
            throw new SchemaException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                    "cannot resolve $schema '" + schemaUri
                            + "' to determine dialect/vocabulary; preload or register the metaschema",
                    new PathSegment.Name(ps, "$schema"), resourceUri));
        }
        return metaSchema;
    }

    /**
     * Returns whether a keyword should produce runtime evaluators.
     * <p>
     * Known keywords stay active when their vocabulary is declared in the
     * current dialect, regardless of whether that declaration is required or
     * optional. When a vocabulary is not declared at all, its known keywords
     * are skipped during compilation.
     */
    private static boolean _allowsKeyword(SchemaDialect dialect, Map<String, Boolean> vocabulary, String keyword) {
        if (!dialect.supportsKeyword(keyword)) return false;

        if (vocabulary == null) return true;
        String[] vocabUris = VocabularyRegistry.getVocabUris(keyword);
        if (vocabUris == null) return true;
        for (String vocabUri : vocabUris) {
            if (vocabulary.containsKey(vocabUri)) return true;
        }
        return false;
    }

    /**
     * Returns whether the {@code format} keyword should be compiled.
     * <p>
     * The keyword is active when either format vocabulary is declared. Default
     * assertion behavior is controlled separately by
     * {@link #_isFormatAssertionEnabled(Map)}.
     */
    private static boolean _allowsFormatKeyword(Map<String, Boolean> vocabulary) {
        if (vocabulary == null) return true;
        return vocabulary.containsKey(VocabularyRegistry.DRAFT_2020_12_VOCAB_FORMAT_ASSERTION) ||
                vocabulary.containsKey(VocabularyRegistry.DRAFT_2020_12_VOCAB_FORMAT) ||
                vocabulary.containsKey(VocabularyRegistry.DRAFT_2019_09_VOCAB_FORMAT);
    }

    /**
     * Returns whether {@code format} should behave as an assertion by default.
     * <p>
     * Once the implementation recognizes the format-assertion vocabulary, the
     * boolean value only affects unknown-vocabulary handling. Presence of the
     * vocabulary entry means {@code format} behaves as an assertion.
     */
    private static boolean _isFormatAssertionEnabled(Map<String, Boolean> vocabulary) {
        return vocabulary != null &&
                vocabulary.containsKey(VocabularyRegistry.DRAFT_2020_12_VOCAB_FORMAT_ASSERTION);
    }


}
