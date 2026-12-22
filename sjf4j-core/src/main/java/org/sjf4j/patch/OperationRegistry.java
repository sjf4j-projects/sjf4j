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
 * SJF4J-specific extensions. Custom handlers can be registered under new names
 * globally, for both root and non-root paths. An existing name cannot be
 * registered again, including built-in names. All handlers return the resulting
 * root document, including when the root is replaced or removed.
 */
public class OperationRegistry {

    /**
     * Patch operation handler. A handler receives a validated non-null operation
     * and path; the target may be null for root paths. Return the resulting root
     * (the original target after an in-place mutation, or a replacement including
     * null). Callers must use this return value. Registered handlers may be used
     * concurrently and should not keep per-operation mutable state.
     */
    @FunctionalInterface
    public interface OperationHandler {
        /**
         * Checks operation-specific structure without inspecting a target or
         * modifying the operation. Called by explicit validation and again
         * before execution; implementations must be repeatable and side-effect-free.
         * Reject invalid structure with {@link PatchException}.
         */
        default void validate(PatchOperation operation) {
        }

        Object apply(Object target, PatchOperation operation);
    }

    private static final Map<String, OperationHandler> OPERATION_CACHE = new ConcurrentHashMap<>();

    /**
     * Registers a handler globally under a new, non-empty operation name.
     *
     * @throws NullPointerException if name or handler is null
     * @throws IllegalArgumentException if the name is empty or already registered
     */
    public static void register(String name, OperationHandler handler) {
        Asserts.notNull(name, "name");
        Asserts.notNull(handler, "handler");
        if (name.isEmpty()) throw new IllegalArgumentException("name must not be empty");
        if (OPERATION_CACHE.putIfAbsent(name, handler) != null) {
            throw new IllegalArgumentException("operation handler already registered for '" + name + "'");
        }
    }

    /**
     * Returns true when the operation handler is registered.
     * @throws NullPointerException if op is null
     */
    public static boolean exists(String op) {
        return OPERATION_CACHE.containsKey(op);
    }

    /**
     * Returns the registered handler itself, or null. Use PatchOperation or
     * this registry to apply the common and built-in validation contract.
     * @throws NullPointerException if op is null
     */
    public static OperationHandler get(String op) {
        return OPERATION_CACHE.get(op);
    }

    static OperationHandler validatedHandler(PatchOperation operation) {
        if (operation == null) throw new PatchException("patch operation is null");
        String name = operation.getOp();
        if (name == null || name.isEmpty()) {
            throw new PatchException("patch operation is missing op");
        }
        if (operation.getPath() == null) {
            throw new PatchException("patch operation '" + name + "' is missing path");
        }
        OperationHandler handler = OPERATION_CACHE.get(name);
        if (handler == null) {
            throw new PatchException("no operation handler for '" + name + "'");
        }
        try {
            handler.validate(operation);
        } catch (PatchException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PatchException("invalid patch operation '" + name + "'", e);
        }
        return handler;
    }

    /**
     * Applies an operation and returns the possibly replaced root document.
     * Structural validation runs before execution; a PatchException from validation
     * is propagated and other runtime validation failures retain their cause in a
     * PatchException. Execution failures are wrapped with the operation and its
     * target pointer; the original failure is preserved as the cause.
     */
    public static Object apply(Object target, PatchOperation operation) {
        NodeKind.requireObnt(target);
        NodeKind.requireObnt(operation.getValue());
        OperationHandler handler = validatedHandler(operation);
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

    private static JsonPointer _requireFrom(PatchOperation operation) {
        JsonPointer from = operation.getFrom();
        if (from == null) {
            throw new PatchException("patch operation '" + operation.getOp() + "' is missing from");
        }
        return from;
    }

    // Pre-register built-in patch operations using the same handler contract.
    static {
        register(PatchOperation.STD_TEST, new OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                operation.getValue(); // Reject missing required value; explicit null is valid.
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                _test(target, operation.getPath(), operation.getValue());
                return target;
            }
        });

        register(PatchOperation.STD_ADD, new OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                operation.getValue(); // Reject missing required value; explicit null is valid.
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer path = operation.getPath();
                if (_isRoot(path)) return operation.getValue();
                path.add(target, operation.getValue());
                return target;
            }
        });

        register(PatchOperation.STD_REMOVE, new OperationHandler() {
            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer path = operation.getPath();
                if (_isRoot(path)) return null;
                if (!path.contains(target)) {
                    throw new PatchException("'remove' operation failed at path " + path + ": no value exists");
                }
                path.removeIfPresent(target);
                return target;
            }
        });

        register(PatchOperation.STD_REPLACE, new OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                operation.getValue(); // Reject missing required value; explicit null is valid.
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer path = operation.getPath();
                if (_isRoot(path)) return operation.getValue();
                path.replace(target, operation.getValue());
                return target;
            }
        });

        register(PatchOperation.STD_COPY, new OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                _requireFrom(operation);
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer from = operation.getFrom();
                if (!_contains(target, from)) {
                    throw new PatchException("'copy' operation failed at from " + from + ": no value exists");
                }
                Object value = Sjf4j.global().deepCopy(_valueAt(target, from));
                JsonPointer path = operation.getPath();
                if (_isRoot(path)) return value;
                path.add(target, value);
                return target;
            }
        });

        register(PatchOperation.STD_MOVE, new OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                JsonPointer from = _requireFrom(operation);
                JsonPointer path = operation.getPath();
                if (from.length() < path.length() && _hasTokenPrefix(from, path)) {
                    throw new PatchException("'move' operation failed: from " + from +
                            " is a proper prefix of path " + path);
                }
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer from = operation.getFrom();
                JsonPointer path = operation.getPath();
                if (!_contains(target, from)) {
                    throw new PatchException("'move' operation failed at from " + from + ": no value exists");
                }
                // Proper prefixes were rejected by structural validation. Only
                // equal-length tokens can denote a same-location move.
                if (from.length() == path.length() && _hasTokenPrefix(from, path)) {
                    if (!_contains(target, path)) {
                        throw new PatchException("'move' operation failed at path " + path + ": no value exists");
                    }
                    return target;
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
            }
        });

        register(PatchOperation.EXT_EXIST, new OperationHandler() {
            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer path = operation.getPath();
                if (!_contains(target, path)) {
                    throw new PatchException("'exist' operation failed at path " + path);
                }
                return target;
            }
        });

        register(PatchOperation.EXT_ENSURE_PUT, new OperationHandler() {
            @Override
            public void validate(PatchOperation operation) {
                operation.getValue(); // Reject missing required value; explicit null is valid.
            }

            @Override
            public Object apply(Object target, PatchOperation operation) {
                JsonPointer path = operation.getPath();
                if (_isRoot(path)) return operation.getValue();
                path.ensurePut(target, operation.getValue());
                return target;
            }
        });

    }

}
