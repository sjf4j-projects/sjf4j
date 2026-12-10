package org.sjf4j.processor.path;

import org.sjf4j.path.FilterExpr;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
import org.sjf4j.processor.property.Property;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.List;
import java.util.Map;

/** Emits a direct predicate without runtime FilterExpr AST evaluation. */
final class FilterEmitter {
    private final Map<FilterPlan, String> paths = new IdentityHashMap<>();
    private final Map<FilterPlan, String> directPaths = new IdentityHashMap<>();
    private final Map<FilterPlan, String> constants = new IdentityHashMap<>();
    private final Set<FilterPlan> stringPaths = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<FilterPlan, String> regexHelpers = new IdentityHashMap<>();
    private final String engine;
    private String noArgsField;
    private final CompilationContext context;
    private final TypeSystem types;
    private final NodeReadEmitter reads;

    FilterEmitter(CompilationContext context, String engine) {
        this.context = context;
        this.engine = engine;
        this.types = context.types;
        this.reads = new NodeReadEmitter(types);
    }

    String emit(FilterPlan plan, GeneratedClass generated) {
        prepare(plan, generated);
        String method = generated.names().helperMethod("findFilter");
        generated.addHelper(method, out -> {
            out.beginBlock("private static boolean " + method +
                    "(Object root, Object current, org.sjf4j.node.NodeWalker.Access access)");
            out.line("return " + predicate(plan) + ";");
            out.endBlock();
        });
        return method;
    }

    private final Map<FilterPlan, String> codecFields = new IdentityHashMap<>();

    private void prepare(FilterPlan plan, GeneratedClass generated) {
        if (isRegexFunction(plan)) {
            if (plan.right.kind == FilterPlan.Kind.LITERAL && plan.right.literal instanceof String) {
                String field = generated.names().field("FILTER_REGEX");
                constants.put(plan, field);
                generated.addField(out -> out.line("private static final org.sjf4j.regex.Regex " + field +
                        " = org.sjf4j.path.PathSupport.compileRegex(" + engine + ", " +
                        JavaWriter.stringLiteral((String) plan.right.literal) + ");"));
            }
            prepareRegexHelper(plan, generated);
        } else if (isRegexOperator(plan)) {
            prepareRegexHelper(plan, generated);
        }
        if (plan.kind == FilterPlan.Kind.PATH) {
            NavigatorCodec codec = plan.codec;
            if (plan.propertyCodec != null) {
                Property property = plan.propertyCodec;
                TypeMirror domain = types.unwrapOptionalType(plan.leafType);
                if (domain == null) domain = plan.leafType;
                domain = context.typeUtils.erasure(domain);
                String format = property.valueFormat();
                String pattern = property.valuePattern();
                ValueCodecMetadata selected = context.metadata.valueCodec(domain, pattern == null ? format : null);
                String initializer;
                if (selected != null) {
                    initializer = "org.sjf4j.value.ValueInfo.ofCodec(" + JavaWriter.stringLiteral(selected.format)
                            + ", " + selected.valueType + ".class, " + selected.rawType + ".class, "
                            + selected.reference() + ")";
                    if (pattern != null) initializer += ".withPattern(" + JavaWriter.stringLiteral(pattern) + ")";
                } else {
                    initializer = "org.sjf4j.meta.TypeRegistry.requireRegisteredValueInfo("
                            + domain + ".class, " + nullableLiteral(format) + ", " + nullableLiteral(pattern) + ")";
                }
                String field = generated.names().field("FILTER_CODEC");
                codecFields.put(plan, field);
                String init = initializer;
                generated.addField(out -> out.line("private static final org.sjf4j.value.ValueInfo " + field
                        + " = " + init + ";"));
            } else if (codec != null && codec.declaration == null) {
                String field = generated.names().field("FILTER_CODEC");
                codecFields.put(plan, field);
                generated.addField(out -> out.line("private static final org.sjf4j.value.ValueInfo " + field
                        + " = org.sjf4j.value.ValueRegistry.analyzeByAnnotation("
                        + codec.domain + ".class);"));
            }
            int prefixLength = plan.accessPrefix.length;
            if (plan.members.length == 0 && (codec != null || plan.externalScalar != null)) {
                String helper = generated.names().helperMethod("filterValue");
                directPaths.put(plan, helper);
                generated.addHelper(helper, out -> {
                    out.beginBlock("private static Object " + helper
                            + "(Object node, org.sjf4j.node.NodeWalker.Access access)");
                    emitValueRaw(out, NameAllocator.forParameters("node", "access"), plan, "node", false);
                    out.endBlock();
                });
            }
            if (plan.selectors != null) {
                paths.put(plan, addSelectors(generated, plan.selectors));
            } else if (prefixLength < plan.members.length
                    || (plan.exactOwners != null && java.util.Arrays.stream(plan.exactOwners).anyMatch(owner -> owner != null))) {
                paths.put(plan, addSelectors(generated, plan.members));
            }
            if (prefixLength > 0) {
                String helper = generated.names().helperMethod("filterPath");
                directPaths.put(plan, helper);
                generated.addHelper(helper, out -> emitDirectPath(out, helper, plan));
            }
        } else if (plan.kind == FilterPlan.Kind.LITERAL && plan.literal instanceof Double) {
            String field = generated.names().field("FILTER_NUMBER");
            constants.put(plan, field);
            String value = JavaWriter.stringLiteral(plan.literal.toString());
            generated.addField(out -> out.line("private static final Double " + field +
                    " = Double.valueOf(" + value + ");"));
        } else if (plan.kind == FilterPlan.Kind.LITERAL && plan.literal instanceof FilterExpr.RegexExpr) {
            FilterExpr.RegexExpr regex = (FilterExpr.RegexExpr) plan.literal;
            String field = generated.names().field("FILTER_REGEX");
            constants.put(plan, field);
            generated.addField(out -> out.line("private static final org.sjf4j.regex.Regex " +
                    field + " = " + engine + ".create(" +
                    JavaWriter.stringLiteral(regex.expression()) + ", " + regex.flags() + ");"));
        } else if (plan.kind == FilterPlan.Kind.LITERAL && plan.literal instanceof List) {
            String field = generated.names().field("FILTER_ARRAY");
            constants.put(plan, field);
            List<?> values = (List<?>) plan.literal;
            StringBuilder initializer = new StringBuilder("java.util.Collections.unmodifiableList(" +
                    "java.util.Arrays.asList(new Object[] {");
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) initializer.append(", ");
                initializer.append(literal(values.get(i)));
            }
            initializer.append("}))");
            generated.addField(out -> out.line("private static final java.util.List<Object> " +
                    field + " = " + initializer + ";"));
        }
        if (plan.kind == FilterPlan.Kind.FUNCTION) {
            if (plan.arguments.length == 1 && noArgsField == null) {
                noArgsField = generated.names().field("FILTER_NO_ARGS");
                generated.addField(out -> out.line(
                        "private static final Object[] " + noArgsField + " = new Object[0];"));
            }
            for (FilterPlan argument : plan.arguments) prepare(argument, generated);
        }
        if (plan.left != null) prepare(plan.left, generated);
        if (plan.right != null) prepare(plan.right, generated);
    }

    private static boolean isRegexFunction(FilterPlan plan) {
        return plan.kind == FilterPlan.Kind.REGEX_MATCH || plan.kind == FilterPlan.Kind.REGEX_SEARCH;
    }

    private static boolean isRegexOperator(FilterPlan plan) {
        return plan.kind == FilterPlan.Kind.COMPARE && plan.operator == FilterExpr.Op.MATCH
                && plan.right.kind == FilterPlan.Kind.LITERAL
                && plan.right.literal instanceof FilterExpr.RegexExpr;
    }

    private void prepareRegexHelper(FilterPlan plan, GeneratedClass generated) {
        if (plan.regexMode != FilterPlan.RegexMode.STRING_CONSTANT
                && plan.regexMode != FilterPlan.RegexMode.STRING_DYNAMIC) return;
        boolean constant = plan.regexMode == FilterPlan.RegexMode.STRING_CONSTANT;
        if (plan.left.kind == FilterPlan.Kind.PATH) stringPaths.add(plan.left);
        if (!constant && plan.right.kind == FilterPlan.Kind.PATH) stringPaths.add(plan.right);
        String helper = generated.names().helperMethod("filterRegex");
        regexHelpers.put(plan, helper);
        String operation = plan.kind == FilterPlan.Kind.REGEX_MATCH ? "matches" : "find";
        generated.addHelper(helper, out -> {
            out.beginBlock("private static boolean " + helper + "(String text, " +
                    (constant ? "org.sjf4j.regex.Regex compiled" : "String pattern") + ")");
            if (constant) {
                out.line("return text != null && compiled." + operation + "(text);");
            } else {
                out.line("return text != null && pattern != null && org.sjf4j.path.PathSupport.compileRegex("
                        + engine + ", pattern)." + operation + "(text);");
            }
            out.endBlock();
        });
    }

    private String addSelectors(GeneratedClass generated, Object[] selectors) {
        String field = generated.names().field(selectors instanceof String[] ? "FILTER_PATH" : "FILTER_SELECTORS");
        StringBuilder init = new StringBuilder("new Object[] {");
        for (int i = 0; i < selectors.length; i++) {
            if (i > 0) init.append(", ");
            Object selector = selectors[i];
            if (selector instanceof String) {
                init.append(JavaWriter.stringLiteral((String) selector));
            } else {
                init.append("Integer.valueOf(").append(selector).append(")");
            }
        }
        init.append("}");
        generated.addField(out -> out.line("private static final Object[] " + field +
                " = " + init + ";"));
        return field;
    }

    /**
     * Directly read the statically resolved POJO prefix. The generated helper
     * reads each member once and checks null between accesses. An absent
     * intermediate node returns Nothing, not Java null.
     */
    private void emitDirectPath(JavaWriter out, String helper, FilterPlan plan) {
        boolean stringPath = stringPaths.contains(plan);
        String missing = stringPath ? "null" : plan.valueRaw
                ? "org.sjf4j.node.NodeMapper.toValueRaw(org.sjf4j.node.NodeWalker.MISSING, null, access, org.sjf4j.NodeConfig.DEFAULT)"
                : "org.sjf4j.node.NodeWalker.MISSING";
        out.beginBlock("private static " + (stringPath ? "String " : "Object ") + helper +
                "(Object node, org.sjf4j.node.NodeWalker.Access access)");
        out.line("if (node == null) return " + missing + ";");

        NodeAccess[] prefix = plan.accessPrefix;
        TypeMirror ownerType = plan.pathRootType;
        String owner = "((" + javaType(types.nodeKind(ownerType).isOptional() ? ownerType : prefix[0].ownerType()) + ") node)";
        NameAllocator names = NameAllocator.forParameters("node", "access");
        for (int i = 0; i < prefix.length; i++) {
            NodeAccess member = prefix[i];
            boolean wrapped = types.nodeKind(ownerType).isOptional();
            if (wrapped) {
                // A local also prevents evaluating the first cast more than once.
                String local = names.newName("wrapper");
                out.line(javaType(ownerType) + " " + local + " = " + owner + ";");
                owner = reads.unwrapOptional(out, names, ownerType, local, true);
                out.line("if (" + owner + " == null) return " + missing + ";");
            }
            if (member.kind() == NodeAccess.Kind.EXTERNAL) {
                String adapter = member.externalAdapter();
                boolean indexed = plan.members[i] == null;
                String selector = indexed ? plan.selectors[i].toString() : JavaWriter.stringLiteral(plan.members[i]);
                out.line("if (" + owner + " == null || !" + adapter + ".jsonType(" + owner + ")"
                        + (indexed ? ".isArray()" : ".isObject()") + ") return " + missing + ";");
                String value = "filterValue" + i;
                String child = javaType(member.readType());
                out.line(child + " " + value + " = " + adapter + (indexed ? ".getInArray(" : ".getInObject(")
                        + owner + ", " + selector + ");");
                if (indexed) {
                    out.beginBlock("if (" + value + " == null)");
                    String size = names.newName("size");
                    out.line("int " + size + " = " + adapter + ".sizeInArray(" + owner + ");");
                    out.line("if (" + selector + " < -" + size + " || " + selector + " >= " + size
                            + ") return " + missing + ";");
                    out.endBlock();
                } else {
                    out.line("if (" + value + " == null && !" + adapter + ".containsInObject("
                            + owner + ", " + selector + ")) return " + missing + ";");
                }
                if (i + 1 < prefix.length) out.line("if (" + value + " == null) return " + missing + ";");
                owner = value;
                ownerType = member.readType();
                continue;
            }
            String exactOwner = plan.exactOwners[i];
            if (exactOwner != null) {
                // A subclass may hide a field or change the node-facing property.
                // Specialize only the exact compile-time type; otherwise use OBNT.
                String actual = i == 0 && !wrapped ? "node" : owner;
                String fallback = pathValue(plan, actual, i);
                out.line("if (" + actual + ".getClass() != " +
                        exactOwner + ".class) return " + fallback + ";");
            }
            String value = "filterValue" + i;
            String read = reads.name(member, owner, JavaWriter.stringLiteral(plan.members[i]));
            out.line(javaType(member.readType()) + " " + value + " = " + read + ";");
            if (i + 1 < prefix.length) {
                out.line("if (" + value +
                        " == null) return " + missing + ";");
            }
            owner = value;
            ownerType = member.readType();
        }

        if (plan.missingSuffix) {
            out.line("return " + missing + ";");
        } else if (prefix.length < plan.members.length) {
            out.line("return " + pathValue(plan, owner, prefix.length) + ";");
        } else {
            emitValueRaw(out, names, plan, owner, true);
        }
        out.endBlock();
    }

    private void emitValueRaw(JavaWriter out, NameAllocator names, FilterPlan plan, String node, boolean typed) {
        if (stringPaths.contains(plan)) {
            out.line("return " + node + ";");
            return;
        }
        TypeMirror leafType = plan.leafType;
        if (types.nodeKind(leafType).isOptional() && (plan.codec != null || plan.propertyCodec != null || plan.externalScalar != null)) {
            String wrapper = names.newName("leafWrapper");
            out.line(javaType(leafType) + " " + wrapper + " = "
                    + (typed ? "" : "(" + javaType(leafType) + ") ") + node + ";");
            node = reads.unwrapOptional(out, names, leafType, wrapper, false);
            typed = true;
            leafType = types.unwrapOptionalType(leafType);
        }
        if (plan.externalScalar == null) {
            if (plan.valueRaw && plan.codec == null && plan.propertyCodec == null) {
                CompiledNodeKind kind = types.nodeKind(leafType);
                if (kind.jsonType().isValue()) {
                    String resolved = "org.sjf4j.NodeKind." + kind.name();
                    out.line("access.kind = " + (leafType.getKind().isPrimitive() ? resolved
                            : node + " == null ? org.sjf4j.NodeKind.VALUE_NULL : " + resolved) + ";");
                    out.line("return " + node + ";");
                    return;
                }
            }
            if (plan.propertyCodec != null) {
                out.line("return org.sjf4j.node.NodeMapper.toValueRaw(" + node + ", "
                        + codecFields.get(plan) + ", access, org.sjf4j.NodeConfig.DEFAULT);");
            } else if (plan.codec != null) {
                NavigatorCodec codec = plan.codec;
                String raw = codec.declaration == null
                        ? codecFields.get(plan) + ".valueToRaw(" + node + ")"
                        : codec.reference() + ".valueToRaw("
                                + (typed ? node : "(" + codec.domain + ") " + node) + ")";
                out.line("if (" + node + " == null) { access.kind = org.sjf4j.NodeKind.VALUE_NULL; return null; }");
                out.line("access.kind = org.sjf4j.NodeKind." + codec.kind.name() + ";");
                out.line("return " + raw + ";");
            } else {
                out.line("return " + (plan.valueRaw
                        ? "org.sjf4j.node.NodeMapper.toValueRaw(" + node + ", null, access, org.sjf4j.NodeConfig.DEFAULT)" : node) + ";");
            }
            return;
        }
        String value = typed ? node : "externalValue";
        if (!typed) out.line(javaType(leafType) + " " + value + " = (" + javaType(leafType) + ") " + node + ";");
        out.line("if (" + value + " == null) { access.kind = org.sjf4j.NodeKind.VALUE_NULL; return null; }");
        String adapter = plan.externalScalar;
        out.beginBlock("switch (" + adapter + ".jsonType(" + value + "))");
        out.line("case NULL: access.kind = org.sjf4j.NodeKind.VALUE_NULL; return null;");
        out.line("case STRING: access.kind = org.sjf4j.NodeKind.VALUE_STRING; return " + adapter + ".toString(" + value + ");");
        out.line("case NUMBER: access.kind = org.sjf4j.NodeKind.VALUE_NUMBER; return " + adapter + ".toNumber(" + value + ");");
        out.line("case BOOLEAN: access.kind = org.sjf4j.NodeKind.VALUE_BOOLEAN; return " + adapter + ".toBoolean(" + value + ");");
        out.line("case OBJECT: access.kind = org.sjf4j.NodeKind.OBJECT_EXTERNAL; return " + value + ";");
        out.line("case ARRAY: access.kind = org.sjf4j.NodeKind.ARRAY_EXTERNAL; return " + value + ";");
        out.line("default: access.kind = org.sjf4j.NodeKind.UNKNOWN; return " + value + ";");
        out.endBlock();
    }

    private String pathValue(FilterPlan plan, String node, int start) {
        return "org.sjf4j.path.PathSupport." + (plan.valueRaw ? "valueRaw(" : "value(")
                + node + ", " + paths.get(plan) + ", " + start
                + (plan.valueRaw ? "" : ", " + plan.members.length) + ", access)";
    }

    private String javaType(TypeMirror type) {
        return types.concrete(type).toString();
    }

    private String nullableLiteral(String value) {
        return value == null ? "null" : JavaWriter.stringLiteral(value);
    }

    private String literal(Object value) {
        if (value == null) return "null";
        if (value instanceof String) return JavaWriter.stringLiteral((String) value);
        if (value instanceof Boolean) return value.toString();
        if (value instanceof Double) {
            return "Double.valueOf(" + JavaWriter.stringLiteral(value.toString()) + ")";
        }
        throw new AssertionError(value.getClass().getName());
    }

    private String predicate(FilterPlan plan) {
        switch (plan.kind) {
            case LITERAL:
            case FUNCTION:
                return "org.sjf4j.path.FilterExpr.truth(" + valueWithKind(plan) + ")";
            case PATH:
                if (plan.members.length == 0) return "true";
                if (plan.missingSuffix && plan.accessPrefix.length == 0) return "false";
                return "(" + value(plan) +
                        " != org.sjf4j.node.NodeWalker.MISSING)";
            case NOT:
                return "(!" + predicate(plan.left) + ")";
            case AND:
                return "(" + predicate(plan.left) + " && " + predicate(plan.right) + ")";
            case OR:
                return "(" + predicate(plan.left) + " || " + predicate(plan.right) + ")";
            case REGEX_MATCH: case REGEX_SEARCH:
                return regexPredicate(plan);
            case COMPARE:
                if (isRegexOperator(plan)) return regexPredicate(plan);
                return "org.sjf4j.path.FilterExpr.compare(org.sjf4j.path.FilterExpr.Op." +
                        plan.operator.name() + ", " + valueWithKind(plan.left) + ", " +
                        valueWithKind(plan.right) + ")";
            default:
                throw new AssertionError(plan.kind);
        }
    }

    private String regexPredicate(FilterPlan plan) {
        String target = value(plan.left);
        boolean operator = isRegexOperator(plan);
        String compiled = constants.get(plan);
        String helper = regexHelpers.get(plan);
        if (helper != null) {
            return helper + "(" + target + ", " +
                    (compiled != null ? compiled : value(plan.right)) + ")";
        }
        if (operator) {
            return "org.sjf4j.path.FilterExpr.compare(org.sjf4j.path.FilterExpr.Op.MATCH, "
                    + valueWithKind(plan.left) + ", " + valueWithKind(plan.right) + ")";
        }
        String method = plan.kind == FilterPlan.Kind.REGEX_MATCH ? "match" : "search";
        return "org.sjf4j.path.PathSupport." + method + "(" + target + ", "
                + valueKind(plan.left) + ".jsonType(), "
                + (compiled != null ? compiled : value(plan.right) + ", " + valueKind(plan.right) + ".jsonType(), " + engine) + ")";
    }

    // Java evaluates arguments left-to-right: read each value and its kind
    // before the next evaluation can overwrite the shared Access.
    private String valueWithKind(FilterPlan plan) {
        return value(plan) + ", " + valueKind(plan);
    }

    private String valueKind(FilterPlan plan) {
        switch (plan.kind) {
            case LITERAL:
                String kind = plan.literal == null ? "VALUE_NULL"
                        : plan.literal instanceof String ? "VALUE_STRING"
                        : plan.literal instanceof Number ? "VALUE_NUMBER"
                        : plan.literal instanceof Boolean ? "VALUE_BOOLEAN"
                        : plan.literal instanceof List ? "ARRAY_LIST" : "UNKNOWN";
                return "org.sjf4j.NodeKind." + kind;
            case PATH:
                return "access.kind";
            case FUNCTION:
                if ("value".equals(plan.functionName) && plan.arguments.length == 1)
                    return valueKind(plan.arguments[0]);
                return "access.kind";
            case REGEX_MATCH: case REGEX_SEARCH:
            case NOT: case AND: case OR: case COMPARE:
                return "org.sjf4j.NodeKind.VALUE_BOOLEAN";
            default: throw new AssertionError(plan.kind);
        }
    }

    private String value(FilterPlan plan) {
        switch (plan.kind) {
            case LITERAL:
                if (plan.literal instanceof Double || plan.literal instanceof FilterExpr.RegexExpr
                        || plan.literal instanceof List) {
                    return constants.get(plan);
                }
                return literal(plan.literal);
            case PATH:
                if (directPaths.containsKey(plan)) {
                    return directPaths.get(plan) + "(" +
                            (plan.rooted ? "root" : "current") + ", access)";
                }
                if (plan.missingSuffix) return plan.valueRaw
                        ? "org.sjf4j.node.NodeMapper.toValueRaw(org.sjf4j.node.NodeWalker.MISSING, null, access, org.sjf4j.NodeConfig.DEFAULT)"
                        : "org.sjf4j.node.NodeWalker.MISSING";
                if (plan.members.length == 0) {
                    String node = plan.rooted ? "root" : "current";
                    return plan.valueRaw ? "org.sjf4j.node.NodeMapper.toValueRaw(" + node + ", null, access, org.sjf4j.NodeConfig.DEFAULT)" : node;
                }
                return pathValue(plan, plan.rooted ? "root" : "current", 0);
            case FUNCTION:
                if ("value".equals(plan.functionName) && plan.arguments.length == 1)
                    return value(plan.arguments[0]);
                StringBuilder args = new StringBuilder();
                if (plan.arguments.length == 1) {
                    args.append(noArgsField);
                } else {
                    args.append("new Object[] {");
                    for (int i = 1; i < plan.arguments.length; i++) {
                        if (i > 1) args.append(", ");
                        args.append(value(plan.arguments[i]));
                    }
                    args.append("}");
                }
                boolean typedTarget = "length".equals(plan.functionName) || "count".equals(plan.functionName)
                        || ("value".equals(plan.functionName) && plan.valueRaw);
                String result = "org.sjf4j.path.FunctionRegistry.invoke(" +
                        JavaWriter.stringLiteral(plan.functionName) + ", " +
                        (typedTarget ? valueWithKind(plan.arguments[0]) : value(plan.arguments[0]) + ", null") + ", " + args + ")";
                return plan.valueRaw ? "org.sjf4j.node.NodeMapper.toValueRaw(" + result + ", null, access, org.sjf4j.NodeConfig.DEFAULT)" : result;
            case REGEX_MATCH: case REGEX_SEARCH:
            case NOT: case AND: case OR: case COMPARE:
                return "Boolean.valueOf(" + predicate(plan) + ")";
            default:
                throw new AssertionError(plan.kind);
        }
    }
}
