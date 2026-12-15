package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import java.util.Map;

/** Compile-time plan for a serialized-input Get or Find path. */
final class InputPathPlan {
    final ExecutableElement method;
    final PathSegment[] segments;
    final BackendDescriptor backend;
    final TypePlan value;
    final boolean find;
    final int fallbackIndex;
    final boolean allowFallback;
    final FindPlan nodeSuffix;
    final Map<String, VariableElement> pathParameters;

    InputPathPlan(ExecutableElement method, PathSegment[] segments,
                  BackendDescriptor backend, TypePlan value, boolean find,
                  Map<String, VariableElement> pathParameters, int fallbackIndex, FindPlan nodeSuffix, boolean allowFallback) {
        this.method = method;
        this.segments = segments;
        this.backend = backend;
        this.value = value;
        this.find = find;
        this.fallbackIndex = fallbackIndex;
        this.nodeSuffix = nodeSuffix;
        this.allowFallback = allowFallback;
        this.pathParameters = pathParameters;
    }
}
