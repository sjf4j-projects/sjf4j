package org.sjf4j.path;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;


/**
 * Selector-based path access for generated navigators.
 *
 * <p>Generated navigators provide precomputed path segments, avoiding
 * runtime JSONPath parsing and FilterExpr interpretation. Filter access retains
 * present-null versus absent.</p>
 */
public final class PathSupport {
    private PathSupport() {
    }

    /** Reads a filter value, converting only the final selection to ValueRaw. */
    public static Object valueRaw(Object current, Object[] selectors, int start,
                                  NodeWalker.Access access) {
        int end = selectors.length;
        if (start == end) {
            return current == NodeWalker.MISSING ? access.missingValueRaw()
                    : NodeMapper.toValueRaw(current, null, access, NodeConfig.DEFAULT);
        }
        Object owner = value(current, selectors, start, end - 1, access);
        if (owner == null || owner == NodeWalker.MISSING) {
            return access.missingValueRaw();
        }
        Object selector = selectors[end - 1];
        if (selector instanceof String) {
            NodeWalker.tryAccessForValueRawInObject(owner, (String) selector, access, NodeConfig.DEFAULT);
            return access.present ? access.node : NodeWalker.MISSING;
        }
        NodeWalker.tryAccessForGetInArray(owner, (Integer) selector, access);
        return access.present ? NodeMapper.toValueRaw(access.node, null, access, NodeConfig.DEFAULT)
                : access.missingValueRaw();
    }

    /**
     * Reads the range [start, end) of a precompiled path of String member names
     * and Integer indexes. Missing and present-null remain distinct.
     */
    public static Object value(Object current, Object[] selectors, int start, int end,
                               NodeWalker.Access access) {
        Object node = current;
        for (int i = start; i < end; i++) {
            if (node == null) return NodeWalker.MISSING;
            Object selector = selectors[i];
            if (selector instanceof String) {
                NodeWalker.tryAccessForGetInObject(node, (String) selector, access);
            } else {
                NodeWalker.tryAccessForGetInArray(node, (Integer) selector, access);
            }
            if (!access.present) return NodeWalker.MISSING;
            node = access.node;
        }
        return node;
    }
}
