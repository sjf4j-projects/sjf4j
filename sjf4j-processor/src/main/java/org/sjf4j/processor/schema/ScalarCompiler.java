package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;
import org.sjf4j.Nodes;
import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static org.sjf4j.processor.schema.SchemaCompiler.diagnostic;

/** Lowers already-planned scalar assertions to representation-specialized checks. */
final class ScalarCompiler {
    private final Consumer<String> unsupported;

    ScalarCompiler(Consumer<String> unsupported) {
        this.unsupported = unsupported;
    }

    /**
     * The planner owns keyword activation, parsing and constraint normalization.
     * Keep type/literal checks before grouped string and numeric checks so the
     * emitter retains its existing shape guards and static fast paths.
     */
    List<SchemaCheck> compile(SchemaPlan plan, SchemaValue value) {
        String uri = plan.schemaUri().toString();
        List<SchemaCheck> checks = new ArrayList<>();
        Evaluator.StringEvaluator length = null;
        Evaluator.PatternEvaluator pattern = null;
        Evaluator.FormatEvaluator format = null;
        Evaluator.NumberEvaluator number = null;
        Evaluator.MultipleOfEvaluator multiple = null;

        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.TypeEvaluator) {
                String[] types = ((Evaluator.TypeEvaluator) evaluator).types();
                if (types.length == 0) {
                    unsupported.accept("empty type at " + SchemaCompiler.keywordUri(uri, "type"));
                    return null;
                }
                checks.add(new SchemaCheck.TypeCheck(Arrays.asList(types), diagnostic(uri, "type")));
            } else if (evaluator instanceof Evaluator.ConstEvaluator) {
                Object constant = ((Evaluator.ConstEvaluator) evaluator).constValue();
                SchemaCheck literal = literal(Collections.singletonList(constant), value, uri, "const");
                if (literal == null) return null;
                checks.add(literal);
            } else if (evaluator instanceof Evaluator.EnumEvaluator) {
                Object[] values = ((Evaluator.EnumEvaluator) evaluator).enumValues();
                if (values.length == 0) {
                    return Collections.singletonList(new SchemaCheck.Reject(diagnostic(uri, "enum")));
                }
                SchemaCheck literal = literal(Arrays.asList(values), value, uri, "enum");
                if (literal == null) return null;
                checks.add(literal);
            } else if (evaluator instanceof Evaluator.StringEvaluator) {
                length = (Evaluator.StringEvaluator) evaluator;
            } else if (evaluator instanceof Evaluator.PatternEvaluator) {
                pattern = (Evaluator.PatternEvaluator) evaluator;
            } else if (evaluator instanceof Evaluator.FormatEvaluator) {
                format = (Evaluator.FormatEvaluator) evaluator;
                // Mandatory format assertions remain outside the current direct
                // emitter contract. Never treat them as strictFormat-only.
                if (format.assertion()) {
                    unsupported.accept("format-assertion at " + uri + " requires runtime evaluation");
                    return null;
                }
            } else if (evaluator instanceof Evaluator.NumberEvaluator) {
                number = (Evaluator.NumberEvaluator) evaluator;
            } else if (evaluator instanceof Evaluator.MultipleOfEvaluator) {
                multiple = (Evaluator.MultipleOfEvaluator) evaluator;
            }
        }

        if (length != null || pattern != null || format != null) {
            Integer min = length == null || length.minLength() < 0 ? null : length.minLength();
            Integer max = length == null || length.maxLength() < 0 ? null : length.maxLength();
            SchemaCheck child = new SchemaCheck.StringCheck(min, max, null,
                    format == null ? null : format.format(),
                    pattern == null ? null : pattern.pattern(),
                    diagnostic(uri, "type"),
                    min == null ? null : diagnostic(uri, "minLength"),
                    max == null ? null : diagnostic(uri, "maxLength"), null,
                    format == null ? null : diagnostic(uri, "format"),
                    pattern == null ? null : diagnostic(uri, "pattern"));
            checks.add(new SchemaCheck.ShapeGuard("STRING",
                    conditionalValue(value, SchemaValue.Shape.STRING), child));
        }

        if (number != null || multiple != null) {
            List<SchemaCheck.NumericBound> bounds = new ArrayList<>();
            if (number != null) {
                addBound(bounds, uri, "minimum", number.minimum());
                addBound(bounds, uri, "maximum", number.maximum());
                addBound(bounds, uri, "exclusiveMinimum", number.exclusiveMinimum());
                addBound(bounds, uri, "exclusiveMaximum", number.exclusiveMaximum());
            }
            SchemaCheck child = new SchemaCheck.NumberCheck(false, bounds,
                    multiple == null ? null : multiple.multipleOf(), diagnostic(uri, "type"),
                    multiple == null ? null : diagnostic(uri, "multipleOf"));
            checks.add(new SchemaCheck.ShapeGuard("NUMBER",
                    conditionalValue(value, SchemaValue.Shape.NUMBER), child));
        }
        return checks;
    }

    private static SchemaValue conditionalValue(SchemaValue value, SchemaValue.Shape shape) {
        return value.externalAdapter != null || value.shape == shape ? value : SchemaValue.dynamic();
    }

    private static void addBound(List<SchemaCheck.NumericBound> bounds, String uri,
                                 String keyword, Number limit) {
        if (limit != null) bounds.add(new SchemaCheck.NumericBound(keyword, limit, diagnostic(uri, keyword)));
    }

    private SchemaCheck literal(List<Object> literals, SchemaValue value, String uri, String keyword) {
        List<Object> values = new ArrayList<>(literals.size());
        for (Object item : literals) {
            JsonType type = JsonType.of(item);
            if (type == JsonType.STRING) values.add(Nodes.toString(item));
            else if (type == JsonType.NUMBER || type == JsonType.INTEGER) values.add(Nodes.toNumber(item));
            else if (type == JsonType.BOOLEAN) values.add(Nodes.toBoolean(item));
            else if (type == JsonType.NULL) values.add(null);
            else if (type == JsonType.OBJECT || type == JsonType.ARRAY) {
                // Local external adapters do not implement structural equality.
                if (value.externalAdapter != null) {
                    unsupported.accept("container const/enum on a local ExternalNode at " + uri
                            + " requires runtime JSON equality");
                    return null;
                }
                values.add(item);
            } else {
                unsupported.accept("unsupported literal representation at "
                        + SchemaCompiler.keywordUri(uri, keyword));
                return null;
            }
        }
        return new SchemaCheck.LiteralCheck(values, diagnostic(uri, keyword));
    }

}
