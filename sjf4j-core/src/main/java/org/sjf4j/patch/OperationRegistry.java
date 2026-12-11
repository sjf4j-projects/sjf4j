package org.sjf4j.patch;


import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.NodeException;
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
        Asserts.notNull(operation, "operation");
        JsonPointer path = _requirePath(operation);
        try {
            if (target == null && !_isRoot(path)) {
                throw new NodeException("cannot apply patch operation '" + operation.getOp() +
                        "' to null target at non-root path '" + path + "'");
            }
            OperationHandler handler = OPERATION_CACHE.get(operation.getOp());
            if (handler == null) throw new NodeException("no operation handler for '" + operation.getOp() + "'");
            return handler.apply(target, operation);
        } catch (Exception e) {
            throw new NodeException("failed to apply patch operation '" + operation.getOp() +
                    "' at path '" + path + "'", e);
        }
    }

    private static JsonPointer _requirePath(PatchOperation operation) {
        JsonPointer path = operation.getPath();
        if (path == null) {
            throw new NodeException("patch operation '" + operation.getOp() + "' is missing path");
        }
        return path;
    }

    private static JsonPointer _requireFrom(PatchOperation operation) {
        JsonPointer from = operation.getFrom();
        if (from == null) {
            throw new NodeException("patch operation '" + operation.getOp() + "' is missing from");
        }
        return from;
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

    private static boolean _isProperPrefix(JsonPointer prefix, JsonPointer pointer) {
        for (JsonPointer parent = pointer.parent(); parent != null; parent = parent.parent()) {
            if (prefix.equals(parent)) {
                return true;
            }
        }
        return false;
    }

    // Pre-register built-in patch operations.
    static {
        register(PatchOperation.STD_TEST, (target, operation) -> {
            JsonPointer path = operation.getPath();
            if (!_contains(target, path)) {
                throw new NodeException("'test' operation failed at path " + path + ": no value exists");
            }
            Object node = _valueAt(target, path);
            if (!NodeWalker.equals(node, operation.getValue(), NodeConfig.DEFAULT)) {
                throw new NodeException("'test' operation failed at path " + path + ": expected " +
                        operation.getValue() + ", but was " + node);
            }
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
                throw new NodeException("'remove' operation failed at path " + path + ": no value exists");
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
            JsonPointer from = _requireFrom(operation);
            if (!_contains(target, from)) {
                throw new NodeException("'copy' operation failed at from " + from + ": no value exists");
            }
            Object value = Sjf4j.global().deepCopy(_valueAt(target, from));
            JsonPointer path = operation.getPath();
            if (_isRoot(path)) return value;
            path.add(target, value);
            return target;
        });

        register(PatchOperation.STD_MOVE, (target, operation) -> {
            JsonPointer from = _requireFrom(operation);
            JsonPointer path = operation.getPath();
            if (!_contains(target, from)) {
                throw new NodeException("'move' operation failed at from " + from + ": no value exists");
            }
            if (from.equals(path)) return target;
            if (_isProperPrefix(from, path)) {
                throw new NodeException("'move' operation failed: from " + from +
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
                throw new NodeException("'exist' operation failed at path " + path);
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
