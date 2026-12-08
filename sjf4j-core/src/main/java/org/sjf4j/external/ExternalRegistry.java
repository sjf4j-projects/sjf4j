package org.sjf4j.external;

import org.sjf4j.NodeKind;
import org.sjf4j.exception.NodeException;
import org.sjf4j.util.Optionals;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * Setup-time registry for ServiceLoader-discovered external representation adapters.
 * Each runtime node type may match at most one registered adapter.
 */
public final class ExternalRegistry {

    private ExternalRegistry() {}

    private static final Map<Class<?>, ExternalNode<?, ?>> EXTERNAL_NODES =
            discover(ServiceLoader.load(ExternalProvider.class, ExternalProvider.class.getClassLoader()));

    static Map<Class<?>, ExternalNode<?, ?>> discover(Iterable<ExternalProvider> providers) {
        Map<Class<?>, ExternalNode<?, ?>> nodes = new LinkedHashMap<>();
        for (ExternalProvider provider : providers) {
            ExternalNode<?, ?> externalNode = provider.externalNode();
            if (externalNode == null) continue;

            Class<?> nodeType = externalNode.nodeType();
            if (nodeType == null) {
                throw new NodeException("external node type must not be null");
            }
            if (externalNode.childType() == null) {
                throw new NodeException("external child type must not be null");
            }
            if (nodeType == Object.class || NodeKind.plainOf(nodeType) != NodeKind.UNKNOWN
                    || Optionals.kindOf(nodeType) != null) {
                throw new NodeException("external node type must not be a native OBNT type: '" + nodeType.getName() + "'");
            }
            for (Class<?> root : nodes.keySet()) {
                if (root.isAssignableFrom(nodeType) || nodeType.isAssignableFrom(root)) {
                    throw new NodeException("overlapping ExternalNode root types '" + root.getName() +
                            "' and '" + nodeType.getName() + "'");
                }
            }
            nodes.put(nodeType, externalNode);
        }
        return nodes;
    }

    /**
     * Returns the unique discovered adapter that accepts {@code nodeType}, or
     * {@code null} when no adapter is available. Multiple matches are rejected.
     */
    public static ExternalNode<?, ?> resolve(Class<?> nodeType) {
        return resolve(EXTERNAL_NODES, nodeType);
    }

    static ExternalNode<?, ?> resolve(Map<Class<?>, ExternalNode<?, ?>> nodes, Class<?> nodeType) {
        ExternalNode<?, ?> resolved = null;
        for (Map.Entry<Class<?>, ExternalNode<?, ?>> entry : nodes.entrySet()) {
            if (!entry.getKey().isAssignableFrom(nodeType)) continue;
            if (resolved != null) {
                throw new NodeException("ambiguous ExternalNode roots for '" + nodeType.getName() +
                        "': '" + resolved.nodeType().getName() + "' and '" + entry.getKey().getName() + "'");
            }
            resolved = entry.getValue();
        }
        return resolved;
    }
}
