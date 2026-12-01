package org.sjf4j.processor.path;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.ValueCodecMetadata;

import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** Resolves navigator logical values using the shared per-interface codec metadata. */
final class NavigatorCodec {
    final TypeMirror domain;
    final ValueCodecMetadata declaration;
    final NodeKind kind;

    private NavigatorCodec(TypeMirror domain, ValueCodecMetadata declaration, NodeKind kind) {
        this.domain = domain;
        this.declaration = declaration;
        this.kind = kind;
    }

    static NavigatorCodec resolve(CompilationContext context, TypeMirror type) {
        type = context.types.concrete(type);
        if (type == null || type.getKind() != TypeKind.DECLARED) return null;
        NodeKind kind = context.metadata.nodeKind(type);
        if (!kind.isValueCodec()) return null;
        ValueCodecMetadata declaration = context.metadata.valueCodec(type, null);
        return new NavigatorCodec(context.typeUtils.erasure(type), declaration, kind);
    }

    boolean scalar() {
        return kind == NodeKind.VALUE_CODEC_STRING || kind == NodeKind.VALUE_CODEC_NUMBER
                || kind == NodeKind.VALUE_CODEC_BOOLEAN;
    }

    String reference() {
        return declaration.declaration.getEnclosingElement() + "." + declaration.declaration.getSimpleName();
    }
}
