package org.sjf4j.processor.schema;

import org.sjf4j.JsonType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Groups existing compiled checks by the single parser operation that can
 * consume their instance. Decide any materialization before entering a container.
 */
final class InputSchemaPlan {
    final SchemaCheck check;
    SchemaCheck.TypeCheck type;
    SchemaCheck.LiteralCheck literal;
    SchemaCheck.StringCheck string;
    SchemaCheck.NumberCheck number;
    SchemaCheck.ObjectCheck object;
    SchemaCheck.ArrayCheck array;
    Map<String, InputSchemaPlan> properties;
    List<InputSchemaPlan> prefix;
    InputSchemaPlan items;
    InputSchemaPlan additional;
    InputSchemaPlan pattern;
    boolean materialize;
    String obstacle;

    InputSchemaPlan(SchemaCheck check, String uri) {
        this.check = check;
        collect(check, uri);
        if (materialize || literal != null) return;
        if (object != null) {
            properties = new LinkedHashMap<>();
            for (SchemaCheck.PropertyCheck property : object.properties) {
                String name = property.name.replace("~", "~0").replace("/", "~1");
                properties.put(property.name, child(property.check, uri, "properties/" + name));
            }
            additional = child(object.additionalPropertiesCheck, uri, "additionalProperties");
            if (!object.patternProperties.isEmpty()) {
                pattern = child(object.patternProperties.get(0).check, uri, "patternProperties");
            }
        }
        if (array != null) {
            prefix = new ArrayList<>();
            for (SchemaCheck item : array.prefixItems) {
                prefix.add(child(item, uri, "prefixItems/" + prefix.size()));
            }
            items = child(array.items, uri, "items");
        }
    }

    private InputSchemaPlan child(SchemaCheck check, String uri, String keyword) {
        if (check == null) return null;
        InputSchemaPlan child = new InputSchemaPlan(check, SchemaCompiler.keywordUri(uri, keyword));
        // A child boundary never forces the parent to buffer its siblings.
        if (obstacle == null) obstacle = child.obstacle;
        return child;
    }

    private void collect(SchemaCheck part, String uri) {
        if (materialize) return;
        switch (part.kind) {
            case PASS:
            case REJECT:
                if (part != check) buffer(part.diagnostic, uri, "combined assertions");
                return;
            case ALL:
                for (SchemaCheck sibling : ((SchemaCheck.AllCheck) part).checks) collect(sibling, uri);
                return;
            case TYPE:
                if (type != null) buffer(part.diagnostic, uri, "type");
                type = (SchemaCheck.TypeCheck) part;
                return;
            case LITERAL:
                literal = (SchemaCheck.LiteralCheck) part;
                for (Object candidate : literal.values) {
                    if (!JsonType.of(candidate).isValue()) buffer(part.diagnostic, uri, "literal");
                }
                return;
            case SHAPE_GUARD:
                SchemaCheck assertion = ((SchemaCheck.ShapeGuard) part).child;
                switch (assertion.kind) {
                    case STRING:
                        if (string != null) buffer(null, uri, "combined string checks");
                        string = (SchemaCheck.StringCheck) assertion;
                        return;
                    case NUMBER:
                        if (number != null) buffer(null, uri, "combined number checks");
                        number = (SchemaCheck.NumberCheck) assertion;
                        return;
                    case ARRAY:
                        if (array != null) buffer(null, uri, "combined array checks");
                        array = (SchemaCheck.ArrayCheck) assertion;
                        if (array.uniqueItems) buffer(array.uniqueItemsDiagnostic, uri, "uniqueItems");
                        if (array.contains != null) buffer(null, uri, "contains");
                        return;
                    case OBJECT:
                        if (object != null) buffer(null, uri, "combined object checks");
                        object = (SchemaCheck.ObjectCheck) assertion;
                        if (!object.dependentSchemas.isEmpty()) buffer(null, uri, "dependentSchemas");
                        // A named schema and a pattern, or several patterns, may
                        // select the same member. Never consume it twice.
                        if (object.patternProperties.size() > 1 ||
                                (!object.patternProperties.isEmpty() && !object.properties.isEmpty())) {
                            buffer(null, uri, "patternProperties");
                        }
                        return;
                    default:
                        throw new IllegalStateException("Unexpected schema shape: " + assertion.kind);
                }
            default:
                buffer(part.diagnostic, uri, part.kind == SchemaCheck.Kind.IF_THEN_ELSE ? "if" : part.kind.name());
        }
    }

    private void buffer(SchemaCheck.Diagnostic diagnostic, String uri, String keyword) {
        materialize = true;
        if (obstacle == null) {
            obstacle = diagnostic == null ? keyword + " at " + uri
                    : diagnostic.keyword + " at " + diagnostic.resourceUri + "#" + diagnostic.keywordPointer;
        }
    }
}
