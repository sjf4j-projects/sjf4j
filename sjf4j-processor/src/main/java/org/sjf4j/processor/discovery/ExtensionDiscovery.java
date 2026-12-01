package org.sjf4j.processor.discovery;

import org.sjf4j.external.ExternalNode;
import org.sjf4j.processor.ProcessorContext;
import org.sjf4j.value.ValueCodec;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Discovers extension declarations visible to a single compiled interface. */
public final class ExtensionDiscovery {

    private final ProcessorContext context;

    public ExtensionDiscovery(ProcessorContext context) {
        this.context = context;
    }

    /** Includes each superinterface once, even in diamond inheritance. */
    public List<TypeElement> interfaces(TypeElement owner) {
        Map<String, TypeElement> result = new LinkedHashMap<>();
        collect(owner, result);
        return new ArrayList<>(result.values());
    }

    private void collect(TypeElement owner, Map<String, TypeElement> result) {
        if (result.putIfAbsent(owner.getQualifiedName().toString(), owner) != null) return;
        for (TypeMirror parent : owner.getInterfaces()) {
            Element element = context.typeUtils.asElement(parent);
            if (element instanceof TypeElement) collect((TypeElement) element, result);
        }
    }

    /** Built-in codec declarations followed by the interface-local declarations. */
    public List<TypeElement> codecInterfaces(List<TypeElement> interfaces) {
        Map<String, TypeElement> result = new LinkedHashMap<>();
        TypeElement builtins = context.elements.getTypeElement(ValueCodec.class.getName());
        result.put(builtins.getQualifiedName().toString(), builtins);
        for (TypeElement holder : interfaces) {
            result.putIfAbsent(holder.getQualifiedName().toString(), holder);
        }
        return new ArrayList<>(result.values());
    }

    /** External adapter fields visible to the compiled interface; no field is evaluated. */
    public List<ExternalNodeMetadata> externalNodes(List<TypeElement> interfaces) {
        TypeMirror adapterType = context.typeUtils.erasure(
                context.elements.getTypeElement(ExternalNode.class.getName()).asType());
        List<ExternalNodeMetadata> nodes = new ArrayList<>();

        for (TypeElement holder : interfaces) {
            for (Element member : holder.getEnclosedElements()) {
                if (member.getKind() != ElementKind.FIELD || !context.typeUtils.isAssignable(
                        context.typeUtils.erasure(member.asType()), adapterType)) continue;
                TypeMirror declaration = member.asType();
                if (!(declaration instanceof DeclaredType) || !context.typeUtils.isSameType(
                        context.typeUtils.erasure(declaration), adapterType)) {
                    context.error(member, "ExternalNode declaration must specify concrete N and C using ExternalNode<N,C>");
                    continue;
                }
                List<? extends TypeMirror> args = ((DeclaredType) declaration).getTypeArguments();
                if (args.size() != 2 || !concreteClass(args.get(0)) || !concreteClass(args.get(1))) {
                    context.error(member, "ExternalNode declaration must specify concrete N and C using ExternalNode<N,C>");
                    continue;
                }
                TypeMirror root = args.get(0);
                boolean conflict = false;
                for (ExternalNodeMetadata node : nodes) {
                    TypeMirror existing = node.nodeType;
                    if (context.typeUtils.isSameType(root, existing)) {
                        context.error(member, "duplicate ExternalNode root type '" + root + "'");
                        conflict = true;
                        break;
                    }
                    if (context.typeUtils.isAssignable(root, existing)
                            || context.typeUtils.isAssignable(existing, root)) {
                        context.error(member, "overlapping ExternalNode root types '" + existing + "' and '" + root + "'");
                        conflict = true;
                        break;
                    }
                }
                if (!conflict) nodes.add(new ExternalNodeMetadata(root, args.get(1), (VariableElement) member));
            }
        }
        return nodes;
    }

    private static boolean concreteClass(TypeMirror type) {
        return type instanceof DeclaredType && ((DeclaredType) type).getTypeArguments().isEmpty();
    }
}
