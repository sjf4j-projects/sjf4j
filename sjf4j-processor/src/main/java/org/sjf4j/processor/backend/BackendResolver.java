package org.sjf4j.processor.backend;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.processor.CompilationContext;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

/**
 * Resolves backend metadata independently of any Compiled feature.
 *
 * <p>Operation-specific execution strategies are selected by the caller after
 * resolving this descriptor.</p>
 */
public final class BackendResolver {

    private final CompilationContext context;

    public BackendResolver(CompilationContext context) {
        if (context == null) throw new NullPointerException("context");
        this.context = context;
    }

    public BackendDescriptor resolve(Format format, Backend backend) {
        if (format == null) throw new BackendResolutionException("Format must not be null");
        if (backend == null) throw new BackendResolutionException("Backend must not be null");

        BackendGroup group = BackendCatalog.group(format);

        if (backend == Backend.AUTO) {
            for (BackendDescriptor candidate : group.backends()) {
                if (usable(candidate)) return candidate;
            }

            throw new BackendResolutionException("No usable " + format +
                    " backend is visible on the compilation classpath; " +
                    "add an SJF4J backend adapter and its native library");
        }

        BackendDescriptor selected = group.find(backend);

        if (selected == null) {
            throw new BackendResolutionException("Backend " + backend +
                    " does not support format " + format);
        }

        /*
         * Check the native library first. An aggregate SJF4J artifact may make
         * every adapter visible even when the corresponding third-party
         * library is intentionally absent.
         */
        if (!libraryVisible(selected)) {
            throw new BackendResolutionException("Backend " + backend +
                    " requires native library type " + selected.libraryMarkerType() +
                    " on the compilation classpath");
        }

        if (!adapterVisible(selected)) {
            throw new BackendResolutionException("Backend " + backend +
                    " is not available on the compilation classpath; " +
                    "ensure the SJF4J backend adapter " + selected.binderType() +
                    " and its Reader/Writer types are present");
        }

        TypeElement binder = context.elements.getTypeElement(selected.binderType());

        if (!hasPublicNoArgsConstructor(binder)) {
            throw new BackendResolutionException("Backend " + backend +
                    " must expose a public no-arg constructor: " + selected.binderType());
        }

        return selected;
    }

    /**
     * AUTO requires both the native library and the SJF4J adapter. The native
     * marker is checked first so aggregate SJF4J artifacts do not force javac
     * to complete adapter classes whose optional dependencies are absent.
     */
    private boolean usable(BackendDescriptor descriptor) {
        if (!libraryVisible(descriptor) || !adapterVisible(descriptor)) return false;

        TypeElement binder = context.elements.getTypeElement(descriptor.binderType());
        return hasPublicNoArgsConstructor(binder);
    }

    private boolean libraryVisible(BackendDescriptor descriptor) {
        String marker = descriptor.libraryMarkerType();
        return marker == null || context.elements.getTypeElement(marker) != null;
    }

    private boolean adapterVisible(BackendDescriptor descriptor) {
        return context.elements.getTypeElement(descriptor.binderType()) != null
                && context.elements.getTypeElement(descriptor.parserType()) != null
                && context.elements.getTypeElement(descriptor.generatorType()) != null;
    }

    private boolean hasPublicNoArgsConstructor(TypeElement type) {
        if (type == null) return false;

        boolean declared = false;

        for (Element element : type.getEnclosedElements()) {
            if (element.getKind() != ElementKind.CONSTRUCTOR) continue;

            declared = true;
            ExecutableElement constructor = (ExecutableElement) element;

            if (constructor.getParameters().isEmpty()
                    && constructor.getModifiers().contains(Modifier.PUBLIC)) {
                return true;
            }
        }

        /* Public classes with no declared constructor have a public default one. */
        return !declared && type.getModifiers().contains(Modifier.PUBLIC);
    }
}
