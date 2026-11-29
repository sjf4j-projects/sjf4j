package org.sjf4j.backend.jackson3.external;

import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalProvider;

/** Service provider for Jackson 3 nodes. */
public final class Jackson3ExternalProvider implements ExternalProvider {
    @Override
    public ExternalNode<?, ?> externalNode() {
        return new Jackson3Node();
    }
}
