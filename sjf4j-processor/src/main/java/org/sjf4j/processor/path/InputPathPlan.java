package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.element.ExecutableElement;

/** Compile-time plan for a serialized-input Get or Find path. */
final class InputPathPlan {
    final ExecutableElement method;
    final PathSegment[] segments;
    final BackendDescriptor backend;
    final TypePlan value;
    final boolean find;

    InputPathPlan(ExecutableElement method, PathSegment[] segments,
                  BackendDescriptor backend, TypePlan value, boolean find) {
        this.method = method;
        this.segments = segments;
        this.backend = backend;
        this.value = value;
        this.find = find;
    }
}
