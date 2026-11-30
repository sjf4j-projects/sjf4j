package org.sjf4j.external;

import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalProvider;

public final class TestExternalNodeProvider implements ExternalProvider {
    static final ExternalNode<?, ?> ADAPTER = new ExternalRegistryTest.TestExternalAdapter();

    @Override
    public ExternalNode<?, ?> externalNode() {
        return ADAPTER;
    }
    public static final class StringDocumentProvider implements ExternalProvider {
        @Override
        public ExternalNode<?, ?> externalNode() {
            return ExternalRegistryTest.stringDocumentAdapter();
        }
    }
}
