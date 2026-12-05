package org.sjf4j.processor.discovery;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.node.NodeIgnore;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.annotation.NodeAnnotations;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.MirroredTypeException;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Shared declaration semantics, independent of Compiler plans and backends. */
final class OneOfResolver {
    private final CompilationContext context;

    OneOfResolver(CompilationContext context) {
        this.context = context;
    }

    /** Resolve and validate a declaration without selecting an operation strategy. */
    OneOfMetadata resolve(TypeMirror declared, OneOf annotation, boolean parentAllowed) {
        if (annotation == null) return null;
        boolean key = !annotation.discriminatorKey().isEmpty();
        boolean path = !annotation.discriminatorPath().isEmpty();
        if (annotation.cases().length == 0) {
            throw invalid(declared, "empty cases");
        }
        if (key && path) {
            throw invalid(declared, "discriminatorKey and discriminatorPath are mutually exclusive");
        }
        if (annotation.scope() == OneOf.Scope.ROOT
                || (annotation.scope() == OneOf.Scope.PARENT && (!parentAllowed || !key))) {
            throw invalid(declared, "PARENT requires a property with discriminatorKey; ROOT is unsupported");
        }
        Set<String> whenValues = new HashSet<>();
        Set<JsonType> shapes = new HashSet<>();
        List<OneOfMetadata.Case> cases = new ArrayList<>();
        for (OneOfCase candidate : annotation.cases()) {
            TypeMirror subtype = oneOfCaseType(candidate);
            if (subtype == null) {
                throw invalid(declared, "cannot resolve case type");
            }
            if (context.types.isSameErasure(subtype, declared)) {
                throw invalid(declared, "case type must differ from declared type: " + subtype);
            }
            if (subtype.getKind().isPrimitive() || subtype.getKind() == TypeKind.VOID
                    || !context.types.isAssignableBoxed(subtype, declared)) {
                throw invalid(declared, "case type is not assignable: " + subtype);
            }
            if (NodeAnnotations.oneOf(subtype) != null) {
                throw invalid(declared, "case type declares @OneOf: " + subtype);
            }
            if (hasDirectParentOneOfField(subtype)) {
                throw invalid(declared, "case type contains a PARENT @OneOf property: " + subtype);
            }
            if (key) {
                CompiledNodeKind kind = context.types.nodeKind(subtype);
                TypeElement element = context.types.typeElement(subtype);
                if (element == null || element.getKind() == ElementKind.INTERFACE
                        || (kind != CompiledNodeKind.OBJECT_POJO && kind != CompiledNodeKind.OBJECT_JOJO)) {
                    throw invalid(declared, "key discriminator requires a POJO case: " + subtype);
                }
            }
            JsonType shape = JsonType.UNKNOWN;
            if (key || path) {
                if (candidate.when().length == 0) {
                    throw invalid(declared, "empty when for case " + subtype);
                }
                for (String when : candidate.when()) {
                    if (!whenValues.add(when)) {
                        throw invalid(declared, "duplicate discriminator value '" + when + "'");
                    }
                }
            } else {
                shape = staticOneOfRawShape(subtype);
                if (shape != JsonType.UNKNOWN && !shapes.add(shape)) {
                    throw invalid(declared, "duplicate raw JsonType " + shape);
                }
            }
            cases.add(new OneOfMetadata.Case(subtype, candidate.when(), shape));
        }
        return new OneOfMetadata(annotation, cases);
    }

    private TypeMirror oneOfCaseType(OneOfCase candidate) {
        try {
            Class<?> mapped = candidate.type();
            TypeElement element = context.elements.getTypeElement(mapped.getCanonicalName());
            return element == null ? null : element.asType();
        } catch (MirroredTypeException e) {
            return e.getTypeMirror();
        }
    }

    private JsonType staticOneOfRawShape(TypeMirror type) {
        CompiledNodeKind kind = context.types.nodeKind(type);
        if (kind.isValueCodec()) {
            TypeMirror raw = context.metadata.stableCodecRawType(type, null);
            return raw == null ? JsonType.UNKNOWN : context.types.jsonType(raw);
        }
        TypeElement element = context.types.typeElement(type);
        if (kind == CompiledNodeKind.OBJECT_POJO && element != null
                && element.getKind() == ElementKind.INTERFACE) return JsonType.UNKNOWN;
        return kind.jsonType();
    }

    /** Mirror Runtime's restriction, including non-public and inherited fields. */
    private boolean hasDirectParentOneOfField(TypeMirror subtype) {
        TypeElement current = context.types.typeElement(subtype);
        while (current != null) {
            for (Element member : current.getEnclosedElements()) {
                if (member.getKind() != ElementKind.FIELD
                        || member.getModifiers().contains(Modifier.STATIC)
                        || member.getModifiers().contains(Modifier.TRANSIENT)
                        || member.getAnnotation(NodeIgnore.class) != null) continue;
                OneOf nested = member.getAnnotation(OneOf.class);
                if (nested != null && nested.scope() == OneOf.Scope.PARENT) return true;
            }
            current = context.types.typeElement(current.getSuperclass());
        }
        return false;
    }

    boolean same(OneOf left, OneOf right) {
        if (left.scope() != right.scope() || left.onNoMatch() != right.onNoMatch()
                || !left.discriminatorKey().equals(right.discriminatorKey())
                || !left.discriminatorPath().equals(right.discriminatorPath())
                || left.cases().length != right.cases().length) return false;
        for (int i = 0; i < left.cases().length; i++) {
            OneOfCase a = left.cases()[i];
            OneOfCase b = right.cases()[i];
            TypeMirror aType = oneOfCaseType(a);
            TypeMirror bType = oneOfCaseType(b);
            if (aType == null || bType == null || !context.types.isSameErasure(aType, bType)
                    || !Arrays.equals(a.when(), b.when())) return false;
        }
        return true;
    }

    private IllegalArgumentException invalid(TypeMirror declared, String message) {
        return new IllegalArgumentException("Invalid @OneOf on " + declared + ": " + message);
    }
}
