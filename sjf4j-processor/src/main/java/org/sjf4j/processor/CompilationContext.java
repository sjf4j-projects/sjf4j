package org.sjf4j.processor;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.access.NodeAccessResolver;
import org.sjf4j.processor.access.StaticPathResolver;
import org.sjf4j.processor.annotation.NodeAnnotations;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.method.InterfaceMethodResolver;
import org.sjf4j.processor.property.PropertyResolver;
import org.sjf4j.processor.type.TypeSystem;

import javax.annotation.processing.Filer;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Compiler services for exactly one compiled interface.
 * Extension visibility and all dependent caches are fixed for its lifetime.
 */
public final class CompilationContext {

    private final ProcessorContext processor;
    public final TypeElement owner;
    public final Types typeUtils;
    public final Elements elements;
    public final Filer filer;
    public final ProcessingEnvironment processingEnvironment;

    public final TypeSystem types;
    public final NodeAnnotations annotations;
    public final PropertyResolver properties;
    public final NodeAccessResolver access;
    public final StaticPathResolver paths;
    public final InterfaceMethodResolver methods;
    public final CompiledMetadata metadata;
    public final List<TypeElement> extensionInterfaces;
    private final Map<TypeMirror, VariableElement> externalNodes;

    CompilationContext(ProcessorContext processor, TypeElement owner) {
        this.processor = processor;
        this.owner = owner;
        this.typeUtils = processor.typeUtils;
        this.elements = processor.elements;
        this.filer = processor.filer;
        this.processingEnvironment = processor.processingEnvironment;

        this.extensionInterfaces = processor.discovery.interfaces(owner);
        this.externalNodes = processor.discovery.externalNodes(extensionInterfaces);
        this.annotations = new NodeAnnotations();
        this.metadata = new CompiledMetadata(this, processor.discovery.codecInterfaces(extensionInterfaces));
        this.types = new TypeSystem(typeUtils, elements, new ArrayList<>(externalNodes.keySet()), metadata);
        for (Map.Entry<TypeMirror, VariableElement> entry : externalNodes.entrySet()) {
            TypeMirror root = entry.getKey();
            if (types.isObject(root) || types.nodeKind(root) != NodeKind.COMPILE_TIME_UNKNOWN) {
                error(entry.getValue(), "external node type must not be a native OBNT type: '" + root + "'");
            }
        }
        this.properties = new PropertyResolver(typeUtils, elements, processor.messager, types, annotations);
        this.access = new NodeAccessResolver(this);
        this.paths = new StaticPathResolver(access);
        this.methods = new InterfaceMethodResolver(typeUtils, elements, types);
    }

    /** Selects the unique local adapter for a statically known type. */
    public VariableElement externalNode(TypeMirror type) {
        if (externalNodes.isEmpty()) return null;
        TypeMirror actual = types.concrete(type);
        TypeMirror selected = null;
        for (TypeMirror root : externalNodes.keySet()) {
            if (!types.isAssignableErasure(actual, root)) continue;
            if (selected != null) {
                error(owner, "ambiguous ExternalNode roots for '" + type + "': '" + selected + "' and '" + root + "'");
                return null;
            }
            selected = root;
        }
        return externalNodes.get(selected);
    }

    /** Java reference to a local adapter field, or null at a dynamic boundary. */
    public String externalNodeReference(TypeMirror type) {
        VariableElement field = externalNode(type);
        return field == null ? null : field.getEnclosingElement() + "." + field.getSimpleName();
    }

    public void error(Element element, String message) {
        processor.error(element, message);
    }

    public void recordCompiledInterface(TypeElement type) {
        processor.recordCompiledInterface(type);
    }
}
