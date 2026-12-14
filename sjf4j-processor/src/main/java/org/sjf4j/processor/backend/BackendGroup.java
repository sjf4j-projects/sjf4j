package org.sjf4j.processor.backend;

import org.sjf4j.annotation.Backend;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Ordered backend candidates for one format. */
final class BackendGroup {

    private final List<BackendDescriptor> backends;

    BackendGroup(List<BackendDescriptor> backends) {
        this.backends = Collections.unmodifiableList(new ArrayList<BackendDescriptor>(backends));
    }

    List<BackendDescriptor> backends() {
        return backends;
    }

    BackendDescriptor find(Backend backend) {
        for (BackendDescriptor descriptor : backends) {
            if (descriptor.backend() == backend) return descriptor;
        }
        return null;
    }
}
