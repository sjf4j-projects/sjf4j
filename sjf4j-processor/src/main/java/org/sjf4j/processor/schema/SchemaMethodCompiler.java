package org.sjf4j.processor.schema;

import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.schema.SchemaSupport;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.method.ResolvedMethod;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Resolves method contracts, schema bindings and the whole-method execution strategy. */
final class SchemaMethodCompiler {
    private final CompilationContext context;
    private final CompiledMetadata metadata;
    private final SchemaResourceResolver resources;
    private final SchemaFallbackEmitter fallbacks;

    SchemaMethodCompiler(CompilationContext context, CompiledMetadata metadata,
                         SchemaResourceResolver resources, SchemaFallbackEmitter fallbacks) {
        this.context = context;
        this.metadata = metadata;
        this.resources = resources;
        this.fallbacks = fallbacks;
    }

    /** Compiles all bindings before any method body is emitted. */
    MethodPlan compile(ResolvedMethod resolved, GeneratedClass generated, boolean allowFallback) {
        ExecutableElement method = resolved.declaration();
        ExecutableType signature = resolved.type();

        int parameterCount = signature.getParameterTypes().size();
        if (parameterCount < 1 || parameterCount > 2 ||
                method.getParameters().size() != parameterCount ||
                (parameterCount == 2 && signature.getParameterTypes().get(1).getKind() != TypeKind.BOOLEAN) ||
                !context.types.isFullyResolved(signature.getParameterTypes().get(0)) ||
                !context.types.isFullyResolved(signature.getReturnType())) {
            fail(generated, method, "@CompiledValidator methods require a value and an optional primitive boolean strictFormat parameter");
            return null;
        }

        TypeMirror result = signature.getReturnType();
        String resultName = result.toString();
        boolean isBoolean = result.getKind() == TypeKind.BOOLEAN;
        boolean isVoid = result.getKind() == TypeKind.VOID;
        boolean isResult = "org.sjf4j.schema.ValidationResult".equals(resultName);

        if (!isBoolean && !isVoid && !isResult) {
            fail(generated, method, "@CompiledValidator method return type must be boolean, void, or ValidationResult");
            return null;
        }

        // Aggregated diagnostics intentionally use the runtime SchemaPlan.
        // An explicit fallback=true is required for this return type.
        if (isResult && !allowFallback) {
            fail(generated, method,
                    "ValidationResult methods require @CompiledValidator(fallback=true): "
                    + "aggregating validation is implemented by SchemaPlan");
            return null;
        }

        TypeMirror parameterType = signature.getParameterTypes().get(0);
        List<Binding> bindings = resolveBindings(method, parameterType);
        if (bindings.isEmpty()) {
            fail(generated, method, "missing @ValidJsonSchema on method, parameter or parameter type");
            return null;
        }

        List<SchemaFallbackEmitter.Plan> plans = new ArrayList<SchemaFallbackEmitter.Plan>();
        for (Binding binding : bindings) {
            SchemaResourceResolver.Snapshot snapshot;
            try {
                snapshot = resources.resolve(binding.annotation, binding.ownerName, binding.originName, method);
            } catch (RuntimeException e) {
                fail(generated, method, "cannot compile @ValidJsonSchema: " + e.getMessage());
                return null;
            }
            plans.add(fallbacks.bind(snapshot, binding.annotation,
                    binding.annotationExpression));
        }

        String type = parameterType.toString();
        String value = method.getParameters().get(0).getSimpleName().toString();
        String strictParam = parameterCount == 2
                ? method.getParameters().get(1).getSimpleName().toString() : "false";
        String parameterDeclaration = type + " " + value + (parameterCount == 2
                ? ", boolean " + strictParam : "");

        // Each inherited type binding is an independent assertion. Compile all
        // bindings before emitting anything: a single unsupported schema means
        // the method falls back as a whole, preserving the existing contract.
        SchemaFallbackEmitter.Plan bound = plans.size() == 1 ? plans.get(0) : null;
        String booleanLiteral = null;
        String fallbackReason = null;
        List<SchemaCheck> directBindings = new ArrayList<SchemaCheck>();
        if (isBoolean || isVoid) {
            for (int i = 0; i < plans.size(); i++) {
                SchemaFallbackEmitter.Plan plan = plans.get(i);
                String literal = compileBoolean(plan.snapshot);
                SchemaCheck compiled;
                if (literal != null) {
                    compiled = "true".equals(literal) ? new SchemaCheck.Pass()
                            : new SchemaCheck.Reject(
                                    SchemaCompiler.schemaDiagnostic(plan.snapshot.selectedUri, "false"));
                } else {
                    SchemaCompiler compiler = new SchemaCompiler(context, metadata);
                    compiled = compiler.compileRoot(parameterType, plan.snapshot);
                    if (compiled == null || compiled.hasFallback()) {
                        fallbackReason = "schema binding " + bindings.get(i).ownerName
                                + " (" + plan.snapshot.selectedUri + ") requires runtime fallback: "
                                + compiler.fallbackReason();
                        break;
                    }
                }
                directBindings.add(compiled);
            }
            if (directBindings.size() == plans.size()) {
                if (plans.size() == 1) {
                    SchemaCheck direct = directBindings.get(0);
                    if (direct.kind == SchemaCheck.Kind.PASS) {
                        booleanLiteral = "true";
                    } else if (isBoolean && direct.kind == SchemaCheck.Kind.REJECT) {
                        booleanLiteral = "false";
                    }
                }
            } else {
                directBindings.clear();
            }
        }

        boolean fallback = isResult || directBindings.isEmpty();
        if (fallback) {
            if (fallbackReason == null) {
                fallbackReason = isResult
                        ? "ValidationResult aggregation requires runtime SchemaPlan"
                        : "unsupported schema construct requires runtime evaluation";
            }
            if (!allowFallback) {
                fail(generated, method, "@CompiledValidator(fallback=false) cannot fully compile "
                        + "this schema and method: " + fallbackReason
                        + "; set @CompiledValidator(fallback=true) to enable runtime fallback");
                return null;
            }
        }
        MethodPlan.Kind kind = fallback ? MethodPlan.Kind.RUNTIME
                : booleanLiteral != null ? MethodPlan.Kind.CONSTANT : MethodPlan.Kind.COMPILED;
        return new MethodPlan(kind, method, resultName,
                kind == MethodPlan.Kind.COMPILED ? SchemaValue.of(context, parameterType) : null, value, strictParam,
                parameterDeclaration, isBoolean, isVoid, booleanLiteral,
                bound == null ? null : bound.snapshot.selectedUri.split("#", 2)[0],
                plans, directBindings);
    }

    static final class MethodPlan {
        enum Kind { CONSTANT, COMPILED, RUNTIME }

        final Kind kind;
        final ExecutableElement method;
        final String resultName;
        final SchemaValue subject;
        final String value;
        final String strictParam;
        final String parameterDeclaration;
        final boolean isBoolean;
        final boolean isVoid;
        final String literal;
        final String falseSchemaUri;
        final List<SchemaFallbackEmitter.Plan> bindings;
        final List<SchemaCheck> checks;

        MethodPlan(Kind kind, ExecutableElement method, String resultName, SchemaValue subject,
                   String value, String strictParam, String parameterDeclaration, boolean isBoolean,
                   boolean isVoid, String literal, String falseSchemaUri,
                   List<SchemaFallbackEmitter.Plan> bindings, List<SchemaCheck> checks) {
            this.kind = kind;
            this.method = method;
            this.resultName = resultName;
            this.subject = subject;
            this.value = value;
            this.strictParam = strictParam;
            this.parameterDeclaration = parameterDeclaration;
            this.isBoolean = isBoolean;
            this.isVoid = isVoid;
            this.literal = literal;
            this.falseSchemaUri = falseSchemaUri;
            this.bindings = Collections.unmodifiableList(new ArrayList<SchemaFallbackEmitter.Plan>(bindings));
            this.checks = Collections.unmodifiableList(new ArrayList<SchemaCheck>(checks));
        }
    }

    private List<Binding> resolveBindings(ExecutableElement method, TypeMirror parameterType) {
        List<Binding> result = new ArrayList<Binding>();

        String methodLookup = method.getEnclosingElement().toString() + ".class.getMethod("
                + SchemaEmitter.javaLiteral(method.getSimpleName().toString()) + ", "
                + context.typeUtils.erasure(parameterType) + ".class"
                + (method.getParameters().size() == 2 ? ", boolean.class" : "") + ")";
        ValidJsonSchema methodSchema = method.getAnnotation(ValidJsonSchema.class);
        if (methodSchema != null) {
            String id = method.getEnclosingElement().toString() + "/" + method.getSimpleName();
            result.add(new Binding(methodSchema, ownerName(parameterType), id,
                    methodLookup + ".getAnnotation(org.sjf4j.annotation.schema.ValidJsonSchema.class)"));
            return result;
        }

        VariableElement param = method.getParameters().get(0);
        ValidJsonSchema parameterSchema = param.getAnnotation(ValidJsonSchema.class);
        if (parameterSchema != null) {
            String id = method.getEnclosingElement().toString() + "/" + method.getSimpleName();
            result.add(new Binding(parameterSchema, ownerName(parameterType), id,
                    methodLookup + ".getParameters()[0].getAnnotation(org.sjf4j.annotation.schema.ValidJsonSchema.class)"));
            return result;
        }

        Element element = context.typeUtils.asElement(parameterType);
        if (!(element instanceof TypeElement)) return result;
        collectTypeBindings((TypeElement) element, result);
        return result;
    }

    private void collectTypeBindings(TypeElement type, List<Binding> result) {
        TypeMirror parent = type.getSuperclass();
        if (parent instanceof DeclaredType) {
            Element parentType = ((DeclaredType) parent).asElement();
            if (parentType instanceof TypeElement &&
                    !"java.lang.Object".equals(parentType.toString())) {
                collectTypeBindings((TypeElement) parentType, result);
            }
        }

        ValidJsonSchema schema = type.getAnnotation(ValidJsonSchema.class);
        if (schema != null) {
            String name = type.getQualifiedName().toString();
            result.add(new Binding(schema, name, name,
                    name + ".class.getDeclaredAnnotation(org.sjf4j.annotation.schema.ValidJsonSchema.class)"));
        }
    }

    private String ownerName(TypeMirror parameterType) {
        Element e = context.typeUtils.asElement(parameterType);
        return e instanceof TypeElement ? ((TypeElement) e).getQualifiedName().toString()
                : parameterType.toString();
    }


    /**
     * Boolean resource schemas, including a root that refers exclusively to a
     * boolean resource, can be emitted without instantiating the fallback.
     */
    private String compileBoolean(SchemaResourceResolver.Snapshot snapshot) {
        String literal = snapshot.documents[0].trim();
        if (!"true".equals(literal) && !"false".equals(literal)) {
            Object parsed = SchemaSupport.readJsonValue(literal);
            if (!JsonType.of(parsed).isObject()) return null;
            JsonObject os = Nodes.toJsonObject(parsed);
            if (os.size() != 1 || os.getString("$ref") == null) return null;
            URI base = URI.create(snapshot.uris[0]);
            URI target = base.resolve(os.getString("$ref"));
            if (target.getFragment() != null) return null;
            for (int i = 0; i < snapshot.uris.length; i++) {
                if (snapshot.uris[i].equals(target.toString())) {
                    literal = snapshot.documents[i].trim();
                    break;
                }
            }
        }
        if (!"true".equals(literal) && !"false".equals(literal)) return null;
        return literal;
    }

    private void fail(GeneratedClass generated, Element method, String message) {
        context.error(method, message);
        generated.invalidate();
    }

    private static final class Binding {
        final ValidJsonSchema annotation;
        final String ownerName;
        final String originName;
        final String annotationExpression;

        Binding(ValidJsonSchema annotation, String ownerName, String originName,
                String annotationExpression) {
            this.annotation = annotation;
            this.ownerName = ownerName;
            this.originName = originName;
            this.annotationExpression = annotationExpression;
        }
    }


}
