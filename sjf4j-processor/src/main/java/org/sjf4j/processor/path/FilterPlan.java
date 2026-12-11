package org.sjf4j.processor.path;

import org.sjf4j.path.FilterExpr;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.property.Property;

import javax.lang.model.type.TypeMirror;

/** Immutable, supported filter expression tree for direct Java generation. */
final class FilterPlan {
    enum Kind { LITERAL, PATH, NOT, AND, OR, COMPARE, FUNCTION, REGEX_MATCH, REGEX_SEARCH, FALLBACK }
    enum RegexMode { NONE, GENERIC, STRING_CONSTANT, STRING_DYNAMIC }

    final Kind kind;
    final Object literal;
    final boolean rooted;
    final String[] members;
    /** Non-null only for mixed name/index paths; contains String or Integer selectors. */
    final Object[] selectors;
    /** Directly readable POJO or local ExternalNode prefix; remaining members use OBNT traversal. */
    final NodeAccess[] accessPrefix;
    /** Non-null entries require an exact-class guard before reading the property. */
    final String[] exactOwners;
    final NavigatorCodec codec;
    final boolean valueRaw;
    final Property propertyCodec;
    final boolean missingSuffix;
    final String externalScalar;
    final TypeMirror leafType;
    final TypeMirror pathRootType;
    final FilterExpr.Op operator;
    final FilterPlan left;
    final FilterPlan right;
    final String functionName;
    final FilterPlan[] arguments;
    final RegexMode regexMode;

    private FilterPlan(Kind kind, Object literal, boolean rooted, String[] members,
                       NodeAccess[] accessPrefix, FilterExpr.Op operator,
                       FilterPlan left, FilterPlan right) {
        this(kind, literal, rooted, members, null, accessPrefix, operator, left, right, null, null, null, false, null, null, null, null, RegexMode.NONE, false, null);
    }

    private FilterPlan(Kind kind, Object literal, boolean rooted, String[] members,
                       Object[] selectors, NodeAccess[] accessPrefix, FilterExpr.Op operator,
                       FilterPlan left, FilterPlan right, String functionName, FilterPlan[] arguments,
                       NavigatorCodec codec, boolean missingSuffix, String externalScalar, TypeMirror leafType,
                       String[] exactOwners, TypeMirror pathRootType, RegexMode regexMode,
                       boolean valueRaw, Property propertyCodec) {
        this.kind = kind;
        this.literal = literal;
        this.rooted = rooted;
        this.members = members;
        this.selectors = selectors;
        this.accessPrefix = accessPrefix;
        this.exactOwners = exactOwners;
        this.regexMode = regexMode;
        this.operator = operator;
        this.left = left;
        this.right = right;
        this.functionName = functionName;
        this.arguments = arguments;
        this.codec = codec;
        this.valueRaw = valueRaw;
        this.propertyCodec = propertyCodec;
        this.missingSuffix = missingSuffix;
        this.externalScalar = externalScalar;
        this.leafType = leafType;
        this.pathRootType = pathRootType;
    }

    static FilterPlan literal(Object value) {
        return new FilterPlan(Kind.LITERAL, value, false, null, null, null, null, null);
    }

    static FilterPlan path(boolean rooted, String[] members,
                           Object[] selectors, NodeAccess[] accessPrefix,
                           NavigatorCodec codec, boolean missingSuffix, String externalScalar, TypeMirror leafType,
                           String[] exactOwners, TypeMirror pathRootType, boolean valueRaw, Property propertyCodec) {
        return new FilterPlan(Kind.PATH, null, rooted, members, selectors, accessPrefix,
                null, null, null, null, null, codec, missingSuffix, externalScalar, leafType, exactOwners, pathRootType, RegexMode.NONE, valueRaw, propertyCodec);
    }

    static FilterPlan not(FilterPlan value) {
        return new FilterPlan(Kind.NOT, null, false, null, null, null, value, null);
    }

    static FilterPlan binary(Kind kind, FilterExpr.Op operator, FilterPlan left, FilterPlan right) {
        return binary(kind, operator, left, right, RegexMode.NONE);
    }

    static FilterPlan binary(Kind kind, FilterExpr.Op operator, FilterPlan left, FilterPlan right,
                             RegexMode regexMode) {
        return new FilterPlan(kind, null, false, null, null, null, operator, left, right,
                null, null, null, false, null, null, null, null, regexMode, false, null);
    }

    static FilterPlan function(String name, FilterPlan[] arguments, boolean valueRaw) {
        return new FilterPlan(Kind.FUNCTION, null, false, null, null, null,
                null, null, null, name, arguments, null, false, null, null, null, null, RegexMode.NONE, valueRaw, null);
    }

    static FilterPlan regexFunction(Kind kind, FilterPlan target, FilterPlan pattern, RegexMode regexMode) {
        return binary(kind, null, target, pattern, regexMode);
    }

    static FilterPlan fallback() {
        return new FilterPlan(Kind.FALLBACK, null, false, null, null, null, null, null);
    }
}
