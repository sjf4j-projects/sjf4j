package org.sjf4j.processor.schema;

import org.sjf4j.schema.Evaluator;
import org.sjf4j.schema.SchemaPlan;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Compilation-only projection of allOf coverage into the local unevaluated*
 * check. Branch assertions remain in place: their coverage is usable only on
 * the allOf success path, when each branch has succeeded.
 *
 * <p>DYNAMIC means that the current proof cannot establish exact coverage.
 * No evaluated-location state is added to the generated or runtime validator.
 */
final class StaticAllOfCoverage {
    enum Kind { NONE, STATIC, ALL, DYNAMIC }

    final boolean object;
    final Kind kind;
    final Set<String> names;
    final Set<String> patterns;
    final int prefixLength;

    private StaticAllOfCoverage(boolean object, Kind kind, Set<String> names,
                                Set<String> patterns, int prefixLength) {
        this.object = object;
        this.kind = kind;
        this.names = names;
        this.patterns = patterns;
        this.prefixLength = prefixLength;
    }

    /** Null means there is no applicable allOf projection. */
    static StaticAllOfCoverage project(SchemaPlan plan) {
        Evaluator.UnevaluatedEvaluator unevaluated = null;
        Evaluator.AllOfEvaluator all = null;
        Evaluator.PropertiesEvaluator properties = null;
        Evaluator.ItemsEvaluator items = null;
        for (Evaluator evaluator : plan.evaluators()) {
            if (evaluator instanceof Evaluator.UnevaluatedEvaluator)
                unevaluated = (Evaluator.UnevaluatedEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.AllOfEvaluator)
                all = (Evaluator.AllOfEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.PropertiesEvaluator)
                properties = (Evaluator.PropertiesEvaluator) evaluator;
            else if (evaluator instanceof Evaluator.ItemsEvaluator)
                items = (Evaluator.ItemsEvaluator) evaluator;
        }
        if (unevaluated == null || all == null) return null;
        boolean object = unevaluated.unevaluatedPropertiesPlan() != null;
        boolean array = unevaluated.unevaluatedItemsPlan() != null;
        if (object == array) return null;
        // Never change the applicability of local additionalProperties/items.
        if (object && properties != null && properties.additionalPropertiesPlan() != null) return null;
        if (array && items != null && items.itemsPlan() != null) return null;

        Set<String> names = new LinkedHashSet<>();
        Set<String> patterns = new LinkedHashSet<>();
        int prefixLength = 0;
        boolean allCovered = false;
        for (SchemaPlan branch : all.plans()) {
            // Boolean schemas have no evaluated locations. A false branch
            // still rejects through its original assertion.
            for (Evaluator evaluator : branch.evaluators()) {
                if (evaluator instanceof Evaluator.PropertiesEvaluator) {
                    if (!object) continue;
                    Evaluator.PropertiesEvaluator props = (Evaluator.PropertiesEvaluator) evaluator;
                    names.addAll(props.properties().keySet());
                    patterns.addAll(props.patternProperties().keySet());
                    // On success, every unmatched property was also evaluated,
                    // regardless of the additional schema's assertion.
                    allCovered |= props.additionalPropertiesPlan() != null;
                } else if (evaluator instanceof Evaluator.ItemsEvaluator) {
                    if (object) continue;
                    Evaluator.ItemsEvaluator elements = (Evaluator.ItemsEvaluator) evaluator;
                    prefixLength = Math.max(prefixLength, elements.prefixItemsPlans().length);
                    allCovered |= elements.itemsPlan() != null;
                } else if (!(evaluator instanceof Evaluator.TypeEvaluator
                        || evaluator instanceof Evaluator.ConstEvaluator
                        || evaluator instanceof Evaluator.EnumEvaluator
                        || evaluator instanceof Evaluator.NumberEvaluator
                        || evaluator instanceof Evaluator.MultipleOfEvaluator
                        || evaluator instanceof Evaluator.StringEvaluator
                        || evaluator instanceof Evaluator.PatternEvaluator
                        || evaluator instanceof Evaluator.FormatEvaluator
                        || evaluator instanceof Evaluator.ContentEvaluator
                        || evaluator instanceof Evaluator.ObjectEvaluator
                        || evaluator instanceof Evaluator.RequiredEvaluator
                        || evaluator instanceof Evaluator.PropertyNamesEvaluator
                        || evaluator instanceof Evaluator.ArrayEvaluator
                        || evaluator instanceof Evaluator.NotEvaluator)) {
                    // In-place applicators, references, dependencies and nested
                    // unevaluated checks are deliberately not proved here.
                    return new StaticAllOfCoverage(object, Kind.DYNAMIC,
                            Collections.emptySet(), Collections.emptySet(), 0);
                }
            }
        }
        Kind kind = allCovered ? Kind.ALL
                : names.isEmpty() && patterns.isEmpty() && prefixLength == 0 ? Kind.NONE : Kind.STATIC;
        return new StaticAllOfCoverage(object, kind, names, patterns, prefixLength);
    }
}
