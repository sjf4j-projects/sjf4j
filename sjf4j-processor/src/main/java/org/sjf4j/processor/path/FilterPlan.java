package org.sjf4j.processor.path;

import org.sjf4j.path.FilterExpr;
import org.sjf4j.processor.access.NodeAccess;

import javax.lang.model.type.TypeMirror;

/** Immutable, supported filter expression tree for direct Java generation. */
final class FilterPlan {
    enum Kind { LITERAL, PATH, NOT, AND, OR, COMPARE, FUNCTION, REGEX_MATCH, REGEX_SEARCH, FALLBACK }

    final Kind kind;
    final Object literal;
    final boolean rooted;
    final String[] members;
    /** Non-null only for mixed name/index paths; contains String or Integer selectors. */
    final Object[] selectors;
    /** Directly readable POJO prefix; remaining members use OBNT traversal. */
    final NodeAccess[] propertyPrefix;
    final NavigatorCodec codec;
    final boolean missingSuffix;
    final TypeMirror externalOwner;
    final FilterExpr.Op operator;
    final FilterPlan left;
    final FilterPlan right;
    final String functionName;
    final FilterPlan[] arguments;

    private FilterPlan(Kind kind, Object literal, boolean rooted, String[] members,
                       NodeAccess[] propertyPrefix, FilterExpr.Op operator,
                       FilterPlan left, FilterPlan right) {
        this(kind, literal, rooted, members, null, propertyPrefix, operator, left, right, null, null, null, false, null);
    }

    private FilterPlan(Kind kind, Object literal, boolean rooted, String[] members,
                       Object[] selectors, NodeAccess[] propertyPrefix, FilterExpr.Op operator,
                       FilterPlan left, FilterPlan right, String functionName, FilterPlan[] arguments,
                       NavigatorCodec codec, boolean missingSuffix, TypeMirror externalOwner) {
        this.kind = kind;
        this.literal = literal;
        this.rooted = rooted;
        this.members = members;
        this.selectors = selectors;
        this.propertyPrefix = propertyPrefix;
        this.operator = operator;
        this.left = left;
        this.right = right;
        this.functionName = functionName;
        this.arguments = arguments;
        this.codec = codec;
        this.missingSuffix = missingSuffix;
        this.externalOwner = externalOwner;
    }

    static FilterPlan literal(Object value) {
        return new FilterPlan(Kind.LITERAL, value, false, null, null, null, null, null);
    }

    static FilterPlan path(boolean rooted, String[] members,
                           Object[] selectors, NodeAccess[] propertyPrefix,
                           NavigatorCodec codec, boolean missingSuffix, TypeMirror externalOwner) {
        return new FilterPlan(Kind.PATH, null, rooted, members, selectors, propertyPrefix,
                null, null, null, null, null, codec, missingSuffix, externalOwner);
    }

    static FilterPlan not(FilterPlan value) {
        return new FilterPlan(Kind.NOT, null, false, null, null, null, value, null);
    }

    static FilterPlan binary(Kind kind, FilterExpr.Op operator, FilterPlan left, FilterPlan right) {
        return new FilterPlan(kind, null, false, null, null, operator, left, right);
    }

    static FilterPlan function(String name, FilterPlan[] arguments) {
        return new FilterPlan(Kind.FUNCTION, null, false, null, null, null,
                null, null, null, name, arguments, null, false, null);
    }

    static FilterPlan regexFunction(Kind kind, FilterPlan target, FilterPlan pattern) {
        return new FilterPlan(kind, null, false, null, null, null, target, pattern);
    }

    static FilterPlan fallback() {
        return new FilterPlan(Kind.FALLBACK, null, false, null, null, null, null, null);
    }
}
