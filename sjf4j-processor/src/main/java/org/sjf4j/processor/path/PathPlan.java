package org.sjf4j.processor.path;

import org.sjf4j.processor.access.ResolvedStep;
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

        final TypeMirror unwrapResult;

        Get(NavigatorPlan.Get plan, List<Step> steps, TypeMirror unwrapResult) {
            this.unwrapResult = unwrapResult;
            this.plan = plan;
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        }
    }

    static final class Put extends PathPlan {
        final NavigatorPlan.Put plan;
        final List<Step> steps;
        final Step target;

        Put(NavigatorPlan.Put plan, List<Step> steps, Step target) {
            this.plan = plan;
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
            this.target = target;
        }
    }

    /** A resolved access plus Navigator-specific parameter and Ensure semantics. */
    static final class Step {
        final ResolvedStep resolved;
        final VariableElement parameter;
        final TypeMirror resultType;
        final TypeMirror oldType;
        final CreatorPlan creation;
        final TypeMirror creationType;

        Step(ResolvedStep resolved, VariableElement parameter, TypeMirror resultType,
             TypeMirror oldType, CreatorPlan creation) {
            this(resolved, parameter, resultType, oldType, creation, null);
        }

        private Step(ResolvedStep resolved, VariableElement parameter, TypeMirror resultType,
                     TypeMirror oldType, CreatorPlan creation, TypeMirror creationType) {
            this.creationType = creationType;
            this.resolved = resolved;
            this.parameter = parameter;
            this.resultType = resultType;
            this.oldType = oldType;
            this.creation = creation;
        }

        Step withCreation(CreatorPlan creation, TypeMirror creationType) {
            return new Step(resolved, parameter, resultType, oldType, creation, creationType);
        }
    }

}
