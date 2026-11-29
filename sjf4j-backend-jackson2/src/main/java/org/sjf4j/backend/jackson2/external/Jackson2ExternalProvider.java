package org.sjf4j.backend.jackson2.external;

import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalProvider;

/** Service provider for Jackson 2 nodes. */
public final class Jackson2ExternalProvider implements ExternalProvider {
    @Override
    public ExternalNode<?, ?> externalNode() {
        return new Jackson2Node();
    }
}
