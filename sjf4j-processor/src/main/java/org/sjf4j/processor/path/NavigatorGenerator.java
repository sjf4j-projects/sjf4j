package org.sjf4j.processor.path;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.discovery.RegexEngineResolver;
import org.sjf4j.processor.method.ResolvedMethod;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import java.util.List;

/**
 * Generates implementations for @CompiledNavigator interfaces.
 *
 * <p>Interface-level orchestration only. Method analysis, path compilation,
 * and source emission are delegated to {@link NavigatorMethodAnalyzer},
 * {@link NavigatorCompiler}, and {@link NavigatorEmitter}, respectively.</p>
 */
public final class NavigatorGenerator {

    private final CompilationContext context;
    private final NavigatorMethodAnalyzer analyzer;

    public NavigatorGenerator(CompilationContext context) {
        this.context = context;
        this.analyzer = new NavigatorMethodAnalyzer(context);
    }

    /**
     * Generates one compiled navigator implementation.
     */
    public void generate(TypeElement type) {
        if (!type.getTypeParameters().isEmpty()) {
            context.error(
                    type,
                    "@CompiledNavigator interface cannot declare type parameters");
            return;
        }

        List<ResolvedMethod> methods = context.methods.abstractMethods(type);

        if (hasGenericInheritedAbstractMethod(type, methods)) return;

        GeneratedClass generated = GeneratedClass.forInterface(context, type);
        String engine = RegexEngineResolver.resolve(context, type, RegexEngineResolver.PATH_DEFAULT);
        if (engine == null) return;
        CompiledNavigator annotation = type.getAnnotation(CompiledNavigator.class);
        boolean allowFallback = annotation != null && annotation.fallback();
        Backend backend = annotation == null ? Backend.AUTO : annotation.backend();
        Format format = annotation == null ? Format.JSON : annotation.format();
        TypeNames names = new TypeNames(generated.names());
        NavigatorCompiler compiler = new NavigatorCompiler(context, engine, format, backend, names);
        NavigatorEmitter emitter = new NavigatorEmitter(context, engine, names, annotation == null || annotation.earlyTerminate());

        // Analyze the complete interface before compiling any node accesses.
        List<NavigatorPlan> plans = new java.util.ArrayList<>(methods.size());
        for (ResolvedMethod method : methods) {
            NavigatorPlan plan = analyzer.analyze(method, generated, allowFallback);
            if (plan != null) plans.add(plan);
        }
        // Even with analysis errors, continue compiling valid plans to collect
        // all diagnostics in one compiler invocation.
        // Resolve all paths and fallback decisions before emitting source.
        List<NavigatorCompiler.CompiledMethod> compiled = new java.util.ArrayList<>(plans.size());
        for (NavigatorPlan plan : plans) {
            NavigatorCompiler.CompiledMethod method = compiler.compile(plan, generated);
            if (method != null) compiled.add(method);
        }
        if (!generated.isValid()) return;

        for (NavigatorCompiler.CompiledMethod method : compiled) {
            emitter.emit(method, generated);
        }

        for (TypePlan helper : compiler.inputHelpers()) {
            emitter.emitInputHelper(helper, generated);
        }
        generated.write();
    }

    private boolean hasGenericInheritedAbstractMethod(
            TypeElement type,
            List<ResolvedMethod> methods) {

        for (ResolvedMethod resolved : methods) {
            ExecutableElement method = resolved.declaration();
            Element owner = method.getEnclosingElement();

            if (!(owner instanceof TypeElement) ||
                    owner.equals(type)) {
                continue;
            }

            TypeElement ownerType = (TypeElement) owner;

            if (ownerType.getTypeParameters().isEmpty()) continue;

            context.error(
                    method,
                    "@CompiledNavigator cannot inherit abstract method '" +
                            method.getSimpleName() +
                            "' from generic interface " +
                            ownerType.getQualifiedName());
            return true;
        }

        return false;
    }
}
