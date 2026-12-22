package org.sjf4j.processor.schema;

import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.backend.BackendResolutionException;
import org.sjf4j.processor.backend.BackendResolver;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Resolves method contracts, schema bindings and the whole-method execution strategy. */
final class SchemaMethodCompiler {
    private final CompilationContext context;
    private final CompiledMetadata metadata;
    private final SchemaResourceResolver resources;
    private final SchemaFallbackEmitter fallbacks;
    private BackendDescriptor inputBackend;
    private final boolean patternPresence;

    SchemaMethodCompiler(CompilationContext context, CompiledMetadata metadata,
                         SchemaResourceResolver resources, SchemaFallbackEmitter fallbacks, boolean patternPresence) {
        this.context = context;
        this.metadata = metadata;
        this.resources = resources;
        this.fallbacks = fallbacks;
        this.patternPresence = patternPresence;
    }

    /** Compiles all bindings before any method body is emitted. */
    MethodPlan compile(ResolvedMethod resolved, GeneratedClass generated, boolean allowFallback,
                       boolean hasParserOverload) {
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

        TypeMirror parameterType = signature.getParameterTypes().get(0);
        boolean parserInput = context.types.isStreamingParser(parameterType);
        if (!parserInput
                && isWireValue(parameterType)) {
            fail(generated, method, "@CompiledValidator cannot validate WireValue; it is not an OBNT node");
            return null;
        }
        if (parserInput && isResult) {
            fail(generated, method, "StreamingParser validator methods must return boolean or void");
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

        if (parameterCount == 2 && method.getParameters().get(1).getAnnotation(Input.class) != null) {
            fail(generated, method, "@Input is only allowed on the first parameter");
            return null;
        }
        boolean serializedInput = method.getParameters().get(0).getAnnotation(Input.class) != null
                || context.types.isStreamInput(parameterType);
        boolean input = parserInput || serializedInput;
        if (parserInput && method.getParameters().get(0).getAnnotation(Input.class) != null) {
            fail(generated, method, "StreamingParser parameters must not use @Input");
            return null;
        }
        if (serializedInput && !context.types.isDocumentInput(parameterType)) {
            fail(generated, method, "@Input must be String, byte[], InputStream, or Reader");
            return null;
        }
        if (serializedInput && inputBackend == null) {
            CompiledValidator options = generated.origin().getAnnotation(CompiledValidator.class);
            try {
                inputBackend = new BackendResolver(context).resolve(options.format(), options.backend());
            } catch (BackendResolutionException e) {
                fail(generated, method, e.getMessage());
                return null;
            }
        }
        String value = parserInput ? "parser" : input ? "_input" : method.getParameters().get(0).getSimpleName().toString();
        String strictParam = parameterCount == 2
                ? (input ? "_strictFormat" : method.getParameters().get(1).getSimpleName().toString()) : "false";
        String parameterDeclaration = parameterType + " " + value
                + (parameterCount == 2 ? ", boolean " + strictParam : "");

        List<Binding> bindings = resolveBindings(method, parameterType);
        if (bindings.isEmpty()) {
            if (serializedInput && hasParserOverload && !isResult) {
                return new MethodPlan(MethodPlan.Kind.ADAPTER, method, resultName, inputBackend, null, false,
                        null, value, strictParam, parameterDeclaration, isBoolean, isVoid, null, null,
                        Collections.emptyList(), Collections.emptyList());
            }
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
                SchemaCompiler compiler = new SchemaCompiler(context, metadata, input,
                        allowFallback && plans.size() == 1, isBoolean, patternPresence);
                SchemaCheck compiled = compiler.compileRoot(input ? context.types.objectType() : parameterType, plan.snapshot);
                if (compiled != null) {
                    try {
                        SchemaCheckGraph.requireProgress(compiled);
                    } catch (IllegalArgumentException e) {
                        fail(generated, method, e.getMessage());
                        return null;
                    }
                }
                if (compiled == null || compiled.hasFallback()) {
                    fallbackReason = "schema binding " + bindings.get(i).ownerName
                            + " (" + plan.snapshot.selectedUri + ") requires runtime fallback: "
                            + compiler.fallbackReason();
                    break;
                }
                directBindings.add(compiled);
            }
            if (directBindings.size() == plans.size()) {
                if (!input && plans.size() == 1) {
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
        InputSchemaPlan streaming = null;
        if (input && !fallback) {
            SchemaCheck root = directBindings.size() == 1 ? directBindings.get(0) : new SchemaCheck.AllCheck(directBindings);
            try {
                streaming = InputSchemaCompiler.compile(root, plans.get(0).snapshot.selectedUri, isBoolean, patternPresence);
            } catch (IllegalArgumentException e) {
                fail(generated, method, e.getMessage());
                return null;
            }
            String obstacle = allowFallback ? null : streaming.firstObstacle();
            if (obstacle != null) {
                fail(generated, method, "Streaming validation of " + obstacle
                        + " requires materialization; use @CompiledValidator(fallback=true)");
                return null;
            }
        }
        return new MethodPlan(kind, method, resultName, serializedInput ? inputBackend : null, streaming, parserInput,
                kind == MethodPlan.Kind.COMPILED && !input ? SchemaValue.of(context, parameterType) : null, value, strictParam,
                parameterDeclaration, isBoolean, isVoid, booleanLiteral,
                bound == null ? null : bound.snapshot.selectedUri.split("#", 2)[0],
                plans, directBindings);
    }

    static final class MethodPlan {
        enum Kind { ADAPTER, CONSTANT, COMPILED, RUNTIME }

        final Kind kind;
        final ExecutableElement method;
        final String resultName;
        final BackendDescriptor backend;
        final InputSchemaPlan streaming;
        final boolean streamingParser;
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

        MethodPlan(Kind kind, ExecutableElement method, String resultName,
                   BackendDescriptor backend, InputSchemaPlan streaming, boolean streamingParser, SchemaValue subject,
                   String value, String strictParam, String parameterDeclaration, boolean isBoolean,
                   boolean isVoid, String literal, String falseSchemaUri,
                   List<SchemaFallbackEmitter.Plan> bindings, List<SchemaCheck> checks) {
            this.kind = kind;
            this.backend = backend;
            this.streaming = streaming;
            this.streamingParser = streamingParser;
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
                + context.typeUtils.erasure(method.getParameters().get(0).asType()) + ".class"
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


    private boolean isWireValue(TypeMirror type) {
        while (context.types.nodeKind(type).isOptional()) {
            type = context.access.readOwnerType(type);
        }
        return context.types.nodeKind(type)
                == org.sjf4j.processor.type.CompiledNodeKind.WIRE_VALUE;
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
