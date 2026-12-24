package org.sjf4j.processor.schema;

import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.GeneratedNames;
import org.sjf4j.processor.code.NameAllocator;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Owns fallback plan sharing and emits runtime schema loading.
 * Local schema resources are resolved through the generated implementation's class loader.
 */
final class SchemaFallbackEmitter {
    private final List<Plan> plans = new ArrayList<Plan>();
    private final Map<String, Plan> bySnapshot = new LinkedHashMap<String, Plan>();
    private final String fallbackType;
    private final NameAllocator planTypes = new NameAllocator();
    private final String engine;

    SchemaFallbackEmitter(GeneratedNames names, String engine) {
        this.engine = engine;
        this.fallbackType = names.type("Fallback");
    }

    Plan bind(SchemaResourceResolver.Snapshot snapshot) {
        String key = snapshotKey(snapshot);
        Plan plan = bySnapshot.get(key);
        if (plan == null) {
            plan = new Plan(fallbackType, planTypes.newName("PLAN"), snapshot);
            bySnapshot.put(key, plan);
            plans.add(plan);
        }
        return plan;
    }

    void emit(GeneratedClass generated) {
        boolean hasFallback = false;
        for (Plan plan : plans) {
            if (!plan.used()) continue;
            hasFallback = true;
            for (int i = 0; i < plan.snapshot.uris.length; i++) {
                String role = i == 0 ? "Original JSON Schema" : "Referenced JSON Schema";
                generated.addHeaderComment(role + " (" + plan.snapshot.uris[i] + "):\n"
                        + plan.snapshot.documents[i]);
            }
        }
        if (!hasFallback) return;

        generated.addMemberGroup(out -> {
            out.beginBlock("private static final class " + fallbackType);
            for (Plan plan : plans) {
                if (!plan.used()) continue;
                String registry = plan.registryName();
                String root = plan.rootName();
                String load = plan.loadName();

                out.line("private static final org.sjf4j.schema.SchemaRegistry " + registry
                        + " = new org.sjf4j.schema.SchemaRegistry(org.sjf4j.schema.SchemaDialect."
                        + plan.snapshot.defaultDialect.name()
                        + ", org.sjf4j.schema.PlanningOptions.builder()"
                        + ".regexEngine(" + engine + ").build());");
                out.line("static final org.sjf4j.schema.SchemaPlan " + root + " = " + load + "();");
                out.blank();

                for (Map.Entry<String, String> subplan : plan.subplans.entrySet()) {
                    out.line("static final org.sjf4j.schema.SchemaPlan " + plan.subplanName(subplan.getValue())
                            + " = " + registry + ".resolve(java.net.URI.create("
                            + SchemaEmitter.javaLiteral(subplan.getKey()) + "));");
                }
                for (Map.Entry<List<String>, String> scope : plan.scopes.entrySet()) {
                    List<String> fields = new ArrayList<>();
                    for (String uri : scope.getKey()) fields.add(plan.subplanName(plan.subplans.get(uri)));
                    out.line("static final org.sjf4j.schema.SchemaPlan[] " + plan.scopeName(scope.getValue())
                            + " = new org.sjf4j.schema.SchemaPlan[]{" + String.join(", ", fields) + "};");
                }
                if (!plan.subplans.isEmpty() || !plan.scopes.isEmpty()) out.blank();

                out.beginBlock("private static org.sjf4j.schema.SchemaPlan " + load + "()");
                out.beginBlock("try");
                boolean hasLocalResources = false;
                for (String uri : plan.snapshot.uris) {
                    if (isLocalResource(uri)) {
                        hasLocalResources = true;
                        break;
                    }
                }
                if (hasLocalResources) {
                    out.line("org.sjf4j.schema.SchemaLoader.Local loader = new "
                            + "org.sjf4j.schema.SchemaLoader.Local("
                            + "org.sjf4j.schema.SchemaLoader.DEFAULT_JSON_SCHEMA_DIR, "
                            + fallbackType + ".class.getClassLoader());");
                }
                for (int i = 0; i < plan.snapshot.uris.length; i++) {
                    String uri = plan.snapshot.uris[i];
                    String reference = "java.net.URI.create("
                            + SchemaEmitter.javaLiteral(uri) + ")";
                    if (isLocalResource(uri)) {
                        String document = "document" + i;
                        out.line("org.sjf4j.schema.JsonSchema " + document
                                + " = loader.load(" + reference + ");");
                        out.beginBlock("if (" + document + " == null)");
                        out.line("throw new IllegalStateException(\"schema resource not found: \" + " + reference + ");");
                        out.endBlock();
                        out.line(registry + ".index(" + reference + ", " + document + ");");
                    } else {
                        String text = "schema" + i;
                        out.line("StringBuilder " + text + " = new StringBuilder();");
                        appendText(out, text, plan.snapshot.documents[i]);
                        out.line(registry + ".index(" + reference
                                + ", org.sjf4j.schema.JsonSchema.fromJson("
                                + text + ".toString()));");
                    }
                }
                String selected = "java.net.URI.create("
                        + SchemaEmitter.javaLiteral(plan.snapshot.selectedUri) + ")";
                out.line("return " + registry + ".resolve(" + selected + ");");
                out.endBlock();
                out.beginBlock("catch (Exception e)");
                out.line("throw new ExceptionInInitializerError(e);");
                out.endBlock();
                out.endBlock();
                if (plan != plans.get(plans.size() - 1)) out.blank();
            }
            out.endBlock();
        });
    }

    private static boolean isLocalResource(String value) {
        String scheme = URI.create(value).getScheme();
        return "classpath".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme);
    }

    private static void appendText(org.sjf4j.processor.code.JavaWriter out, String target, String value) {
        // Keep each class-file string constant comfortably below the 65,535-byte
        // modified-UTF-8 limit. StringBuilder prevents javac constant folding.
        final int chunkSize = 8192;
        for (int start = 0; start < value.length();) {
            int end = Math.min(value.length(), start + chunkSize);
            if (end < value.length() && end > start
                    && Character.isHighSurrogate(value.charAt(end - 1))) {
                end--;
            }
            out.line(target + ".append(" + SchemaEmitter.javaLiteral(value.substring(start, end)) + ");");
            start = end;
        }
    }

    static final class Plan {
        private final String name;
        private final String fallbackType;
        final SchemaResourceResolver.Snapshot snapshot;
        private boolean rootUsed;
        private final Map<String, String> subplans = new LinkedHashMap<>();
        private final Map<List<String>, String> scopes = new LinkedHashMap<>();

        private Plan(String fallbackType, String name, SchemaResourceResolver.Snapshot snapshot) {
            this.fallbackType = fallbackType;
            this.name = name;
            this.snapshot = snapshot;
        }

        String rootReference() {
            return fallbackType + "." + rootName();
        }

        private String registryName() { return "REGISTRY" + planSuffix(); }
        private String rootName() { return "ROOT_" + name; }
        private String loadName() { return "_loadPlan" + planSuffix(); }
        private String subplanName(String field) { return "SUB_PLAN" + planSuffix() + "_" + field; }
        private String scopeName(String field) { return "SCOPE" + planSuffix() + "_" + field; }

        private String planSuffix() {
            return "PLAN".equals(name) ? "" : "_" + name.substring("PLAN".length());
        }

        void useRoot() {
            rootUsed = true;
        }

        String subplanReference(String uri) {
            String field = subplans.computeIfAbsent(uri, key -> Integer.toString(subplans.size()));
            return fallbackType + "." + subplanName(field);
        }

        String scopeReference(List<String> scope) {
            if (scope.isEmpty()) return null;
            for (String uri : scope) subplanReference(uri);
            String field = scopes.computeIfAbsent(scope, key -> Integer.toString(scopes.size()));
            return fallbackType + "." + scopeName(field);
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
