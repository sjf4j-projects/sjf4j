package org.sjf4j.patch;


import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
import org.sjf4j.JsonType;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.path.PathSegment;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.PatchException;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.util.Asserts;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


/**
 * Registry for patch operation handlers.
 *
 * <p>Handlers are registered at startup for RFC 6902 ops and
 * SJF4J-specific extensions. Registration replaces a handler with the same
 * name globally, for both root and non-root paths. All handlers return the
 * resulting root document, including when the root is replaced or removed.
 */
public class OperationRegistry {

    /**
     * Patch operation handler. A handler receives a validated non-null operation
     * and path; the target may be null for root paths. Return the resulting root
     * (the original target after an in-place mutation, or a replacement including
     * null). Callers must use this return value.
     */
    @FunctionalInterface
    public interface OperationHandler {
        Object apply(Object target, PatchOperation operation);
    }

    private static final Map<String, OperationHandler> OPERATION_CACHE = new ConcurrentHashMap<>();

    /**
     * Registers handler for operation name.
     */
    public static void register(String opName, OperationHandler opHandler) {
        Asserts.notNull(opName, "opName");
        Asserts.notNull(opHandler, "opHandler");
        OPERATION_CACHE.put(opName, opHandler);
    }

    /**
     * Returns true when operation handler is registered.
     */
    public static boolean exists(String op) {
        return OPERATION_CACHE.containsKey(op);
    }

    /**
     * Returns handler for operation name, or null.
     */
    public static OperationHandler get(String op) {
        return OPERATION_CACHE.get(op);
    }

    /**
     * Applies an operation and returns the possibly replaced root document.
     * A handler failure is wrapped with the operation and its target pointer;
     * the original failure is preserved as the cause.
     */
    public static Object apply(Object target, PatchOperation operation) {
        if (operation == null) throw new PatchException("patch operation is null");
        OperationHandler handler = operation.validatedHandler();
        JsonPointer path = operation.getPath();
        try {
            if (target == null && !_isRoot(path)) {
                throw new PatchException("cannot apply patch operation '" + operation.getOp() +
                        "' to null target at non-root path '" + path + "'");
            }
            return handler.apply(target, operation);
        } catch (Exception e) {
            throw new PatchException("failed to apply patch operation '" + operation.getOp() +
                    "' at path '" + path + "'", e);
        }
    }

    private static boolean _isRoot(JsonPointer pointer) {
        return pointer.length() == 1;
    }

    private static boolean _contains(Object target, JsonPointer pointer) {
        return _isRoot(pointer) || (target != null && pointer.contains(target));
    }

    private static Object _valueAt(Object target, JsonPointer pointer) {
        return _isRoot(pointer) ? target : pointer.getNode(target);
    }

    private static void _test(Object target, JsonPointer path, Object expected) {
        if (_isRoot(path)) {
            if (!NodeWalker.equals(target, expected, NodeConfig.DEFAULT)) {
                throw new PatchException("'test' operation failed at root: expected " + expected + ", but was " + target);
            }
            return;
        }

        Object owner = path.length() == 2 ? target : _valueAt(target, path.parent());
        PathSegment tail = path.tail();
        NodeWalker.Access actual = new NodeWalker.Access();
        if (tail instanceof PathSegment.Name) {
            NodeWalker.tryAccessForValueRawInObject(owner, ((PathSegment.Name) tail).name,
                    actual, NodeConfig.DEFAULT);
        } else if (JsonType.of(owner).isObject()) {
            // Only pointer-origin numeric/dash tokens can address object members.
            if (_contains(target, path)) {
                String key = tail instanceof PathSegment.Index
                        ? Integer.toString(((PathSegment.Index) tail).index) : "-";
                NodeWalker.tryAccessForValueRawInObject(owner, key, actual, NodeConfig.DEFAULT);
            }
        } else if (tail instanceof PathSegment.Index) {
            NodeWalker.tryAccessForGetInArray(owner, ((PathSegment.Index) tail).index, actual);
            if (actual.present) NodeMapper.toValueRaw(actual.node, null, actual, NodeConfig.DEFAULT);
        }
        if (!actual.present) {
            throw new PatchException("'test' operation failed at path " + path + ": no value exists");
        }
        Object node = actual.node;
        NodeKind kind = actual.kind;
        NodeMapper.toValueRaw(expected, null, actual, NodeConfig.DEFAULT);
        if (!NodeWalker.equals(node, kind, actual.node, actual.kind, NodeConfig.DEFAULT)) {
            throw new PatchException("'test' operation failed at path " + path + ": expected " +
                    expected + ", but was " + node);
        }
    }

    // Compare decoded RFC 6901 tokens. Validated index segments have canonical
    // nonnegative integer tokens; only mixed name/index comparisons need text.
    private static boolean _hasTokenPrefix(JsonPointer prefix, JsonPointer path) {
        PathSegment[] a = prefix.segments();
        PathSegment[] b = path.segments();
        if (a.length > b.length) return false;
        for (int i = 1; i < a.length; i++) {
            PathSegment left = a[i];
            PathSegment right = b[i];
            if (left == right) continue;
            if (left instanceof PathSegment.Name) {
                String name = ((PathSegment.Name) left).name;
                if (right instanceof PathSegment.Name) {
                    if (!name.equals(((PathSegment.Name) right).name)) return false;
                } else if (right instanceof PathSegment.Index) {
                    if (!name.equals(Integer.toString(((PathSegment.Index) right).index))) return false;
                } else if (!"-".equals(name)) return false;
            } else if (left instanceof PathSegment.Index) {
                int index = ((PathSegment.Index) left).index;
                if (right instanceof PathSegment.Index) {
                    if (index != ((PathSegment.Index) right).index) return false;
                } else if (right instanceof PathSegment.Name) {
                    if (!Integer.toString(index).equals(((PathSegment.Name) right).name)) return false;
                } else return false;
            } else if (right instanceof PathSegment.Name) {
                if (!"-".equals(((PathSegment.Name) right).name)) return false;
            } else if (!(right instanceof PathSegment.Append)) {
                return false;
            }
        }
        return true;
    }

    // Pre-register built-in patch operations.
    static {
        register(PatchOperation.STD_TEST, (target, operation) -> {
            _test(target, operation.getPath(), operation.getValue());
            return target;
        });

        register(PatchOperation.STD_ADD, (target, operation) -> {
            JsonPointer path = operation.getPath();
            if (_isRoot(path)) return operation.getValue();
            path.add(target, operation.getValue());
            return target;
        });

        register(PatchOperation.STD_REMOVE, (target, operation) -> {
            JsonPointer path = operation.getPath();
            if (_isRoot(path)) return null;
            if (!path.contains(target)) {
                throw new PatchException("'remove' operation failed at path " + path + ": no value exists");
            }
            path.removeIfPresent(target);
            return target;
        });

        register(PatchOperation.STD_REPLACE, (target, operation) -> {
            JsonPointer path = operation.getPath();
            if (_isRoot(path)) return operation.getValue();
            path.replace(target, operation.getValue());
            return target;
        });

        register(PatchOperation.STD_COPY, (target, operation) -> {
            JsonPointer from = operation.getFrom();
            if (!_contains(target, from)) {
                throw new PatchException("'copy' operation failed at from " + from + ": no value exists");
            }
            Object value = Sjf4j.global().deepCopy(_valueAt(target, from));
            JsonPointer path = operation.getPath();
            if (_isRoot(path)) return value;
            path.add(target, value);
            return target;
        });

        register(PatchOperation.STD_MOVE, (target, operation) -> {
            JsonPointer from = operation.getFrom();
            JsonPointer path = operation.getPath();
            if (!_contains(target, from)) {
                throw new PatchException("'move' operation failed at from " + from + ": no value exists");
            }
            if (_hasTokenPrefix(from, path)) {
                if (from.length() == path.length()) {
                    if (!_contains(target, path)) {
                        throw new PatchException("'move' operation failed at path " + path + ": no value exists");
                    }
                    return target;
                }
                throw new PatchException("'move' operation failed: from " + from +
                        " is a proper prefix of path " + path);
            }

            Object value = from.removeIfPresent(target);
            if (_isRoot(path)) return value;
            try {
                path.add(target, value);
            } catch (RuntimeException e) {
                try {
                    from.add(target, value);
                } catch (RuntimeException rollback) {
                    e.addSuppressed(rollback);
                }
                throw e;
            }
            return target;
        });

        register(PatchOperation.EXT_EXIST, (target, operation) -> {
            JsonPointer path = operation.getPath();
            if (!_contains(target, path)) {
                throw new PatchException("'exist' operation failed at path " + path);
            }
            return target;
        });

        register(PatchOperation.EXT_ENSURE_PUT, (target, operation) -> {
            JsonPointer path = operation.getPath();
            if (_isRoot(path)) return operation.getValue();
            path.ensurePut(target, operation.getValue());
            return target;
        });
    }

}
