package org.sjf4j.processor.path;

import org.sjf4j.processor.access.ResolvedStep;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.creator.CreatorPlan;

import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Fully resolved Get/Put path plans, independent of Java source emission. */
abstract class PathPlan {

    private PathPlan() {
    }

    static final class Get extends PathPlan {
        final NavigatorPlan.Get plan;
        final List<Step> steps;

        final TypeMirror resultType;
        final boolean needsReadAccess;

        Get(NavigatorPlan.Get plan, List<Step> steps, TypeMirror resultType) {
            this.resultType = resultType;
            this.plan = plan;
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
            this.needsReadAccess = hasDynamicSteps(steps);
        }
    }

    static final class Put extends PathPlan {
        final NavigatorPlan.Put plan;
        final List<Step> steps;
        final Step target;
        final boolean needsReadAccess;
        final boolean needsEnsureAccess;

        Put(NavigatorPlan.Put plan, List<Step> steps, Step target) {
            this.plan = plan;
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
            this.target = target;
            boolean dynamic = hasDynamicSteps(steps);
            this.needsReadAccess = !plan.ensure && dynamic;
            this.needsEnsureAccess = plan.ensure && dynamic;
        }
    }

    private static boolean hasDynamicSteps(List<Step> steps) {
        for (Step step : steps) {
            if (step.resolved.access().kind() == NodeAccess.Kind.DYNAMIC) return true;
        }
        return false;
    }

    /** A resolved access plus Navigator-specific parameter and Ensure semantics. */
    static final class Step {
        final ResolvedStep resolved;
        final VariableElement parameter;
        final TypeMirror resultType;
        final TypeMirror oldType;
        final CreatorPlan creation;
        final TypeMirror creationType;
        final String creationAdapter;
        final boolean objectCreation;

        Step(ResolvedStep resolved, VariableElement parameter, TypeMirror resultType,
             TypeMirror oldType, CreatorPlan creation, TypeMirror creationType,
             String creationAdapter, boolean objectCreation) {
            this.creationType = creationType;
            this.creationAdapter = creationAdapter;
            this.objectCreation = objectCreation;
            this.resolved = resolved;
            this.parameter = parameter;
            this.resultType = resultType;
            this.oldType = oldType;
            this.creation = creation;
        }

        Step withCreation(CreatorPlan creation, TypeMirror creationType,
                          String creationAdapter, boolean objectCreation) {
            return new Step(resolved, parameter, resultType, oldType, creation, creationType,
                    creationAdapter, objectCreation);
        }
    }

}
