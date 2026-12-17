package org.sjf4j.processor.schema;

import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.backend.BackendResolutionException;
import org.sjf4j.processor.backend.BackendResolver;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.discovery.RegexEngineResolver;
import org.sjf4j.processor.method.ResolvedMethod;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.processor.schema.SchemaMethodCompiler.MethodPlan;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
                new SchemaResourceResolver(context, RegexEngineResolver.parsingEngine(engine), defaultDialect), fallbacks);
    }

    void emitFallbacks(GeneratedClass generated) {
        fallbacks.emit(generated);
    }

    void generate(ResolvedMethod resolved, GeneratedClass generated, boolean allowFallback) {
        MethodPlan method = compiler.compile(resolved, generated, allowFallback);
        if (method != null) emit(method, generated);
    }

    void generateAll(List<ResolvedMethod> methods, GeneratedClass generated, boolean allowFallback) {
        Map<String, ResolvedMethod> parserMethods = new HashMap<>();
        for (ResolvedMethod method : methods) {
            if (!method.type().getParameterTypes().isEmpty()
                    && context.types.isStreamingParser(method.type().getParameterTypes().get(0))) {
                parserMethods.put(overloadKey(method), method);
            }
        }
        for (ResolvedMethod method : methods) {
            if (isSerializedInput(method)) {
                ResolvedMethod parserMethod = parserMethods.get(overloadKey(method));
                if (parserMethod != null) {
                    emitInputAdapter(method, generated);
                    continue;
                }
            }
            generate(method, generated, allowFallback);
        }
    }

    private String overloadKey(ResolvedMethod method) {
        return method.declaration().getSimpleName() + "|" + method.type().getReturnType()
                + "|" + method.type().getParameterTypes().size();
    }

    private boolean isSerializedInput(ResolvedMethod method) {
        return !method.type().getParameterTypes().isEmpty()
                && (method.declaration().getParameters().get(0).getAnnotation(Input.class) != null
                || context.types.isStreamInput(method.type().getParameterTypes().get(0)));
    }

    private void emitInputAdapter(ResolvedMethod resolved, GeneratedClass generated) {
        ExecutableElement method = resolved.declaration();
        List<? extends TypeMirror> parameterTypes = resolved.type().getParameterTypes();
        TypeMirror inputType = parameterTypes.get(0);
        if (!context.types.isFullyResolved(inputType)
                || !context.types.isFullyResolved(resolved.type().getReturnType())) {
            generated.invalidate();
            context.error(method, "Streaming validator overloads cannot use unresolved type variables");
            return;
        }
        if (!context.types.isDocumentInput(inputType)) {
            generated.invalidate();
            context.error(method, "@Input must be String, byte[], InputStream, or Reader");
            return;
        }
        if (method.getAnnotation(ValidJsonSchema.class) != null
                || method.getParameters().get(0).getAnnotation(ValidJsonSchema.class) != null) {
            generated.invalidate();
            context.error(method, "Place @ValidJsonSchema on the StreamingParser overload; serialized overloads delegate to it");
            return;
        }
        if (parameterTypes.isEmpty() || parameterTypes.size() > 2
                || (parameterTypes.size() == 2
                && parameterTypes.get(1).getKind() != javax.lang.model.type.TypeKind.BOOLEAN)) {
            generated.invalidate();
            context.error(method, "Streaming validator overloads require an input and an optional primitive boolean strictFormat parameter");
            return;
        }
        if (parameterTypes.size() == 2 && method.getParameters().get(1).getAnnotation(Input.class) != null) {
            generated.invalidate();
            context.error(method, "@Input is only allowed on the first parameter");
            return;
        }

        if (inputBinder == null) {
            CompiledValidator options = generated.origin().getAnnotation(CompiledValidator.class);
            try {
                BackendDescriptor backend = new BackendResolver(context).resolve(options.format(), options.backend());
                inputBinder = generated.names().field("inputBinder");
                generated.addField(out -> out.line("private final " + backend.binderType()
                        + " " + inputBinder + " = new " + backend.binderType()
                        + "(org.sjf4j.NodeConfig.EXACT_NUMBERS);"));
            } catch (BackendResolutionException failure) {
                generated.invalidate();
                context.error(method, failure.getMessage());
                return;
            }
        }

        String result = resolved.type().getReturnType().toString();
        String name = method.getSimpleName().toString();
        boolean returnsBoolean = resolved.type().getReturnType().getKind() == javax.lang.model.type.TypeKind.BOOLEAN;
        boolean hasStrict = parameterTypes.size() == 2;
        generated.addMethod(out -> {
            out.line("@Override");
            out.beginBlock("public " + result + " " + name + "(" + inputType + " _input"
                    + (hasStrict ? ", boolean _strictFormat" : "") + ")");
            out.line("org.sjf4j.util.Asserts.notNull(_input, \"input\");");
            out.beginBlock("try (org.sjf4j.binding.StreamingParser parser = this." + inputBinder + ".createParser(_input))");
            String call = "this." + name + "(parser" + (hasStrict ? ", _strictFormat" : "") + ")";
            if (returnsBoolean) out.line("return " + call + ";");
            else out.line(call + ";");
            out.endBlock();
            out.beginBlock("catch (org.sjf4j.exception.NodeException failure)");
            out.line("throw failure;");
            out.endBlock();
            out.beginBlock("catch (Exception failure)");
            out.line("throw new org.sjf4j.exception.BindingException(\"Failed to read validation input\", failure);");
            out.endBlock();
            out.endBlock();
        });
    }

    private void emit(MethodPlan method, GeneratedClass generated) {
        boolean input = method.backend != null;
        boolean streamingParser = method.streamingParser;
        if (input && inputBinder == null) {
            inputBinder = generated.names().field("inputBinder");
            generated.addField(out -> out.line("private final " + method.backend.binderType()
                    + " " + inputBinder + " = new " + method.backend.binderType() + "(org.sjf4j.NodeConfig.EXACT_NUMBERS);"));
        }
        NameAllocator locals = input || streamingParser ? generated.names().memberSafeHelperLocals(method.value, method.strictParam)
                : generated.names().locals(method.method);
        List<SchemaFallbackEmitter.Plan> plans = method.bindings;
        String value = input ? locals.newName("node") : method.value;
        String strictParam = method.strictParam;
        boolean isBoolean = method.isBoolean;
        boolean isVoid = method.isVoid;
        boolean isResult = !isBoolean && !isVoid;
        // SchemaEmitter maintains its own helper names per root. Emit bindings
        // in inheritance order with one shared local-name allocator.
        final String failure = isVoid
                ? SchemaEmitter.DIAGNOSTIC_FAILURE : "return false;";
        String streamingValidator = null;
        List<String> emitted = null;
        if (method.streaming != null) {
            SchemaEmitter nodes = new SchemaEmitter(generated, "M" + methodSerial++, locals, engine);
            if (plans.size() == 1) nodes.inputFallback = plans.get(0);
            String streamingStrict = streamingParser || "false".equals(strictParam)
                    ? strictParam : "strictFormat";
            emitted = new InputSchemaEmitter(context, method.streaming, nodes, locals,
                    streamingStrict, failure).emit();
        } else if (method.kind == MethodPlan.Kind.COMPILED) {
            emitted = new ArrayList<String>();
            SchemaValue subject = method.subject;
            for (int i = 0; i < method.checks.size(); i++) {
                SchemaCheck check = method.checks.get(i);
                emitted.addAll(new SchemaEmitter(generated, "M" + methodSerial++, locals, engine).emitRoot(
                        check, subject, value, strictParam, failure));
                if (check.rejectsNull()) subject = subject.nonNull();
            }
        }
        if (method.kind == MethodPlan.Kind.RUNTIME) {
            for (SchemaFallbackEmitter.Plan plan : plans) plan.useRoot();
        }

        final String falseSchemaUri = method.falseSchemaUri;
        final String literal = method.literal;
        final List<String> checks = emitted;
        if (method.streaming != null && !streamingParser) {
            streamingValidator = generated.names().helperMethod("validateStreaming");
            final String helper = streamingValidator;
            generated.addHelper(helper, out -> {
                out.beginBlock("private " + (isBoolean ? "boolean " : "void ") + helper
                        + "(org.sjf4j.binding.StreamingParser parser, boolean strictFormat)"
                        + " throws java.io.IOException");
                out.line("parser.beginDocument();");
                for (String statement : checks) out.line(statement);
                out.line("parser.endDocument();");
                if (isBoolean) out.line("return true;");
                out.endBlock();
            });
        }
        // Allocate before source emission, sharing the method's local scope
        // with all inlined native checks.
        final String streamingValidatorMethod = streamingValidator;
        final String errors = isResult && plans.size() > 1 ? locals.newName("errors") : null;
        final String valid = isResult && plans.size() > 1 ? locals.newName("valid") : null;
        final String resultVar = isResult && plans.size() > 1 ? locals.newName("result") : null;
        generated.addMethod(out -> {
            out.line("@Override");
            out.beginBlock("public " + method.resultName + " " + method.method.getSimpleName()
                    + "(" + method.parameterDeclaration + ")");
            if (streamingParser) {
                out.line("org.sjf4j.util.Asserts.notNull(parser, \"parser\");");
                out.beginBlock("try");
                out.line("parser.beginDocument();");
                if (method.streaming != null) {
                    for (String statement : checks) out.line(statement);
                    out.line("parser.endDocument();");
                    if (isBoolean) out.line("return true;");
                } else {
                    String raw = locals.newName("node");
                    out.line("Object " + raw + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
                    out.line("parser.endDocument();");
                    if (isBoolean) {
                        for (SchemaFallbackEmitter.Plan plan : plans) {
                            out.line("if (!" + plan.rootReference() + ".isValid(" + raw + ", " + strictParam + ")) return false;");
                        }
                        out.line("return true;");
                    } else {
                        for (SchemaFallbackEmitter.Plan plan : plans) {
                            out.line(plan.rootReference() + ".requireValid(" + raw + ", " + strictParam + ");");
                        }
                    }
                }
                out.endBlock();
                out.beginBlock("catch (org.sjf4j.exception.NodeException failure)");
                out.line("throw failure;");
                out.endBlock();
                out.beginBlock("catch (Exception failure)");
                out.line("throw new org.sjf4j.exception.BindingException(\"Failed to read validation input\", failure);");
                out.endBlock();
            } else {
                if (input) {
                    out.line("org.sjf4j.util.Asserts.notNull(_input, \"input\");");
                    out.beginBlock("try (org.sjf4j.binding.StreamingParser parser = this." + inputBinder + ".createParser(_input))");
                    if (method.streaming != null) {
                        if (isBoolean) out.line("return " + streamingValidatorMethod + "(parser, " + strictParam + ");");
                        else out.line(streamingValidatorMethod + "(parser, " + strictParam + ");");
                    } else {
                        out.line("parser.beginDocument();");
                        if (method.kind == MethodPlan.Kind.RUNTIME) {
                            out.line("Object " + value + " = parser.readRaw(org.sjf4j.NodeConfig.EXACT_NUMBERS);");
                            out.line("parser.endDocument();");
                        }
                    }
                }
                if (method.streaming == null) {
                    // Null is a JSON instance. The schema, not an unconditional shortcut,
                    // decides whether it is valid for all three validator contracts.
                    if (method.kind == MethodPlan.Kind.CONSTANT) {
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
                        if (input) out.line("parser.endDocument();");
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
                        // All annotated schemas participate; report all failures in
                        // parent-to-child order instead of stopping at the first failure.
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
                }
                if (input) {
                    out.endBlock();
                    out.beginBlock("catch (org.sjf4j.exception.NodeException failure)");
                    out.line("throw failure;");
                    out.endBlock();
                    out.beginBlock("catch (Exception failure)");
                    out.line("throw new org.sjf4j.exception.BindingException(\"Failed to read validation input\", failure);");
                    out.endBlock();
                }
            }
            out.endBlock();
        });
    }

}
