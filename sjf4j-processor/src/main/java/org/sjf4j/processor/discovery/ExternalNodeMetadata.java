package org.sjf4j.processor.discovery;

import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

/** Compile-time declaration of a local ExternalNode, never an adapter instance. */
public final class ExternalNodeMetadata {
    public final TypeMirror nodeType;
    public final TypeMirror childType;
    public final VariableElement declaration;

    ExternalNodeMetadata(TypeMirror nodeType, TypeMirror childType, VariableElement declaration) {
        this.nodeType = nodeType;
        this.childType = childType;
        this.declaration = declaration;
    }

    public String reference() {
        return declaration.getEnclosingElement() + "." + declaration.getSimpleName();
    }
}
