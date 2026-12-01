package org.sjf4j.processor.discovery;

import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.processor.CompilationContext;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Resolves codec fields using compiler model types only. */
public final class ValueCodecResolver {
    private final CompilationContext context;
    private final List<TypeElement> interfaces;
    private final TypeMirror codecType;
    private final Map<String, Map<String, ValueCodecMetadata>> byType = new LinkedHashMap<>();
    private final Map<String, Map<String, ValueCodecMetadata>> resolved = new LinkedHashMap<>();

    public ValueCodecResolver(CompilationContext context, List<TypeElement> interfaces) {
        this.context = context;
        this.interfaces = interfaces;
        this.codecType = context.elements.getTypeElement(ValueCodec.class.getName()).asType();
        scan();
    }

    /** Check every visible declaration once TypeSystem is available. */
    void validateDeclarations() {
        for (Map<String, ValueCodecMetadata> formats : byType.values()) {
            for (ValueCodecMetadata codec : formats.values()) {
                try {
                    context.types.validateCodecDeclaration(codec.valueType, codec.rawType);
                } catch (IllegalArgumentException e) {
                    context.error(codec.declaration, e.getMessage());
                }
            }
        }
    }

    /** True if a codec is registered for this type or its nearest ancestor. */
    public boolean contains(TypeMirror valueType) {
        return registrations(valueType) != null;
    }

    /**
     * A statically known raw type is usable for specialization only if all
     * selectable declared formats agree (or an explicit format selects one).
     * Generated writers still check ValueInfo.rawClazz: runtime registrations
     * and NodeConfig defaults are not controlled by the processor.
     */
    public TypeMirror stableRawType(TypeMirror valueType, String format) {
        Map<String, ValueCodecMetadata> codecs = registrations(valueType);
        if (codecs == null) return null;
        if (format != null) {
            ValueCodecMetadata selected = codecs.get(format);
            return selected == null ? null : selected.rawType;
        }
        TypeMirror raw = null;
        for (ValueCodecMetadata codec : codecs.values()) {
            if (raw == null) {
                raw = codec.rawType;
            } else if (!context.typeUtils.isSameType(
                    context.typeUtils.erasure(raw), context.typeUtils.erasure(codec.rawType))) {
                return null;
            }
        }
        return raw;
    }

    /** All registered formats for a value type, including named alternatives. */
    public List<ValueCodecMetadata> all(TypeMirror valueType) {
        Map<String, ValueCodecMetadata> codecs = registrations(valueType);
        return codecs == null ? Collections.emptyList()
                : new ArrayList<>(codecs.values());
    }

    public ValueCodecMetadata resolve(TypeMirror valueType, String format) {
        Map<String, ValueCodecMetadata> codecs = registrations(valueType);
        if (codecs == null) return null;
        if (format == null) {
            // Prefer the explicitly selected default, then the first format.
            ValueCodecMetadata selected = codecs.values().iterator().next();
            for (ValueCodecMetadata candidate : codecs.values()) {
                NodeValue annotation = candidate.declaration.getAnnotation(NodeValue.class);
                if (candidate.format.isEmpty() || (annotation != null && annotation.defaultCodec())) {
                    selected = candidate;
                }
            }
            return selected;
        }
        return codecs.get(format);
    }

    /**
     * Runtime ValueRegistry resolves registered types breadth-first through
     * supertypes. Match that precedence, including ambiguity at equal distance.
     */
    private Map<String, ValueCodecMetadata> registrations(TypeMirror valueType) {
        if (!(valueType instanceof DeclaredType)) return null;
        String name = context.typeUtils.erasure(valueType).toString();
        if (resolved.containsKey(name)) return resolved.get(name);
        Map<String, ValueCodecMetadata> result = findRegistrations(valueType);
        resolved.put(name, result);
        return result;
    }

    private Map<String, ValueCodecMetadata> findRegistrations(TypeMirror valueType) {
        Map<String, ValueCodecMetadata> exact = byType.get(context.typeUtils.erasure(valueType).toString());
        if (exact != null) return exact;
        // A concrete annotated value binding takes precedence over ancestor codecs.
        if (context.annotations.hasNodeValue(valueType)) return null;
        ArrayDeque<TypeMirror> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(valueType);
        visited.add(context.typeUtils.erasure(valueType).toString());

        while (!queue.isEmpty()) {
            Map<String, ValueCodecMetadata> found = null;
            String matched = null;
            int breadth = queue.size();
            for (int i = 0; i < breadth; i++) {
                TypeMirror candidate = queue.remove();
                String key = context.typeUtils.erasure(candidate).toString();
                Map<String, ValueCodecMetadata> codecs = byType.get(key);
                if (codecs != null) {
                    if (found != null) {
                        Element element = context.typeUtils.asElement(valueType);
                        if (element != null) {
                            context.error(element, "ambiguous @NodeValue codecs for '"
                                    + valueType + "': registered for '" + matched
                                    + "' and '" + key + "' at the same type distance");
                        }
                        return found;
                    }
                    found = codecs;
                    matched = key;
                }
                for (TypeMirror parent : context.typeUtils.directSupertypes(candidate)) {
                    String name = context.typeUtils.erasure(parent).toString();
                    if (visited.add(name)) {
                        queue.add(parent);
                    }
                }
            }
            if (found != null) return found;
        }
        return null;
    }

    private void scan() {
        Map<String, String> explicitDefaults = new LinkedHashMap<>();
        for (TypeElement holder : interfaces) {
            // Resolve explicit defaults first,
            // then stable field name ordering.
            List<Element> declarations = new ArrayList<>();
            for (Element element : holder.getEnclosedElements()) {
                if (isCodecDeclaration(element)) declarations.add(element);
            }
            declarations.sort(Comparator
                    .comparing((Element element) -> !isDefaultCodec(element))
                    .thenComparing(element -> element.getSimpleName().toString()));
            for (Element element : declarations) {
                ValueCodecMetadata metadata = parse(element);
                if (metadata == null) continue;
                String typeName = context.typeUtils.erasure(metadata.valueType).toString();
                Map<String, ValueCodecMetadata> formats =
                        byType.computeIfAbsent(typeName, k -> new LinkedHashMap<>());
                ValueCodecMetadata previous = formats.putIfAbsent(metadata.format, metadata);
                if (previous != null) {
                    context.error(metadata.declaration, "duplicate @NodeValue codec format '"
                            + metadata.format + "' for type '" + typeName + "'; previously declared by "
                            + previous.declaration);
                }
                if (isDefaultCodec(element)) {
                    String previousDefault = explicitDefaults.putIfAbsent(typeName, element.toString());
                    if (previousDefault != null) {
                        context.error(element, "multiple default @NodeValue codecs for type '"
                                + typeName + "'; previously declared by " + previousDefault);
                    }
                }
            }
        }
    }

    private boolean isCodecDeclaration(Element element) {
        if (element.getKind() != ElementKind.FIELD) return false;
        if (element.getAnnotation(NodeValue.class) != null) return true;
        if (!element.getModifiers().containsAll(Arrays.asList(
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL))) return false;
        return context.typeUtils.isAssignable(context.typeUtils.erasure(element.asType()),
                context.typeUtils.erasure(codecType));
    }

    private boolean isDefaultCodec(Element declaration) {
        NodeValue annotation = declaration.getAnnotation(NodeValue.class);
        return annotation == null || annotation.defaultCodec() || annotation.format().isEmpty();
    }

    /** Validate a declaration using compiler model types, without initializing fields. */
    private ValueCodecMetadata parse(Element declaration) {
        TypeMirror type;
        VariableElement field = (VariableElement) declaration;
        if (!field.getModifiers().containsAll(Arrays.asList(
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL))
                || !context.typeUtils.isAssignable(context.typeUtils.erasure(field.asType()),
                        context.typeUtils.erasure(codecType))) {
            context.error(field, "@NodeValue codec field must be public static final ValueCodec<V, R>");
            return null;
        }
        type = field.asType();
        if (!(type instanceof DeclaredType)) {
            context.error(declaration, "@NodeValue codec declaration must specify concrete V/R classes");
            return null;
        }
        List<? extends TypeMirror> arguments = ((DeclaredType) type).getTypeArguments();
        if (arguments.size() != 2 || !concreteClass(arguments.get(0))
                || !concreteClass(arguments.get(1))) {
            context.error(declaration, "@NodeValue codec declaration must specify concrete V/R classes");
            return null;
        }
        NodeValue annotation = declaration.getAnnotation(NodeValue.class);
        String format = annotation == null ? "" : annotation.format();
        return new ValueCodecMetadata(arguments.get(0), arguments.get(1), format, declaration);
    }

    private boolean concreteClass(TypeMirror type) {
        return type instanceof DeclaredType
                && ((DeclaredType) type).getTypeArguments().isEmpty()
                && ((DeclaredType) type).asElement() instanceof TypeElement;
    }
}
