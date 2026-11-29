package org.sjf4j.backend.gson.external;

import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalProvider;

/** Service provider for Gson nodes. */
public final class GsonExternalProvider implements ExternalProvider {
    @Override
    public ExternalNode<?, ?> externalNode() {
        return new GsonNode();
    }
}
