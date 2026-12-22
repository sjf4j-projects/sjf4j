package org.sjf4j.processor.path;

import org.sjf4j.processor.code.MethodSignature;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Emits direct Java traversal from a fully resolved FindPlan. No path shape,
 * member access, or Java type resolution is performed while writing source.
 */
final class FindEmitter {
    private final TypeSystem types;
    private final NodeReadEmitter reads;
    private final CompilationContext context;
    private final String engine;

    FindEmitter(CompilationContext context, String engine) {
        this.context = context;
        this.engine = engine;
        this.types = context.types;
        this.reads = new NodeReadEmitter(context.types);
    }

    void emit(FindPlan plan, GeneratedClass generated) {
        emit(plan, generated, null);
    }

    String registerRaw(FindPlan plan, GeneratedClass generated) {
        String helper = generated.names().helperMethod("findInputNode");
        emit(plan, generated, helper);
        return helper;
    }

    private void emit(FindPlan plan, GeneratedClass generated, String helper) {
        final Map<FindPlan.Step, String> filters = new IdentityHashMap<>();
        prepareFilters(plan.traversal, plan.expression, generated, filters, -1, -1);

        final Map<FindPlan.Step, String> descendants = new LinkedHashMap<>();
        collectDescendants(plan.traversal, generated, descendants);
        for (Map.Entry<FindPlan.Step, String> descendant : descendants.entrySet()) {
            generated.addHelper(descendant.getValue(), out -> emitDescendantHelper(
                    out, plan, descendant.getKey(), descendant.getValue(),
                    filters, descendants));
        }

        if (helper != null) {
            generated.addHelper(helper, out -> {
                out.beginBlock("private void " + helper + "(Object root, java.util.List<Object> result)");
                emitTraversal(out, plan, NameAllocator.forParameters("root", "result"),
                        "root", "result", filters, descendants);
                out.endBlock();
            });
            return;
        }

        generated.addMethod(out -> {
            VariableElement root = plan.root;
            String rootName = root.getSimpleName().toString();
            NameAllocator names = generated.names().locals(plan.method);

            out.line("@Override");
            out.beginBlock(MethodSignature.override(plan.method, false));

            if (!root.asType().getKind().isPrimitive()) {
                out.line("org.sjf4j.util.Asserts.notNull(" + rootName + ", " +
                        JavaWriter.stringLiteral(rootName) + ");");
            }

            String result = names.newName("result");
            out.line("java.util.ArrayList<" + JavaExpressions.boxedType(types, plan.elementType) + "> " + result +
                    " = new java.util.ArrayList<>();");

            emitTraversal(out, plan, names, rootName, result, filters, descendants);
            out.line("return " + result + ";");
            out.endBlock();
        });
    }

    private void emitTraversal(JavaWriter out, FindPlan plan, NameAllocator names,
                               String root, String result, Map<FindPlan.Step, String> filters,
                               Map<FindPlan.Step, String> descendants) {
        out.line("org.sjf4j.NodeKind.requireObnt(" + root + ");");
        String access = "null";
        if (plan.needsAccess) {
            access = names.newName("access");
            out.line("org.sjf4j.node.NodeWalker.Access " + access +
                    " = new org.sjf4j.node.NodeWalker.Access();");
        }
        emitStep(out, names, plan.traversal, root, root, result,
                filters, descendants, access, true, null);
    }

    private void collectDescendants(FindPlan.Step step, GeneratedClass generated,
                                    Map<FindPlan.Step, String> descendants) {
        if (step == null) return;
        if (step.kind == FindPlan.Kind.DESCENDANT) {
            boolean bound = step.access == null || step.access.externalAdapter() == null;
            descendants.put(step, bound ? generated.names().type("FindDescendant")
                    : generated.names().helperMethod("findDescendant"));
        }
        for (FindPlan.Step alternative : step.alternatives) {
            collectDescendants(alternative, generated, descendants);
        }
        collectDescendants(step.next, generated, descendants);
    }

    private void emitDescendantHelper(JavaWriter out, FindPlan plan,
                                      FindPlan.Step descendant, String helper,
                                      Map<FindPlan.Step, String> filters,
                                      Map<FindPlan.Step, String> descendants) {
        String adapter = descendant.access == null ? null : descendant.access.externalAdapter();
        boolean bound = adapter == null;
        String rootType = plan.root == null ? "Object" : plan.root.asType().toString();
        String resultType = "java.util.List<" + JavaExpressions.boxedType(types, plan.elementType) + ">";
        String accessType = "org.sjf4j.node.NodeWalker.Access";
        if (bound) {
            out.beginBlock("private static final class " + helper
                    + " implements java.util.function.BiConsumer<String, Object>, org.sjf4j.util.IdxConsumer<Object>");
            out.line("private final " + rootType + " root;");
            out.line("private final " + resultType + " result;");
            out.line("private final " + accessType + " access;");
            out.line("private org.sjf4j.path.TravAccess frame;");
            out.beginBlock("private " + helper + "(" + rootType + " root, "
                    + resultType + " result, " + accessType + " access)");
            out.line("this.root = root;");
            out.line("this.result = result;");
            out.line("this.access = access;");
            out.endBlock();
            out.blank();
            out.line("@Override");
            out.beginBlock("public void accept(String key, Object child)");
            out.line("visit(child, frame.child());");
            out.endBlock();
            out.blank();
            out.line("@Override");
            out.beginBlock("public void accept(int index, Object child)");
            out.line("visit(child, frame.child());");
            out.endBlock();
            out.blank();
            out.beginBlock("private void visit(Object current, org.sjf4j.path.TravAccess trav)");
        } else {
            out.beginBlock("private static void " + helper + "(" + rootType + " root, "
                    + JavaExpressions.boxedType(types, descendant.valueType) + " current, "
                    + resultType + " result, " + accessType + " access)");
        }
        out.line("if (current == null) return;");

        NameAllocator names = NameAllocator.forParameters("root", "current", "result", "access", "trav", "frame");
        FindPlan.Step selector = descendant.next;
        if (bound && selector.kind == FindPlan.Kind.READ
                && selector.segment instanceof PathSegment.Name
                && selector.access.kind() == NodeAccess.Kind.DYNAMIC) {
            emitDescendantNameFastPath(out, names, selector, filters, descendants);
        }
        String shape = names.newName("shape");
        out.line("org.sjf4j.JsonType " + shape + " = "
                + (bound ? "trav.bind" : adapter + ".jsonType") + "(current);");
        if (selector.kind == FindPlan.Kind.FILTER
                || selector.kind == FindPlan.Kind.UNION) {
            // Descendant selection only applies filters/unions to containers.
            // A direct scalar filter retains the ordinary selection behavior.
            out.beginBlock("if (" + shape + ".isObject() || " + shape + ".isArray())");
            emitStep(out, names, selector, "current", "root", "result",
                    filters, descendants, "access", true, shape);
            out.endBlock();
        } else {
            emitStep(out, names, selector, "current", "root", "result",
                    filters, descendants, "access", true, shape);
        }
        if (bound) {
            out.line("if (!" + shape + ".isObject() && !" + shape + ".isArray()) return;");
            String previous = names.newName("previous");
            out.line("org.sjf4j.path.TravAccess " + previous + " = frame;");
            out.line("frame = trav;");
            out.beginBlock("try");
            out.line("if (" + shape + ".isObject()) trav.forEachObject(this);");
            out.line("else trav.forEachArray(this);");
            out.endBlock();
            out.beginBlock("finally");
            out.line("frame = " + previous + ";");
            out.endBlock();
        } else {
            out.beginBlock("if (" + shape + ".isObject())");
            out.beginBlock(adapter + ".forEachObject(current, (key, child) ->");
            out.line(helper + "(root, child, result, access);");
            out.endBlock(");");
            out.endBlock();
            out.beginBlock("else if (" + shape + ".isArray())");
            out.beginBlock(adapter + ".forEachArray(current, (index, child) ->");
            out.line(helper + "(root, child, result, access);");
            out.endBlock(");");
            out.endBlock();
        }
        out.endBlock();
        if (bound) out.endBlock();
    }

    /** Native Map/List descendant-name traversal mirrors Runtime. */
    private void emitDescendantNameFastPath(JavaWriter out, NameAllocator names,
                                            FindPlan.Step selector,
                                            Map<FindPlan.Step, String> filters,
                                            Map<FindPlan.Step, String> descendants) {
        String node = names.newName("node");
        String map = names.newName("map");
        String list = names.newName("list");
        String value = names.newName("value");
        String key = JavaWriter.stringLiteral(((PathSegment.Name) selector.segment).name);
        out.line("Object " + node + " = current;");
        out.beginBlock("while (" + node + " instanceof java.util.Optional)");
        out.line(node + " = ((java.util.Optional<?>) " + node + ").orElse(null);");
        out.endBlock();
        out.line("if (" + node + " == null || " + node + " instanceof Number || "
                + node + " instanceof String || " + node + " instanceof Boolean) return;");
        out.beginBlock("if (" + node + " instanceof java.util.Map)");
        out.line("java.util.Map<?, ?> " + map + " = (java.util.Map<?, ?>) " + node + ";");
        out.line("Object " + value + " = " + map + ".get(" + key + ");");
        out.beginBlock("if (" + value + " != null || " + map + ".containsKey(" + key + "))");
        emitStep(out, names, selector.next, value, "root", "result", filters, descendants, "access");
        out.endBlock();
        out.beginBlock("for (Object child : " + map + ".values())");
        out.line("visit(child, trav);");
        out.endBlock();
        out.line("return;");
        out.endBlock();
        out.beginBlock("if (" + node + " instanceof java.util.List)");
        out.line("java.util.List<?> " + list + " = (java.util.List<?>) " + node + ";");
        out.beginBlock("if (" + list + " instanceof java.util.RandomAccess)");
        String index = names.newName("index");
        String size = names.newName("size");
        out.beginBlock("for (int " + index + " = 0, " + size + " = " + list + ".size(); "
                + index + " < " + size + "; " + index + "++)");
        out.line("visit(" + list + ".get(" + index + "), trav);");
        out.endBlock();
        out.endBlock();
        out.beginBlock("else");
        out.beginBlock("for (Object child : " + list + ")");
        out.line("visit(child, trav);");
        out.endBlock();
        out.endBlock();
        out.line("return;");
        out.endBlock();
    }

    private void prepareFilters(FindPlan.Step step, String expression,
                                GeneratedClass generated, Map<FindPlan.Step, String> fields,
                                int unionIndex, int choiceIndex) {
        if (step == null) return;
        if (step.kind == FindPlan.Kind.FILTER) {
            if (step.filter == null) throw new AssertionError("Missing filter plan");
            if (step.filter.kind != FilterPlan.Kind.FALLBACK) {
                fields.put(step, new FilterEmitter(context, engine).emit(step.filter, generated));
            } else {
                String field = generated.names().field("FIND_FILTER");
                String helper = generated.names().helperMethod("findFilter");
                fields.put(step, helper);
                String parsed = "org.sjf4j.path.JsonPath.parse(" +
                        JavaWriter.stringLiteral(expression) + ", " + engine + ").segments()[" + step.segmentIndex + "]";
                if (unionIndex == step.segmentIndex) {
                    parsed = "((org.sjf4j.path.PathSegment.Union) " + parsed +
                            ").union[" + choiceIndex + "]";
                }
                final String filterReference = parsed;
                generated.addField(out -> out.line(
                        "private static final org.sjf4j.path.FilterExpr " + field +
                                " = ((org.sjf4j.path.PathSegment.Filter) " + filterReference +
                                ").filterExpr;"));
                generated.addHelper(helper, out -> {
                    out.beginBlock("private static boolean " + helper +
                            "(Object root, Object current, org.sjf4j.node.NodeWalker.Access access)");
                    out.line("return " + field + ".evalTruth(root, current, access);");
                    out.endBlock();
                });
            }
        }
        if (step.kind == FindPlan.Kind.UNION) {
            for (int i = 0; i < step.alternatives.size(); i++) {
                prepareFilters(step.alternatives.get(i), expression, generated, fields,
                        step.segmentIndex, i);
            }
        } else {
            for (FindPlan.Step alternative : step.alternatives) {
                prepareFilters(alternative, expression, generated, fields, unionIndex, choiceIndex);
            }
            prepareFilters(step.next, expression, generated, fields, unionIndex, choiceIndex);
        }
    }

    private void emitStep(JavaWriter out, NameAllocator names, FindPlan.Step step,
                          String owner, String root, String result,
                          Map<FindPlan.Step, String> filters,
                          Map<FindPlan.Step, String> descendants, String accessVar) {
        emitStep(out, names, step, owner, root, result, filters, descendants, accessVar, false, null);
    }

    private void emitStep(JavaWriter out, NameAllocator names, FindPlan.Step step,
                          String owner, String root, String result,
                          Map<FindPlan.Step, String> filters,
                          Map<FindPlan.Step, String> descendants, String accessVar,
                          boolean ownerKnownNonNull, String knownShape) {
        switch (step.kind) {
            case COLLECT_NULL:
                out.line(result + ".add(null);");
                return;
            case UNWRAP: {
                String content = reads.unwrapOptional(out, names, step.ownerType, owner, ownerKnownNonNull);
                out.beginBlock("if (" + content + " != null)");
                if (step.alternatives.size() > 1) {
                    String adapter = step.next.access.externalAdapter();
                    String shape = names.newName("shape");
                    out.line("org.sjf4j.JsonType " + shape + " = " + adapter + ".jsonType(" + content + ");");
                    out.beginBlock("if (" + shape + ".isObject() || " + shape + ".isArray())");
                    emitStep(out, names, step.next, content, root, result,
                            filters, descendants, accessVar, true, shape);
                    out.endBlock();
                    out.beginBlock("else");
                    emitStep(out, names, step.alternatives.get(1), owner, root, result,
                            filters, descendants, accessVar, true, null);
                    out.endBlock();
                } else {
                    emitStep(out, names, step.next, content, root, result,
                            filters, descendants, accessVar, true, null);
                }
                out.endBlock();
                if (!step.alternatives.isEmpty()) {
                    out.beginBlock("else" + (ownerKnownNonNull ? "" : " if (" + owner + " != null)"));
                    emitStep(out, names, step.alternatives.get(0), owner, root, result,
                            filters, descendants, accessVar, true, null);
                    out.endBlock();
                }
                return;
            }
            case COLLECT: {
                TypeMirror valueType = types.optionalProjectionType(step.ownerType, step.valueType);
                String value = reads.projectOptional(out, names, step.ownerType, step.valueType,
                        owner, ownerKnownNonNull);
                if (!types.isObject(step.valueType) &&
                        !types.isAssignableBoxedGeneric(valueType, step.valueType)) {
                    if (types.isObject(step.ownerType) && !types.nodeKind(step.valueType).isOptional()) {
                        // Keep the existing direct cast for compatible runtime values;
                        // only a mismatched value needs transparent projection.
                        String rawType = JavaExpressions.boxedRawType(types, context.typeUtils, step.valueType);
                        value = "(" + owner + " instanceof " + rawType + " ? " + owner
                                + " : org.sjf4j.util.Optionals.unwrapAll(" + owner + "))";
                    }
                    value = "(" + JavaExpressions.boxedType(types, step.valueType) + ") " + value;
                }
                out.line(result + ".add(" + value + ");");
                return;
            }
            case EMPTY:
                return;
            case UNION:
                for (FindPlan.Step alternative : step.alternatives) {
                    emitStep(out, names, alternative, owner, root, result,
                            filters, descendants, accessVar, ownerKnownNonNull, knownShape);
                }
                return;
            case DESCENDANT:
                String helper = descendants.get(step);
                if (step.access == null || step.access.externalAdapter() == null) {
                    out.line("new " + helper + "(" + root + ", " + result + ", " + accessVar
                            + ").visit(" + owner + ", new org.sjf4j.path.TravAccess());");
                } else {
                    out.line(helper + "(" + root + ", " + owner + ", " + result + ", " + accessVar + ");");
                }
                return;
            default:
                break;
        }

        boolean guarded = !ownerKnownNonNull && !step.ownerType.getKind().isPrimitive();
        if (guarded) out.beginBlock("if (" + owner + " != null)");

        switch (step.kind) {
            case READ:
                emitRead(out, names, step, owner, root, result, filters, descendants,
                        accessVar, knownShape);
                break;
            case WILDCARD:
            case SLICE:
            case FILTER:
                emitSelection(out, names, step, owner, root, result, filters,
                        descendants, accessVar, knownShape);
                break;
            default:
                throw new AssertionError(step.kind);
        }
        if (guarded) out.endBlock();
    }

    private void emitRead(JavaWriter out, NameAllocator names, FindPlan.Step step,
                          String owner, String root, String result,
                          Map<FindPlan.Step, String> filters,
                          Map<FindPlan.Step, String> descendants, String accessVar,
                          String knownShape) {
        NodeAccess nodeAccess = step.access;
        String value = names.newName("value");
        if (nodeAccess.kind() == NodeAccess.Kind.DYNAMIC || nodeAccess.kind() == NodeAccess.Kind.EXTERNAL) {
            boolean name = step.segment instanceof PathSegment.Name;
            String adapter = nodeAccess.externalAdapter();
            // A dynamic descendant selector has a bound frame in its helper.
            if (knownShape != null && adapter == null) {
                out.beginBlock("if (" + knownShape + (name ? ".isObject()" : ".isArray() && trav.isIndexed()") + ")");
                String argument = name ? JavaWriter.stringLiteral(((PathSegment.Name) step.segment).name)
                        : Integer.toString(((PathSegment.Index) step.segment).index);
                out.line("trav." + (name ? "accessInObject(" : "accessInArray(") + argument + ");");
                out.beginBlock("if (trav.present)");
                String childType = JavaExpressions.boxedType(types, nodeAccess.readType());
                out.line(childType + " " + value + " = " + (types.isObject(nodeAccess.readType()) ? "" : "(" + childType + ") ")
                        + "trav.node;");
                emitStep(out, names, step.next, value, root, result, filters, descendants, accessVar);
                out.endBlock();
                out.endBlock();
                return;
            }
            String childType = JavaExpressions.boxedType(types, nodeAccess.readType());
            if (adapter != null) {
                String shape = knownShape != null ? knownShape : names.newName("shape");
                if (knownShape == null) {
                    out.line("org.sjf4j.JsonType " + shape + " = " + adapter + ".jsonType(" + owner + ");");
                }
                out.beginBlock("if (" + shape + (name ? ".isObject()" : ".isArray()") + ")");
                String argument = name ? JavaWriter.stringLiteral(((PathSegment.Name) step.segment).name)
                        : Integer.toString(((PathSegment.Index) step.segment).index);
                out.line(childType + " " + value + " = " + adapter + (name ? ".getInObject(" : ".getInArray(")
                        + owner + ", " + argument + ");");
                if (name) {
                    out.beginBlock("if (" + value + " != null || " + adapter + ".containsInObject("
                            + owner + ", " + argument + "))");
                } else {
                    String size = names.newName("size");
                    out.line("int " + size + " = " + value + " == null ? " + adapter
                            + ".sizeInArray(" + owner + ") : 0;");
                    out.beginBlock("if (" + value + " != null || (" + argument + " >= -" + size
                            + " && " + argument + " < " + size + "))");
                }
                emitStep(out, names, step.next, value, root, result, filters, descendants, accessVar);
                out.endBlock();
                out.endBlock();
            } else {
                String argument = name ? JavaWriter.stringLiteral(((PathSegment.Name) step.segment).name)
                        : Integer.toString(((PathSegment.Index) step.segment).index);
                out.line("org.sjf4j.node.NodeWalker.tryAccessForGetIn" + (name ? "Object(" : "Array(")
                        + owner + ", " + argument + ", " + accessVar + ");");
                out.beginBlock("if (" + accessVar + ".present)");
                out.line(childType + " " + value + " = " + (types.isObject(nodeAccess.readType()) ? "" : "(" + childType + ") ")
                        + accessVar + ".node;");
                emitStep(out, names, step.next, value, root, result, filters, descendants, accessVar);
                out.endBlock();
            }
            return;
        }

        if (step.segment instanceof PathSegment.Name) {
            String key = JavaWriter.stringLiteral(((PathSegment.Name) step.segment).name);
            String expression = reads.name(nodeAccess, owner, key);
            out.line(JavaExpressions.boxedType(types, step.valueType) + " " + value + " = " + expression + ";");
            if (nodeAccess.kind() == NodeAccess.Kind.MAP ||
                    nodeAccess.kind() == NodeAccess.Kind.JSON_OBJECT) {
                out.beginBlock("if (" + value + " != null || " + owner +
                        ".containsKey(" + key + "))");
                emitStep(out, names, step.next, value, root, result,
                        filters, descendants, accessVar);
                out.endBlock();
            } else {
                emitStep(out, names, step.next, value, root, result,
                        filters, descendants, accessVar);
            }
            return;
        }

        if (step.segment instanceof PathSegment.Index) {
            String size = step.ownerType.getKind() == TypeKind.ARRAY
                    ? owner + ".length" : owner + ".size()";
            String index = names.newName("index");
            out.line("int " + index + " = " + ((PathSegment.Index) step.segment).index + ";");
            out.line("if (" + index + " < 0) " + index + " += " + size + ";");
            out.beginBlock("if (" + index + " >= 0 && " + index + " < " + size + ")");
            out.line(JavaExpressions.boxedType(types, step.valueType) + " " + value + " = " +
                    reads.index(nodeAccess, owner, index) + ";");
            emitStep(out, names, step.next, value, root, result,
                    filters, descendants, accessVar);
            out.endBlock();
            return;
        }
        throw new AssertionError(step.segment);
    }

    private void emitSelection(JavaWriter out, NameAllocator names, FindPlan.Step step,
                               String owner, String root, String result,
                               Map<FindPlan.Step, String> filters,
                               Map<FindPlan.Step, String> descendants, String accessVar,
                               String knownShape) {
        FindPlan.Traversal traversal = step.traversal;
        boolean slice = step.kind == FindPlan.Kind.SLICE;
        String item = names.newName("item");

        // Direct enhanced-for paths for known collection types.
        if (traversal == FindPlan.Traversal.MAP_VALUES || traversal == FindPlan.Traversal.ITERABLE) {
            String iterable = traversal == FindPlan.Traversal.MAP_VALUES ? owner + ".values()" : owner;
            out.beginBlock("for (" + JavaExpressions.boxedType(types, step.valueType) + " " + item +
                    " : " + iterable + ")");
            emitSelectionChild(out, names, step, item, root, result,
                    filters, descendants, accessVar);
            out.endBlock();
            return;
        }

        // JsonObject/JOJO can visit declared and dynamic members directly,
        // without allocating entry snapshots for declared JOJO properties.
        if (traversal == FindPlan.Traversal.OBJECT_FOREACH) {
            String key = names.newName("key");
            out.beginBlock(owner + ".forEach((" + key + ", " + item + ") ->");
            emitSelectionChild(out, names, step, item, root, result,
                    filters, descendants, accessVar);
            out.endBlock(");");
            return;
        }

        // POJO wildcard/filter are object-property enumeration, not Java array access.
        if (traversal == FindPlan.Traversal.OBJECT_WALKER) {
            emitObjectCallback(out, names, step, owner, root, result,
                    filters, descendants, accessVar, item, null);
            return;
        }

        // An Object or external tree can represent either an array or an object.
        if (traversal == FindPlan.Traversal.DYNAMIC) {
            String adapter = step.access == null ? null : step.access.externalAdapter();
            String shape = knownShape != null ? knownShape : names.newName("shape");
            String bound = knownShape != null && adapter == null ? "trav" : null;
            if (slice && adapter == null && bound == null) {
                bound = names.newName("trav");
                out.line("org.sjf4j.path.TravAccess " + bound + " = new org.sjf4j.path.TravAccess();");
                out.line("org.sjf4j.JsonType " + shape + " = " + bound + ".bind(" + owner + ");");
            } else if (knownShape == null) {
                out.line("org.sjf4j.JsonType " + shape + " = "
                        + (adapter == null ? "org.sjf4j.JsonType.of(" : adapter + ".jsonType(") + owner + ");");
            }
            if (!slice) {
                out.beginBlock("if (" + shape + ".isObject())");
                emitObjectCallback(out, names, step, owner, root, result,
                        filters, descendants, accessVar, item, bound);
                out.endBlock();
            }
            String indexed = slice && bound != null ? " && " + bound + ".isIndexed()" : "";
            out.beginBlock((slice ? "if (" : "else if (") + shape + ".isArray()" + indexed + ")");
            if (slice) {
                emitIndexedSelection(out, names, step, owner, root, result,
                        filters, descendants, accessVar, item, true, bound);
            } else {
                emitArrayCallback(out, names, step, owner, root, result,
                        filters, descendants, accessVar, item, bound);
            }
            out.endBlock();
            if (step.kind == FindPlan.Kind.FILTER) {
                out.beginBlock("else");
                if (!step.alternatives.isEmpty()) {
                    emitStep(out, names, step.alternatives.get(0), owner, root, result,
                            filters, descendants, accessVar, true, null);
                    out.endBlock();
                    return;
                }
                out.beginBlock("if (" + filters.get(step) +
                        "(" + root + ", " + owner + ", " + accessVar + "))");
                // Scalar filtering keeps the same already-guarded owner.
                emitStep(out, names, step.next, owner, root, result,
                        filters, descendants, accessVar, true, null);
                out.endBlock();
                out.endBlock();
            }
            return;
        }

        if (traversal == FindPlan.Traversal.SCALAR) {
            out.beginBlock("if (" + filters.get(step) +
                    "(" + root + ", " + owner + ", " + accessVar + "))");
            emitStep(out, names, step.next, owner, root, result,
                    filters, descendants, accessVar, true, null);
            out.endBlock();
            return;
        }

        emitIndexedSelection(out, names, step, owner, root, result,
                filters, descendants, accessVar, item, false, null);
    }

    private void emitObjectCallback(JavaWriter out, NameAllocator names, FindPlan.Step step,
                                    String owner, String root, String result,
                                    Map<FindPlan.Step, String> filters,
                                    Map<FindPlan.Step, String> descendants,
                                    String accessVar, String item, String bound) {
        String key = names.newName("key");
        String adapter = step.access == null ? null : step.access.externalAdapter();
        boolean dynamicChild = adapter != null && types.isObject(step.valueType) && !types.isObject(step.access.readType());
        out.beginBlock((bound != null ? bound + ".forEachObject(" :
                (adapter == null ? "org.sjf4j.node.NodeWalker" : adapter) + ".forEachObject(" + owner + ", ") + "(" + (dynamicChild ? "String " : "") + key + ", " + (dynamicChild ? "Object " : "") + item + ") ->");
        emitSelectionChild(out, names, step, item, root, result,
                filters, descendants, accessVar);
        out.endBlock(");");
    }

    private void emitArrayCallback(JavaWriter out, NameAllocator names, FindPlan.Step step,
                                   String owner, String root, String result,
                                   Map<FindPlan.Step, String> filters,
                                   Map<FindPlan.Step, String> descendants,
                                   String accessVar, String item, String bound) {
        String index = names.newName("index");
        String adapter = step.access == null ? null : step.access.externalAdapter();
        boolean dynamicChild = adapter != null && types.isObject(step.valueType) && !types.isObject(step.access.readType());
        out.beginBlock((bound != null ? bound + ".forEachArray(" :
                (adapter == null ? "org.sjf4j.node.NodeWalker" : adapter) + ".forEachArray(" + owner + ", ") + "(" + (dynamicChild ? "int " : "") + index + ", " + (dynamicChild ? "Object " : "") + item + ") ->");
        emitSelectionChild(out, names, step, item, root, result,
                filters, descendants, accessVar);
        out.endBlock(");");
    }

    private void emitSelectionChild(JavaWriter out, NameAllocator names, FindPlan.Step step,
                                    String item, String root, String result,
                                    Map<FindPlan.Step, String> filters,
                                    Map<FindPlan.Step, String> descendants,
                                    String accessVar) {
        if (step.kind == FindPlan.Kind.FILTER) {
            out.beginBlock("if (" + filters.get(step) +
                    "(" + root + ", " + item + ", " + accessVar + "))");
        }
        emitStep(out, names, step.next, item, root, result,
                filters, descendants, accessVar);
        if (step.kind == FindPlan.Kind.FILTER) out.endBlock();
    }

    private void emitIndexedSelection(JavaWriter out, NameAllocator names, FindPlan.Step step,
                                      String owner, String root, String result,
                                      Map<FindPlan.Step, String> filters,
                                      Map<FindPlan.Step, String> descendants, String accessVar,
                                      String item, boolean dynamic, String bound) {
        String adapter = dynamic && step.access != null ? step.access.externalAdapter() : null;
        String accessOwner = adapter == null ? "org.sjf4j.node.NodeWalker" : adapter;
        boolean array = step.traversal == FindPlan.Traversal.ARRAY_INDEXED;
        boolean list = step.traversal == FindPlan.Traversal.LIST_INDEXED;
        String size = names.newName("size");
        out.line("int " + size + " = " +
                (bound != null ? bound + ".sizeInArray()" : dynamic ? accessOwner + ".sizeInArray(" + owner + ")"
                        : array ? owner + ".length" : owner + ".size()") + ";");

        if (step.kind == FindPlan.Kind.SLICE) {
            PathSegment.Slice slice = (PathSegment.Slice) step.segment;
            if (slice.step != null && slice.step == 0L) return;
            boolean reverse = slice.step != null && slice.step < 0;
            String iterator = null;
            if (list) {
                iterator = names.newName("iterator");
                out.line("java.util.ListIterator<? extends " + JavaExpressions.boxedType(types, step.valueType) +
                        "> " + iterator + " = " + owner +
                        ".listIterator(" + (reverse ? size : "0") + ");");
            }
            String index = emitSliceLoop(out, names, slice, size);
            if (list) {
                out.beginBlock("while (" + iterator + "." +
                        (reverse ? "previousIndex() > " : "nextIndex() < ") + index + ")");
                out.line(iterator + "." + (reverse ? "previous()" : "next()") + ";");
                out.endBlock();
                out.line(JavaExpressions.boxedType(types, step.valueType) + " " + item + " = " +
                        iterator + "." + (reverse ? "previous()": "next()") + ";");
            } else {
                String expression = bound != null ? bound + ".getInArray(" + index + ")" : dynamic
                        ? accessOwner + ".getInArray(" + owner + ", " + index + ")"
                        : reads.index(step.access, owner, index);
                out.line(JavaExpressions.boxedType(types, step.valueType) + " " + item + " = " + expression + ";");
            }
        } else {
            String index = names.newName("index");
            out.beginBlock("for (int " + index + " = 0; " + index +
                    " < " + size + "; " + index + "++)");
            String expression = bound != null ? bound + ".getInArray(" + index + ")" : dynamic
                    ? accessOwner + ".getInArray(" + owner + ", " + index + ")"
                    : reads.index(step.access, owner, index);
            out.line(JavaExpressions.boxedType(types, step.valueType) + " " + item + " = " + expression + ";");
        }

        emitSelectionChild(out, names, step, item, root, result,
                filters, descendants, accessVar);
        out.endBlock();
    }

    /** Emit a normalized slice loop, leaving the loop body indented. */
    private String emitSliceLoop(JavaWriter out, NameAllocator names,
                                 PathSegment.Slice slice, String size) {
        long step = slice.step == null ? 1L : slice.step;
        String start = names.newName("sliceStart");
        String end = names.newName("sliceEnd");
        String position = names.newName("position");
        String index = names.newName("index");
        boolean reverse = step < 0;

        out.line("long " + start + " = " +
                (slice.start == null ? (reverse ? size + " - 1L" : "0L") : slice.start + "L") + ";");
        out.line("long " + end + " = " +
                (slice.end == null ? (reverse ? "-1L" : size) : slice.end + "L") + ";");
        if (slice.start != null && slice.start < 0) out.line(start + " += " + size + ";");
        if (slice.end != null && slice.end < 0) out.line(end + " += " + size + ";");

        if (reverse) {
            out.line(start + " = Math.min(Math.max(" + start + ", -1L), " + size + " - 1L);");
            out.line(end + " = Math.min(Math.max(" + end + ", -1L), " + size + " - 1L);");
        } else {
            out.line(start + " = Math.min(Math.max(" + start + ", 0L), " + size + ");");
            out.line(end + " = Math.min(Math.max(" + end + ", 0L), " + size + ");");
        }

        out.beginBlock("for (long " + position + " = " + start + "; " + position +
                (reverse ? " > " : " < ") + end + "; " + position + " += " + step + "L)");
        out.line("int " + index + " = (int) " + position + ";");
        return index;
    }

}
