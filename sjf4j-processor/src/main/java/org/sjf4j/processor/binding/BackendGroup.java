package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Ordered backend candidates for one format. */
final class BackendGroup {

    private final List<BackendSpec> backends;

    BackendGroup(List<BackendSpec> backends) {
        this.backends = Collections.unmodifiableList(new ArrayList<BackendSpec>(backends));
    }

    List<BackendSpec> backends() {
        return backends;
    }

    BackendSpec find(Backend backend) {
        for (BackendSpec spec : backends) {
            if (spec.backend() == backend) return spec;
        }
        return null;
    }
}
