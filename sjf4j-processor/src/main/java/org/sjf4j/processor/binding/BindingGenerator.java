package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeNames;

import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.backend.BackendResolutionException;
import org.sjf4j.processor.backend.BackendResolver;

import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.method.ResolvedMethod;

import javax.lang.model.element.TypeElement;
import java.util.ArrayList;
import java.util.List;

/**
 * Generates implementations for {@code @CompiledBinder} interfaces. The
 * backend is resolved once per interface; method plans are checked before
 * shared read/write helpers and generated source are emitted.
 */
public final class BindingGenerator {

    private final CompilationContext context;
    private final BindingMethodGenerator methodGenerator;
    private final BackendResolver backendResolver;

    public BindingGenerator(CompilationContext context) {
        this.context = context;
        this.methodGenerator = new BindingMethodGenerator(context);
        this.backendResolver = new BackendResolver(context);
    }

    /** Generates a binder implementation for one annotated interface. */
    public void generate(TypeElement type) {
        if (!type.getTypeParameters().isEmpty()) {
            context.error(type, "@CompiledBinder interface cannot declare type parameters");
            return;
        }

        GeneratedClass generated = GeneratedClass.forInterface(context, type);
        CompiledBinder annotation = type.getAnnotation(CompiledBinder.class);
        if (annotation == null) {
            context.error(type, "Missing @CompiledBinder annotation");
            generated.invalidate();
            return;
        }

        BackendDescriptor descriptor;
        try {
            descriptor = backendResolver.resolve(annotation.format(), annotation.backend());
        } catch (BackendResolutionException e) {
            context.error(type, e.getMessage());
            generated.invalidate();
            return;
        }
        BindingBackendPlan backend = BindingBackendPlan.forImplementation(
                descriptor, annotation.implementation());
        boolean includeNulls = annotation.includeNulls();
        boolean exactNumbers = annotation.exactNumbers();
        boolean allowUnknownProperties = annotation.allowUnknownProperties();
        boolean allowNullProperties = annotation.allowNullProperties();
        String readConfig = exactNumbers ? "org.sjf4j.NodeConfig.EXACT_NUMBERS" : "org.sjf4j.NodeConfig.DEFAULT";
        if (!allowUnknownProperties || !allowNullProperties) {
            readConfig = "BINDING_READ_CONFIG";
            generated.addField(out -> out.line("private static final org.sjf4j.NodeConfig BINDING_READ_CONFIG = "
                    + "new org.sjf4j.NodeConfig(true, " + exactNumbers + ", " + allowUnknownProperties
                    + ", " + allowNullProperties + ");"));
        }

        List<ResolvedMethod> resolvedMethods = context.methods.abstractMethods(type);
        List<BindingPlan> plans = new ArrayList<BindingPlan>(resolvedMethods.size());

        for (ResolvedMethod resolved : resolvedMethods) {
            BindingPlan plan = methodGenerator.analyze(resolved, generated);

            if (plan != null) {
                plans.add(plan);
            }
        }

        if (!generated.isValid()) return;

        backend.configureBinder(generated, exactNumbers);

        TypeNames bindingNames = new TypeNames(generated.names());
        BindingCompiler compiler = new BindingCompiler(
                context, bindingNames, context.metadata, backend);
        List<BindingCompiler.CompiledMethod> compiled =
                new ArrayList<BindingCompiler.CompiledMethod>(plans.size());

        for (BindingPlan plan : plans) {
            BindingCompiler.CompiledMethod method = compiler.compile(plan, generated);

            if (method != null) {
                compiled.add(method);
            }
        }

        if (!generated.isValid()) return;

        compiler.planExecution(compiled, includeNulls);

        BindingEmitter emitter = new BindingEmitter(context, backend, bindingNames, compiler, includeNulls, exactNumbers,
                allowUnknownProperties, allowNullProperties, readConfig);

        for (BindingCompiler.CompiledMethod method : compiled) {
            emitter.emitMethod(method, generated);
        }

        for (TypePlan helper : compiler.helpers()) {
            emitter.emitHelper(helper, generated);
        }

        emitter.emitEnumFields(generated);
        generated.write();
    }
}
