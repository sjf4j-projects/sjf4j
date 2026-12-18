package org.sjf4j.processor.schema;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Compile-time contradiction proofs on conjunctive, same-instance object assertions. */
final class ObjectBranchPruning {
    private final Set<String> required = new HashSet<>();
    private final Set<String> forbidden = new HashSet<>();
    private final List<List<String>> closedScopes = new ArrayList<>();
    private boolean objectOnly;

    private ObjectBranchPruning(SchemaCheck check) {
        collect(check);
    }

    static SchemaCheck prune(SchemaCheck siblings, SchemaCheck choice) {
        List<SchemaCheck> branches;
        if (choice.kind == SchemaCheck.Kind.ANY_OF) {
            branches = ((SchemaCheck.ApplicatorCheck) choice).branches;
        } else if (choice.kind == SchemaCheck.Kind.GENERIC_ONE_OF) {
            branches = ((SchemaCheck.GenericOneOfCheck) choice).branches;
        } else return choice;

        ObjectBranchPruning common = new ObjectBranchPruning(siblings);
        if (choice.kind == SchemaCheck.Kind.ANY_OF && common.required.isEmpty()
                && common.forbidden.isEmpty() && common.closedScopes.isEmpty()) return choice;
        List<SchemaCheck> possible = new ArrayList<>(branches.size());
        List<ObjectBranchPruning> facts = new ArrayList<>(branches.size());
        boolean pruned = false;
        for (SchemaCheck branch : branches) {
            ObjectBranchPruning candidate = new ObjectBranchPruning(branch);
            // Object keywords alone are vacuously true on non-objects.
            if (common.conflicts(candidate, false)) {
                pruned = true;
            } else if (branch.kind != SchemaCheck.Kind.REJECT) {
                possible.add(branch);
                facts.add(candidate);
            }
        }
        if (possible.isEmpty()) return choice;
        // The same proof applies to exactly-one: a contradictory branch
        // cannot contribute a successful match. Never deduplicate survivors.
        if (pruned && possible.size() == 1) return possible.get(0);
        if (choice.kind == SchemaCheck.Kind.GENERIC_ONE_OF && facts.size() > 1) {
            boolean disjoint = true;
            for (int i = 0; disjoint && i < facts.size(); i++) {
                for (int j = 0; j < i; j++) {
                    if (!facts.get(i).conflicts(facts.get(j), common.objectOnly)) {
                        disjoint = false;
                        break;
                    }
                }
            }
            // Mutually exclusive candidates need no successful-match counter:
            // the first success proves exactly one. Keep the original location.
            if (disjoint) return new SchemaCheck.ApplicatorCheck(SchemaCheck.Kind.ANY_OF,
                    choice.diagnostic, possible);
        }
        if (!pruned) return choice;
        return choice.kind == SchemaCheck.Kind.ANY_OF
                ? new SchemaCheck.ApplicatorCheck(choice.kind, choice.diagnostic, possible)
                : new SchemaCheck.GenericOneOfCheck(choice.diagnostic, possible);
    }

    private boolean conflicts(ObjectBranchPruning other, boolean knownObject) {
        return (knownObject || objectOnly || other.objectOnly)
                && (excludes(other.required) || other.excludes(required));
    }

    private boolean excludes(Set<String> names) {
        for (String name : names) {
            if (forbidden.contains(name)) return true;
            for (List<String> allowed : closedScopes) {
                if (!allowed.contains(name)) return true;
            }
        }
        return false;
    }

    private void collect(SchemaCheck check) {
        switch (check.kind) {
            case TYPE:
                List<String> types = ((SchemaCheck.TypeCheck) check).types;
                objectOnly |= types.size() == 1 && types.contains("object");
                break;
            case ALL:
                for (SchemaCheck child : ((SchemaCheck.AllCheck) check).checks) collect(child);
                break;
            case ALL_OF:
                for (SchemaCheck child : ((SchemaCheck.ApplicatorCheck) check).branches) collect(child);
                break;
            case SHAPE_GUARD:
                SchemaCheck.ShapeGuard guard = (SchemaCheck.ShapeGuard) check;
                if (guard.child.kind != SchemaCheck.Kind.OBJECT || guard.value.externalAdapter != null) break;
                SchemaCheck.ObjectCheck object = (SchemaCheck.ObjectCheck) guard.child;
                if (!object.dynamic) break;
                for (SchemaCheck.Required member : object.required) required.add(member.name);
                for (SchemaCheck.PropertyCheck property : object.properties) {
                    if (property.staticAccess == null && property.check.kind == SchemaCheck.Kind.REJECT)
                        forbidden.add(property.name);
                }
                // A pattern can cover an otherwise unmatched name. Keep
                // each pattern-free additionalProperties scope independent.
                if (object.additionalPropertiesFalse && object.patternProperties.isEmpty())
                    closedScopes.add(object.allowedNames);
                break;
            default:
                // Conditional, recursive and other unproved assertions do not
                // contribute facts. Never descend into a member's value.
                break;
        }
    }
}
