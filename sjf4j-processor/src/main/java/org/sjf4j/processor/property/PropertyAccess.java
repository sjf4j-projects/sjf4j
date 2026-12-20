package org.sjf4j.processor.property;

import org.sjf4j.util.Asserts;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.TypeMirror;

/**
 * A resolved Java member used to read or write a node member.
 */
public final class PropertyAccess {

    private final Element member;
    private final TypeMirror type;
    private final boolean direct;

    PropertyAccess(Element member, TypeMirror type) {
        this(member, type, true);
    }

    PropertyAccess(Element member, TypeMirror type, boolean unshadowed) {
        this.member = Asserts.notNull(member, "member");
        this.type = Asserts.notNull(type, "type");
        this.direct = unshadowed && member.getModifiers().contains(Modifier.PUBLIC);
    }

    public Element member() {
        return member;
    }

    public TypeMirror type() {
        return type;
    }

    public String memberName() {
        return member.getSimpleName().toString();
    }

    /** Whether generated Java may use this selected member directly. */
    public boolean isDirect() {
        return direct;
    }

    public boolean isMethod() {
        return member.getKind() == ElementKind.METHOD;
    }

    public boolean isField() {
        return member.getKind() == ElementKind.FIELD;
    }
}
