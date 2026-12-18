package org.sjf4j.processor.schema;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Verify progress of all reachable compiled reference edges before choosing an execution strategy. */
final class SchemaCheckGraph {
    private final Map<SchemaCheck, Boolean> visited = new IdentityHashMap<>();
    private final List<SchemaCheck> descendants = new ArrayList<>();

    static void requireProgress(SchemaCheck root) {
        SchemaCheckGraph graph = new SchemaCheckGraph();
        graph.visit(root, null);
        for (int i = 0; i < graph.descendants.size(); i++) graph.visit(graph.descendants.get(i), null);
    }

    private void visit(SchemaCheck check, String referenceUri) {
        if (check == null) return;
        Boolean completed = visited.get(check);
        if (completed != null) {
            if (!completed) throw new IllegalArgumentException("Recursive reference without instance descent at " + referenceUri);
            return;
        }
        visited.put(check, false);
        switch (check.kind) {
            case REFERENCE:
                SchemaCheck.ReferenceCheck ref = (SchemaCheck.ReferenceCheck) check;
                visit(ref.target, ref.uri);
                break;
            case ALL: case ALL_OF: case ANY_OF: case NOT: case GENERIC_ONE_OF:
                for (SchemaCheck child : SchemaCheck.logicalChildren(check)) visit(child, referenceUri);
                break;
            case IF_THEN_ELSE:
                SchemaCheck.ConditionalCheck condition = (SchemaCheck.ConditionalCheck) check;
                visit(condition.condition, referenceUri);
                visit(condition.thenCheck, referenceUri);
                visit(condition.elseCheck, referenceUri);
                break;
            case SHAPE_GUARD:
                visit(((SchemaCheck.ShapeGuard) check).child, referenceUri);
                break;
            case OBJECT:
                SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) check;
                for (SchemaCheck.DependentSchema dep : object.dependentSchemas) visit(dep.check, referenceUri);
                for (SchemaCheck.PropertyCheck property : object.properties) descendants.add(property.check);
                for (SchemaCheck.PatternProperty pattern : object.patternProperties) descendants.add(pattern.check);
                descendants.add(object.additionalPropertiesCheck);
                descendants.add(object.propertyNamesCheck);
                break;
            case ARRAY:
                SchemaCheck.ArrayCheck array = (SchemaCheck.ArrayCheck) check;
                descendants.addAll(array.prefixItems);
                descendants.add(array.items);
                descendants.add(array.contains);
                break;
            case ONE_OF:
                SchemaCheck.OneOfCheck one = (SchemaCheck.OneOfCheck) check;
                visit(one.generic, referenceUri);
                for (SchemaCheck.OneOfCheck.Subtype subtype : one.subtypes) visit(subtype.check, referenceUri);
                break;
            case ENCODED:
                visit(((SchemaCheck.Encoded) check).child, referenceUri);
                break;
            case UNWRAPPED:
                visit(((SchemaCheck.Unwrapped) check).child, referenceUri);
                break;
            default:
                break;
        }
        visited.put(check, true);
    }
}
