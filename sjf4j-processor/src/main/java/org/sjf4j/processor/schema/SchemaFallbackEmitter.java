package org.sjf4j.processor.schema;

import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.GeneratedNames;
import org.sjf4j.processor.code.NameAllocator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Owns fallback resource sharing, usage tracking and generated SchemaPlan fields.
 * Compiler checks carry only schema URIs; generated Java names are assigned here.
 */
final class SchemaFallbackEmitter {
    private final List<Plan> plans = new ArrayList<Plan>();
    private final Map<String, Plan> bySnapshot = new LinkedHashMap<String, Plan>();
    private final String fallbackType;
    private final NameAllocator planTypes = new NameAllocator();
    private final String engine;

    SchemaFallbackEmitter(GeneratedNames names, String engine) {
        this.engine = engine;
        // Reserve the enclosing class once; nested plan names have their own scope.
        this.fallbackType = names.type("SchemaFallbacks");
    }

    Plan bind(SchemaResourceResolver.Snapshot snapshot, ValidJsonSchema annotation,
              String annotationExpression) {
        // The runtime registry/plan depends on the selected schema resource, not
        // the validating Java type or the reflection expression for its annotation.
        String key = snapshotKey(snapshot);
        Plan plan = bySnapshot.get(key);
        if (plan == null) {
            plan = new Plan(fallbackType, planTypes.newName("SchemaPlan"), snapshot,
                    annotation, annotationExpression);
            bySnapshot.put(key, plan);
            plans.add(plan);
        }
        return plan;
    }

    void emit(GeneratedClass generated) {
        generated.addMemberGroup(out -> {
            out.beginBlock("private static final class " + fallbackType);
            for (Plan plan : plans) {
                if (!plan.used()) continue;
                out.beginBlock("private static final class " + plan.name);
                String registry = "REGISTRY";
                out.line("private static final org.sjf4j.schema.SchemaRegistry " + registry
                        + " = new org.sjf4j.schema.SchemaRegistry(org.sjf4j.schema.SchemaDialect."
                        + plan.snapshot.defaultDialect.name()
                        + ", org.sjf4j.schema.PlanningOptions.builder()"
                        + ".regexEngine(" + engine + ").build());");
                out.line("static final org.sjf4j.schema.SchemaPlan ROOT = _load();");
                for (Map.Entry<String, String> subplan : plan.subplans.entrySet()) {
                    out.line("static final org.sjf4j.schema.SchemaPlan " + subplan.getValue()
                            + " = " + registry + ".resolve(java.net.URI.create("
                            + SchemaEmitter.javaLiteral(subplan.getKey()) + "));");
                }
                for (Map.Entry<List<String>, String> scope : plan.scopes.entrySet()) {
                    List<String> fields = new ArrayList<>();
                    for (String uri : scope.getKey()) fields.add(plan.subplans.get(uri));
                    out.line("static final org.sjf4j.schema.SchemaPlan[] " + scope.getValue()
                            + " = new org.sjf4j.schema.SchemaPlan[]{" + String.join(", ", fields) + "};");
                }
                out.beginBlock("private static org.sjf4j.schema.SchemaPlan _load()");
                out.beginBlock("try");
                boolean externalMappings = !plan.annotation.externalSchemas().isEmpty()
                        || !plan.annotation.externalSchemasRef().isEmpty();
                boolean needsLoader = plan.annotation.externalSchemas().isEmpty()
                        && !plan.annotation.externalSchemasRef().isEmpty();
                for (int i = 0; i < plan.snapshot.uris.length && !needsLoader; i++) {
                    if (!plan.snapshot.externalUris.contains(plan.snapshot.uris[i])
                            && (i != 0 || plan.annotation.value().isEmpty())) needsLoader = true;
                }
                if (needsLoader) {
                    out.line("org.sjf4j.schema.SchemaLoader.Local loader = new org.sjf4j.schema.SchemaLoader.Local("
                            + "org.sjf4j.schema.SchemaLoader.DEFAULT_JSON_SCHEMA_DIR, "
                            + plan.name + ".class.getClassLoader());");
                }
                // Restore this binding's scoped external retrieval URI mappings.
                if (externalMappings) {
                    if (!plan.annotation.externalSchemas().isEmpty()) {
                        out.line("org.sjf4j.schema.SchemaLoader.parseExternalSchemas("
                                + plan.annotationExpression + ".externalSchemas()).forEach(" + registry + "::index);");
                    } else {
                        out.line("loader.loadExternalSchemas(\"\", "
                                + plan.annotationExpression + ".externalSchemasRef()).forEach(" + registry + "::index);");
                    }
                }
                if (!plan.annotation.value().isEmpty()) {
                    String uri = "java.net.URI.create(" + SchemaEmitter.javaLiteral(plan.snapshot.uris[0]) + ")";
                    out.line(registry + ".index(" + uri
                            + ", org.sjf4j.schema.JsonSchema.fromJson("
                            + plan.annotationExpression + ".value()));");
                }
                String selected = "java.net.URI.create("
                        + SchemaEmitter.javaLiteral(plan.snapshot.selectedUri) + ")";
                out.line("return " + registry + ".resolve(" + selected
                        + (needsLoader ? ", loader" : "") + ");");
                out.endBlock();
                out.beginBlock("catch (Exception e)");
                out.line("throw new ExceptionInInitializerError(e);");
                out.endBlock();
                out.endBlock();
                out.endBlock();
            }
            out.endBlock();
        });
    }

    static final class Plan {
        private final String name;
        private final String fallbackType;
        final SchemaResourceResolver.Snapshot snapshot;
        private final ValidJsonSchema annotation;
        private final String annotationExpression;
        private boolean rootUsed;
        private final Map<String, String> subplans = new LinkedHashMap<>();
        private final Map<List<String>, String> scopes = new LinkedHashMap<>();

        private Plan(String fallbackType, String name, SchemaResourceResolver.Snapshot snapshot,
                     ValidJsonSchema annotation, String annotationExpression) {
            this.fallbackType = fallbackType;
            this.name = name;
            this.snapshot = snapshot;
            this.annotation = annotation;
            this.annotationExpression = annotationExpression;
        }

        String rootReference() {
            return fallbackType + "." + name + ".ROOT";
        }

        void useRoot() {
            rootUsed = true;
        }

        String subplanReference(String uri) {
            String field = subplans.computeIfAbsent(uri, key -> "SUBPLAN_" + subplans.size());
            return fallbackType + "." + name + "." + field;
        }

        String scopeReference(List<String> scope) {
            if (scope.isEmpty()) return null;
            for (String uri : scope) subplanReference(uri);
            String field = scopes.computeIfAbsent(scope, key -> "SCOPE_" + scopes.size());
            return fallbackType + "." + name + "." + field;
        }

        private boolean used() {
            return rootUsed || !subplans.isEmpty();
        }
    }

    private static String snapshotKey(SchemaResourceResolver.Snapshot snapshot) {
        StringBuilder key = new StringBuilder();
        key.append(snapshot.selectedUri).append('\u0000');
        for (int i = 0; i < snapshot.uris.length; i++) {
            key.append(snapshot.uris[i]).append('\u0000')
                    .append(snapshot.documents[i]).append('\u0000');
        }
        return key.toString();
    }

}
