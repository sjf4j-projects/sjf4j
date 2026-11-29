package org.sjf4j.external;

import org.sjf4j.NodeKind;
import org.sjf4j.exception.NodeException;

import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Setup-time registry for ServiceLoader-discovered external representation adapters.
 */
public final class ExternalRegistry {

    private ExternalRegistry() {}

    private static final Map<Class<?>, ExternalNode<?, ?>> EXTERNAL_NODES = new ConcurrentHashMap<>();

    static {
        ClassLoader loader = ExternalProvider.class.getClassLoader();
        for (ExternalProvider provider : ServiceLoader.load(ExternalProvider.class, loader)) {
            ExternalNode<?, ?> externalNode = provider.externalNode();
            if (externalNode == null) continue;

            Class<?> nodeType = externalNode.nodeType();
            if (externalNode.childType() == null) {
                throw new NodeException("external child type must not be null");
            }
            if (nodeType == null) {
                throw new NodeException("external node type must not be null");
            }
            if (nodeType == Object.class || NodeKind.plainOf(nodeType) != NodeKind.UNKNOWN) {
                throw new NodeException("external node type must not be a native OBNT type: '" + nodeType.getName() + "'");
            }
            if (EXTERNAL_NODES.put(nodeType, externalNode) != null) {
                throw new NodeException("external node already registered for type '" + nodeType.getName() + "'");
            }
        }
    }

    /**
     * Returns the adapter with the most-specific discovered root type that accepts
     * {@code nodeType}, or {@code null} when no adapter is available.
     */
    public static ExternalNode<?, ?> resolve(Class<?> nodeType) {
        Class<?> resolvedType = null;
        ExternalNode<?, ?> resolved = null;
        for (Map.Entry<Class<?>, ExternalNode<?, ?>> entry : EXTERNAL_NODES.entrySet()) {
            Class<?> candidateType = entry.getKey();
            if (!candidateType.isAssignableFrom(nodeType)) {
                continue;
            }
            if (resolvedType == null || resolvedType.isAssignableFrom(candidateType)) {
                resolvedType = candidateType;
                resolved = entry.getValue();
            }
        }
        return resolved;
    }


}
