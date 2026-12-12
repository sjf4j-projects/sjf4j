package org.sjf4j.patch;

import org.sjf4j.annotation.node.NodeCreator;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.exception.PatchException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.path.JsonPointer;


/**
 * Single JSON Patch operation over an OBNT document.
 *
 * <p>Fields follow RFC 6902 ({@code op}, {@code path}, optional {@code from}/{@code value})
 * with a few SJF4J extensions. Fields not defined for a built-in operation are
 * ignored, regardless of whether it is constructed or bound. Custom operation names
 * retain both optional fields. The constructor retains the relevant {@code value} reference.
 * {@code add}, {@code replace}, and {@code ensurePut} write that reference without copying it,
 * so a mutable target can alias the operation payload. Operations produced by
 * {@link Patches#diff(Object, Object)} likewise retain values from the target graph, which can
 * also be reachable from the source graph when the inputs alias. {@code copy} calls
 * {@link org.sjf4j.Sjf4j#deepCopy(Object)}; supported structures are copied by
 * {@link NodeMapper}. Use {@link JsonPatch#copyApply(Object)} for a detached target
 * and independently copied operation payloads.
 */
public final class PatchOperation {

    // Standard op names defined in RFC 6902
    public static final String STD_ADD = "add";
    public static final String STD_REMOVE = "remove";
    public static final String STD_REPLACE = "replace";
    public static final String STD_MOVE = "move";
    public static final String STD_COPY = "copy";
    public static final String STD_TEST = "test";

    // Extension ops built into SJF4J
    public static final String EXT_EXIST = "exist";
    public static final String EXT_ENSURE_PUT = "ensurePut";

    private final String name;
    private final JsonPointer path;
    private Object value;                   // MISSING until supplied by binding
    private final JsonPointer from;         // Optional


    /**
     * Creates a patch operation with an explicitly supplied value (possibly null).
     * Irrelevant built-in fields are discarded; custom operations retain them.
     */
    public PatchOperation(String op, JsonPointer path, Object value, JsonPointer from) {
        this.name = op;
        this.path = path;
        this.value = value == NodeWalker.MISSING || value == null || !_ignoresValue(op) ? value : null;
        this.from = from == null || _ignoresFrom(op) ? null : from;
    }

    // The value is a separately bound property: a creator argument would lose
    // the distinction between a missing member and an explicit null.
    @NodeCreator
    private static PatchOperation _fromProperties(@NodeProperty("op") Object op,
                                                  @NodeProperty("path") Object path,
                                                  @NodeProperty("from") Object from) {
        if (!(op instanceof String)) {
            throw new PatchException("patch operation requires a string 'op'");
        }
        String name = (String) op;
        JsonPointer pointer = _pointer(path, "path");
        // Ignore irrelevant from before attempting pointer conversion.
        JsonPointer source = from == null || _ignoresFrom(name) ? null : _pointer(from, "from");
        return new PatchOperation(name, pointer, NodeWalker.MISSING, source);
    }

    private static JsonPointer _pointer(Object value, String member) {
        // Mapping and copying may supply an already parsed pointer.
        if (value instanceof JsonPointer) return (JsonPointer) value;
        if (!(value instanceof String)) {
            throw new PatchException("patch operation requires a string '" + member + "'");
        }
        try {
            return JsonPointer.parse((String) value);
        } catch (RuntimeException e) {
            throw new PatchException("invalid patch '" + member + "': " + value, e);
        }
    }

    @NodeProperty
    private void setValue(Object value) {
        if (this.value != NodeWalker.MISSING) {
            throw new PatchException("patch operation value is already assigned");
        }
        this.value = value == null || !_ignoresValue(name) ? value : null;
    }

    private static boolean _ignoresFrom(String op) {
        return STD_ADD.equals(op) || STD_REMOVE.equals(op) || STD_REPLACE.equals(op)
                || STD_TEST.equals(op) || EXT_EXIST.equals(op) || EXT_ENSURE_PUT.equals(op);
    }

    private static boolean _ignoresValue(String op) {
        return STD_REMOVE.equals(op) || STD_COPY.equals(op)
                || STD_MOVE.equals(op) || EXT_EXIST.equals(op);
    }

    private boolean _requiresValue() {
        return STD_ADD.equals(name) || STD_REPLACE.equals(name)
                || STD_TEST.equals(name) || EXT_ENSURE_PUT.equals(name);
    }

    /**
     * Validates operation structure without inspecting or modifying a target.
     * Required value members may contain explicit null. A move's source must not
     * be a proper token prefix of its destination; source existence and target
     * accessibility are checked only when applying the operation.
     */
    public void validate() {
        validatedHandler();
    }

    OperationRegistry.OperationHandler validatedHandler() {
        if (name == null || name.isEmpty()) {
            throw new PatchException("patch operation is missing op");
        }
        if (path == null) {
            throw new PatchException("patch operation '" + name + "' is missing path");
        }
        OperationRegistry.OperationHandler handler = OperationRegistry.get(name);
        if (handler == null) {
            throw new PatchException("no operation handler for '" + name + "'");
        }
        if (_requiresValue() && value == NodeWalker.MISSING) {
            throw new PatchException("patch operation '" + name + "' is missing value");
        }
        if (STD_MOVE.equals(name) || STD_COPY.equals(name)) {
            if (from == null) {
                throw new PatchException("patch operation '" + name + "' is missing from");
            }
            if (STD_MOVE.equals(name) && from.length() < path.length()
                    && OperationRegistry.hasTokenPrefix(from, path)) {
                throw new PatchException("'move' operation failed: from " + from +
                        " is a proper prefix of path " + path);
            }
        }
        return handler;
    }

    /**
     * Returns operation name.
     */
    public String getOp() {
        return name;
    }

    /**
     * Returns target path.
     */
    public JsonPointer getPath() {
        return path;
    }

    /**
     * Returns the physical operation value payload, or null for an omitted optional
     * value, explicit null, or an irrelevant built-in value. Missing required values
     * throw rather than being silently converted to null by generic binding/copying.
     *
     * @throws PatchException if a required value member is missing
     */
    public Object getValue() {
        if (value == NodeWalker.MISSING) {
            if (_requiresValue()) {
                throw new PatchException("patch operation '" + name + "' is missing value");
            }
            return null;
        }
        return value;
    }

    /**
     * Returns the source path for move/copy or a custom operation, or null if
     * absent or irrelevant to the built-in operation.
     */
    public JsonPointer getFrom() {
        return from;
    }

    /**
     * Applies this operation via {@link OperationRegistry}.
     * <p>
     * Mutating non-root operations write the addressed target container; {@code test}
     * and {@code exist} are read-only. Root add, replace, and ensurePut return the operation
     * value; root remove returns {@code null}. Registered handlers may return a new root. The operation itself is not directly
     * modified. A failed operation can leave changes from earlier operations
     * in the same patch document in place.
     *
     * @return the resulting root document
     */
    public Object apply(Object target) {
        return OperationRegistry.apply(target, this);
    }

}
