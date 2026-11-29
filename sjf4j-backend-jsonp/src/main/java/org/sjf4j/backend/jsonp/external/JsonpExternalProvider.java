package org.sjf4j.backend.jsonp.external;

import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalProvider;

/** Service provider for JSON-P nodes. */
public final class JsonpExternalProvider implements ExternalProvider {
    @Override
    public ExternalNode<?, ?> externalNode() {
        return new JsonpNode();
    }
}
