package org.sjf4j.processor.path;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** Resolves navigator logical values using the shared per-interface codec metadata. */
final class NavigatorCodec {
    final TypeMirror domain;
    final ValueCodecMetadata declaration;
    final CompiledNodeKind kind;

    private NavigatorCodec(TypeMirror domain, ValueCodecMetadata declaration, CompiledNodeKind kind) {
        this.domain = domain;
        this.declaration = declaration;
        this.kind = kind;
    }

    static NavigatorCodec resolve(CompilationContext context, TypeMirror type) {
        type = context.types.concrete(type);
        if (type == null || type.getKind() != TypeKind.DECLARED) return null;
        CompiledNodeKind kind = context.types.nodeKind(type);
        if (!kind.isValueCodec()) return null;
        ValueCodecMetadata declaration = context.metadata.valueCodec(type, null);
        return new NavigatorCodec(context.typeUtils.erasure(type), declaration, kind);
    }

    boolean scalar() {
        return kind == CompiledNodeKind.VALUE_CODEC_STRING || kind == CompiledNodeKind.VALUE_CODEC_NUMBER
                || kind == CompiledNodeKind.VALUE_CODEC_BOOLEAN;
    }

    String reference() {
        return declaration.reference();
    }
}
