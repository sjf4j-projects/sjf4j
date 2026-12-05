package org.sjf4j.processor.discovery;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.annotation.NodeAnnotations;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Metadata visible to one generated interface, independent of runtime registries. */
public final class CompiledMetadata {
    private final CompilationContext context;
    private final ValueCodecResolver valueCodecs;
    private final OneOfResolver oneOfResolver;
    private final List<ExternalNodeMetadata> externalNodes;
    private final Map<String, ExternalNodeMetadata> resolvedExternalNodes = new HashMap<>();

    public CompiledMetadata(CompilationContext context, List<TypeElement> interfaces,
                            List<ExternalNodeMetadata> externalNodes) {
        this.context = context;
        this.valueCodecs = new ValueCodecResolver(context, interfaces);
        this.oneOfResolver = new OneOfResolver(context);
        this.externalNodes = Collections.unmodifiableList(new ArrayList<>(externalNodes));
    }

    /** Validate extension declarations after the interface's TypeSystem is constructed. */
    public void validateExtensions() {
        valueCodecs.validateDeclarations();
        for (ExternalNodeMetadata node : externalNodes) {
            if (!context.types.canUseExternalNode(node.nodeType)) {
                context.error(node.declaration, "external node type must not be a native OBNT type: '"
                        + node.nodeType + "'");
            }
        }
    }

    /** Selects the unique local adapter for a statically known type. */
    public ExternalNodeMetadata externalNode(TypeMirror type) {
        if (externalNodes.isEmpty() || type == null) return null;
        TypeMirror actual = context.types.concrete(type);
        if (!(actual instanceof DeclaredType) || !context.types.canUseExternalNode(actual)) return null;
        String key = context.typeUtils.erasure(actual).toString();
        if (resolvedExternalNodes.containsKey(key)) return resolvedExternalNodes.get(key);
        ExternalNodeMetadata selected = null;
        for (ExternalNodeMetadata node : externalNodes) {
            if (!context.types.isAssignableErasure(actual, node.nodeType)) continue;
            if (selected != null) {
                context.error(context.owner, "ambiguous ExternalNode roots for '" + type
                        + "': '" + selected.nodeType + "' and '" + node.nodeType + "'");
                selected = null;
                break;
            }
            selected = node;
        }
        resolvedExternalNodes.put(key, selected);
        return selected;
    }

    /** Java reference to a local adapter field, or null at a dynamic boundary. */
    public String externalNodeReference(TypeMirror type) {
        ExternalNodeMetadata node = externalNode(type);
        return node == null ? null : node.reference();
    }

    /** Resolves a type-level OneOf declaration when an operation consumes it. */
    public OneOfMetadata oneOf(TypeMirror type) {
        TypeMirror declared = context.types.concrete(type);
        return oneOf(declared, NodeAnnotations.oneOf(declared), false);
    }

    /** Resolves a member or creator override; null means no declaration. */
    public OneOfMetadata oneOf(TypeMirror type, OneOf annotation, boolean parentAllowed) {
        return oneOfResolver.resolve(context.types.concrete(type), annotation, parentAllowed);
    }

    /** Compares declarations without accessing their class-valued annotation members directly. */
    public boolean sameOneOf(OneOf left, OneOf right) {
        return oneOfResolver.same(left, right);
    }

    /** Raw type of the default (null format) or explicitly selected codec. */
    public TypeMirror codecRawType(TypeMirror type, String format) {
        ValueCodecMetadata selected = valueCodec(type, format);
        if (selected != null) return selected.rawType;
        if (!hasFieldCodec(type) && (format == null || format.isEmpty())) {
            return annotatedRawType(type);
        }
        return null;
    }

    /** Whether a field-based codec is visible (including built-in declarations). */
    public boolean hasFieldCodec(TypeMirror type) {
        return valueCodecs.contains(type);
    }

    public ValueCodecMetadata valueCodec(TypeMirror type, String format) {
        return valueCodecs.resolve(type, format);
    }

    /** Selects the default matching input shape, then the first matching format. */
    public ValueCodecMetadata valueCodecForRead(TypeMirror type, JsonType shape) {
        ValueCodecMetadata preferred = valueCodec(type, null);
        if (preferred == null) return null;
        if (context.types.jsonType(preferred.rawType) == shape) return preferred;
        for (ValueCodecMetadata codec : valueCodecs(type)) {
            if (context.types.jsonType(codec.rawType) == shape) return codec;
        }
        return null;
    }

    public List<ValueCodecMetadata> valueCodecs(TypeMirror type) {
        return valueCodecs.all(type);
    }

    /** Uniform raw type across selectable formats, or null if not known. */
    public TypeMirror stableCodecRawType(TypeMirror type, String format) {
        if (hasFieldCodec(type)) return valueCodecs.stableRawType(type, format);
        return format == null || format.isEmpty() ? annotatedRawType(type) : null;
    }

    /** Raw type declared by a class-level @NodeValue binding. */
    private TypeMirror annotatedRawType(TypeMirror owner) {
        if (!context.annotations.hasNodeValue(owner)) return null;
        TypeElement element = (TypeElement) ((DeclaredType) owner).asElement();
        for (Element member : context.elements.getAllMembers(element)) {
            if (member.getKind() != ElementKind.METHOD) continue;
            ExecutableElement method = (ExecutableElement) member;
            if (method.getAnnotation(ValueToRaw.class) == null
                    || method.getModifiers().contains(Modifier.STATIC)
                    || !method.getParameters().isEmpty()) continue;
            ExecutableType resolved = (ExecutableType) context.typeUtils.asMemberOf(
                    (DeclaredType) owner, method);
            TypeMirror raw = resolved.getReturnType();
            try {
                context.types.validateCodecDeclaration(owner, raw);
            } catch (IllegalArgumentException e) {
                context.error(method, e.getMessage());
                return null;
            }
            return raw;
        }
        return null;
    }
}
