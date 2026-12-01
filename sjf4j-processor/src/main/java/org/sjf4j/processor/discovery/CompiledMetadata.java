package org.sjf4j.processor.discovery;

import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.processor.CompilationContext;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import java.util.List;

/** Metadata visible to one generated interface, independent of runtime registries. */
public final class CompiledMetadata {
    private final CompilationContext context;
    private final ValueCodecResolver valueCodecs;

    public CompiledMetadata(CompilationContext context, List<TypeElement> interfaces) {
        this.context = context;
        this.valueCodecs = new ValueCodecResolver(context, interfaces);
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
            return resolved.getReturnType();
        }
        return null;
    }
}
