package org.sjf4j.processor.annotation;

import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.OneOf;

import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.List;

/**
 * Resolves node annotation semantics from SJF4J and compatible annotations.
 */
public final class NodeAnnotations {

    private static final String JACKSON2_CREATOR =
            "com.fasterxml.jackson.annotation.JsonCreator";
    private static final String JACKSON3_ALIAS =
            "tools.jackson.annotation.JsonAlias";
    private static final String JACKSON2_ALIAS =
            "com.fasterxml.jackson.annotation.JsonAlias";
    private static final String JACKSON3_PROPERTY =
            "tools.jackson.annotation.JsonProperty";
    private static final String JACKSON2_PROPERTY =
            "com.fasterxml.jackson.annotation.JsonProperty";
    private static final String FASTJSON2_PROPERTY =
            "com.alibaba.fastjson2.annotation.JSONField";

    /**
     * Returns the explicit node-facing property name, or null when none is declared.
     */
    public String explicitPropertyName(Element element) {
        NodeProperty property = element.getAnnotation(NodeProperty.class);
        if (property != null && !property.value().isEmpty()) return property.value();

        String name = stringValue(element, JACKSON3_PROPERTY, "value");
        if (name != null && !name.isEmpty()) return name;

        name = stringValue(element, JACKSON2_PROPERTY, "value");
        if (name != null && !name.isEmpty()) return name;

        name = stringValue(element, FASTJSON2_PROPERTY, "name");
        if (name != null && !name.isEmpty()) return name;

        return null;
    }

    /**
     * Returns the explicit node-facing property name or the Java fallback name.
     */
    public String propertyName(Element element, String fallback) {
        String name = explicitPropertyName(element);
        return name == null ? fallback : name;
    }

    /** Jackson 2 and 3 share com.fasterxml.jackson.annotation; no Jackson dependency is needed here. */
    public boolean hasJacksonCreator(Element element) {
        return AnnotationValues.find(element, JACKSON2_CREATOR) != null;
    }

    /** Returns aliases declared on one member or creator parameter. */
    public String[] propertyAliases(Element element) {
        NodeProperty property = element.getAnnotation(NodeProperty.class);
        if (property != null && property.aliases().length > 0) return property.aliases();
        String[] aliases = stringArrayValue(element, JACKSON3_ALIAS, "value");
        if (aliases.length != 0) return aliases;
        aliases = stringArrayValue(element, JACKSON2_ALIAS, "value");
        if (aliases.length != 0) return aliases;
        return stringArrayValue(element, FASTJSON2_PROPERTY, "alternateNames");
    }

    /** Null means unset; the empty format name is an explicit selection. */
    public String valueFormat(Element element) {
        NodeProperty property = element.getAnnotation(NodeProperty.class);
        return property == null || NodeProperty.VALUE_FORMAT_UNSET.equals(property.valueFormat())
                ? null : property.valueFormat();
    }

    /** Null means no pattern was declared. */
    public String valuePattern(Element element) {
        NodeProperty property = element.getAnnotation(NodeProperty.class);
        return property == null || property.valuePattern().isEmpty() ? null : property.valuePattern();
    }

    /** Class-level codec declaration, not a resolved node classification. */
    public boolean hasNodeValue(TypeMirror type) {
        return type instanceof DeclaredType
                && ((DeclaredType) type).asElement().getAnnotation(NodeValue.class) != null;
    }

    /** Class-level OneOf declaration, independent of dispatch eligibility. */
    public static OneOf oneOf(TypeMirror type) {
        return type instanceof DeclaredType
                ? ((DeclaredType) type).asElement().getAnnotation(OneOf.class) : null;
    }

    private String[] stringArrayValue(Element element, String annotationName, String memberName) {
        AnnotationValue member = AnnotationValues.explicit(AnnotationValues.find(element, annotationName), memberName);
        Object value = member == null ? null : member.getValue();
        if (!(value instanceof List)) return new String[0];
        List<?> values = (List<?>) value;
        String[] aliases = new String[values.size()];
        for (int i = 0; i < values.size(); i++) {
            Object alias = ((AnnotationValue) values.get(i)).getValue();
            aliases[i] = (String) alias;
        }
        return aliases;
    }

    private String stringValue(Element element, String annotationName, String memberName) {
        AnnotationValue member = AnnotationValues.explicit(AnnotationValues.find(element, annotationName), memberName);
        Object value = member == null ? null : member.getValue();
        return value instanceof String ? (String) value : null;
    }
}
