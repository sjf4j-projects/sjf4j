package org.sjf4j.processor.schema;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.discovery.RegexEngineResolver;
import org.sjf4j.processor.method.ResolvedMethod;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.processor.schema.SchemaMethodCompiler.MethodPlan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Coordinates method compilation and renders its resolved execution strategy. */
final class SchemaMethodGenerator {
    private final SchemaMethodCompiler compiler;
    private final SchemaFallbackEmitter fallbacks;
    private final String engine;
    private int methodSerial;
    private String inputBinder;
    private final CompilationContext context;

    SchemaMethodGenerator(CompilationContext context, GeneratedClass generated,
                          CompiledMetadata metadata, String engine, SchemaDialect defaultDialect) {
        this.context = context;
        this.engine = engine;
        this.fallbacks = new SchemaFallbackEmitter(generated.names(), engine);
        this.compiler = new SchemaMethodCompiler(context, metadata,
                new SchemaResourceResolver(context, RegexEngineResolver.parsingEngine(engine), defaultDialect), fallbacks, RegexEngineResolver.SCHEMA_DEFAULT.equals(engine));
    }

    void emitFallbacks(GeneratedClass generated) {
        fallbacks.emit(generated);
    }

    void generateAll(List<ResolvedMethod> methods, GeneratedClass generated, boolean allowFallback) {
        Set<MethodKey> parserOverloads = new HashSet<>();
        for (ResolvedMethod method : methods) {
            if (!method.type().getParameterTypes().isEmpty()
                    && context.types.isStreamingParser(method.type().getParameterTypes().get(0))) {
                parserOverloads.add(MethodKey.of(method));
            }
        }
        for (ResolvedMethod resolved : methods) {
            MethodPlan method = compiler.compile(resolved, generated, allowFallback,
                    !parserOverloads.isEmpty() && parserOverloads.contains(MethodKey.of(resolved)));
            if (method != null) emit(method, generated);
        }
    }

    /**
     * Identifies serialized-input overloads that delegate to a StreamingParser
     * method. The first parameter is intentionally normalized; every trailing
     * parameter remains part of the signature.
     */
    private static final class MethodKey {
        private final String name;
        private final String returnType;
        private final List<String> trailingParameterTypes;

        private MethodKey(ResolvedMethod method) {
            this.name = method.declaration().getSimpleName().toString();
            this.returnType = method.type().getReturnType().toString();
            this.trailingParameterTypes = new ArrayList<>();
            List<? extends javax.lang.model.type.TypeMirror> parameters =
                    method.type().getParameterTypes();
            for (int i = 1; i < parameters.size(); i++) {
                trailingParameterTypes.add(parameters.get(i).toString());
            }
        }

        static MethodKey of(ResolvedMethod method) {
            return new MethodKey(method);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof MethodKey)) return false;
            MethodKey that = (MethodKey) other;
            return name.equals(that.name) && returnType.equals(that.returnType)
                    && trailingParameterTypes.equals(that.trailingParameterTypes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, returnType, trailingParameterTypes);
        }
    }

    private void emit(MethodPlan method, GeneratedClass generated) {
        boolean ownsParser = method.backend != null;
        boolean document = ownsParser || method.streamingParser;
        if (ownsParser && inputBinder == null) {
            inputBinder = generated.names().field("inputBinder");
            generated.addField(out -> out.line("private final " + method.backend.binderType()
                    + " " + inputBinder + " = new " + method.backend.binderType() + "(org.sjf4j.NodeConfig.EXACT_NUMBERS);"));
        }
        NameAllocator locals = document ? generated.names().memberSafeHelperLocals(method.value, method.strictParam)
                : generated.names().locals(method.method);
        List<SchemaFallbackEmitter.Plan> plans = method.bindings;
        String value = document ? locals.newName("node") : method.value;
        String strictParam = method.strictParam;
        boolean isBoolean = method.isBoolean;
        boolean isVoid = method.isVoid;
        boolean isResult = !isBoolean && !isVoid;
        // SchemaEmitter maintains its own helper names per root. Emit bindings
        // in inheritance order with one shared local-name allocator.
        final String failure = isVoid
                ? SchemaEmitter.DIAGNOSTIC_FAILURE : "return false;";
        List<String> emitted = null;
        if (method.streaming != null) {
            SchemaEmitter nodes = new SchemaEmitter(generated, "M" + methodSerial++, locals, engine);
            if (plans.size() == 1) nodes.fallbackPlan = plans.get(0);
            emitted = new InputSchemaEmitter(context, method.streaming, nodes, locals, strictParam, failure).emit();
        } else if (method.kind == MethodPlan.Kind.COMPILED) {
            emitted = new ArrayList<String>();
            SchemaValue subject = method.subject;
            for (int i = 0; i < method.checks.size(); i++) {
                SchemaCheck check = method.checks.get(i);
                SchemaEmitter nodes = new SchemaEmitter(generated, "M" + methodSerial++, locals, engine);
                nodes.fallbackPlan = plans.get(i);
                emitted.addAll(nodes.emitRoot(check, subject, value, strictParam, failure));
                if (check.rejectsNull()) subject = subject.nonNull();
            }
        }
        if (method.kind == MethodPlan.Kind.RUNTIME) {
            for (SchemaFallbackEmitter.Plan plan : plans) plan.useRoot();
        }

        final String falseSchemaUri = method.falseSchemaUri;
        final String literal = method.literal;
        final List<String> checks = emitted;
        // Allocate before source emission, sharing the method's local scope
        // with all inlined native checks.
        final String errors = isResult && plans.size() > 1 ? locals.newName("errors") : null;
        final String valid = isResult && plans.size() > 1 ? locals.newName("valid") : null;
        final String resultVar = isResult && plans.size() > 1 ? locals.newName("result") : null;
        generated.addMethod(out -> {
            out.line("@Override");
            out.beginBlock("public " + method.resultName + " " + method.method.getSimpleName()
                    + "(" + method.parameterDeclaration + ")");
            if (method.kind == MethodPlan.Kind.RUNTIME && method.fallbackReason != null)
                out.line("// Runtime fallback: " + SchemaEmitter.fallbackComment(method.fallbackReason));
            if (ownsParser) {
                out.line("org.sjf4j.util.Asserts.notNull(_input, \"input\");");
                out.beginBlock("try (org.sjf4j.binding.StreamingParser parser = this." + inputBinder + ".createParser(_input))");
            } else if (method.streamingParser) {
                out.line("org.sjf4j.util.Asserts.notNull(parser, \"parser\");");
                out.beginBlock("try");
            }
            if (document && method.kind != MethodPlan.Kind.ADAPTER) {
                out.line("parser.beginDocument();");
                if (method.kind == MethodPlan.Kind.RUNTIME) {
                    out.line("Object " + value + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
                    out.line("parser.endDocument();");
                }
            }
            if (method.kind == MethodPlan.Kind.ADAPTER) {
                String call = "this." + method.method.getSimpleName() + "(parser"
                        + ("false".equals(strictParam) ? "" : ", " + strictParam) + ")";
                out.line((isBoolean ? "return " : "") + call + ";");
            } else if (method.kind == MethodPlan.Kind.CONSTANT) {
                // JSON null is a regular instance, including for constant schemas.
                if (isVoid) {
                    if ("false".equals(literal)) {
                        out.line("throw org.sjf4j.schema.ValidationException.failure("
                                + "\"false\", " + SchemaEmitter.javaLiteral(falseSchemaUri)
                                + ", \"\", org.sjf4j.path.PathSegment.Root.INSTANCE);");
                    }
                } else {
                    out.line("return " + literal + ";");
                }
            } else if (method.kind == MethodPlan.Kind.COMPILED) {
                for (String statement : checks) out.line(statement);
                if (document) out.line("parser.endDocument();");
                if (isBoolean) out.line("return true;");
            } else if (isBoolean) {
                for (SchemaFallbackEmitter.Plan plan : plans) {
                    out.line("if (!" + plan.rootReference() + ".isValid(" + value + ", " + strictParam + ")) return false;");
                }
                out.line("return true;");
            } else if (isVoid) {
                for (SchemaFallbackEmitter.Plan plan : plans) {
                    out.line(plan.rootReference() + ".requireValid(" + value + ", " + strictParam + ");");
                }
            } else if (plans.size() == 1) {
                out.line("return " + plans.get(0).rootReference() + ".validate(" + value + ", false, " + strictParam + ");");
            } else {
                // Preserve parent-to-child ordering when aggregating inherited bindings.
                out.line("java.util.List<org.sjf4j.schema.ValidationResult.Detail> " + errors + " = new java.util.ArrayList<>();");
                out.line("boolean " + valid + " = true;");
                out.line("org.sjf4j.schema.ValidationResult " + resultVar + ";");
                for (SchemaFallbackEmitter.Plan plan : plans) {
                    out.line(resultVar + " = " + plan.rootReference() + ".validate(" + value + ", false, " + strictParam + ");");
                    out.line("if (!" + resultVar + ".isValid()) " + valid + " = false;");
                    out.line(errors + ".addAll(" + resultVar + ".getErrors());");
                }
                out.line("return " + errors + ".isEmpty() && " + valid + " ? org.sjf4j.schema.ValidationResult.SUCCESS");
                out.line("        : new org.sjf4j.schema.ValidationResult(" + valid + ", " + errors + ");");
            }
            if (document) {
                out.endBlock();
                out.beginBlock("catch (org.sjf4j.exception.NodeException failure)");
                out.line("throw failure;");
                out.endBlock();
                out.beginBlock("catch (Exception failure)");
                out.line("throw new org.sjf4j.exception.BindingException(\"Failed to read validation input\", failure);");
                out.endBlock();
            }
            out.endBlock();
        });
    }

}
