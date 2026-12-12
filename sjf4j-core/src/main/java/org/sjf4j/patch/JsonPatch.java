package org.sjf4j.patch;

import org.sjf4j.JsonArray;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.PatchException;
import org.sjf4j.util.Types;
import org.sjf4j.util.Asserts;

import java.util.List;

/**
 * JSON Patch document modeled as a JsonArray of {@link PatchOperation}.
 *
 * <p>Supports RFC 6902 operations plus a small set of SJF4J extensions
 * (e.g. {@code exist}, {@code ensurePut}). Applying a patch can replace the
 * root document; always use the value returned by {@link #apply(Object)}.
 */
public class JsonPatch extends JsonArray {

    /**
     * Returns patch operation element type.
     */
    @Override
    public Class<?> elementClass() {
        return PatchOperation.class;
    }

    /**
     * Creates an empty patch document.
     */
    public JsonPatch() {
        super();
    }

    /**
     * Creates a patch document backed by the supplied operation list. Changes
     * to the list remain visible to this patch.
     */
    public JsonPatch(List<PatchOperation> operations) {
        super(operations);
    }

    /**
     * Parses and validates a patch document without applying it to a target.
     * Malformed documents fail with {@link PatchException}. Uses the global
     * SJF4J runtime; for another backend, bind to JsonPatch with that runtime
     * and call {@link #validate()} explicitly. Keep null-valued members when
     * serializing a patch: an omitted required value is not an explicit null.
     */
    public static JsonPatch fromJson(String json) {
        try {
            JsonPatch patch = Sjf4j.global().fromJson(json, JsonPatch.class);
            if (patch == null) throw new PatchException("patch document must be an array");
            patch.validate();
            return patch;
        } catch (PatchException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PatchException("invalid JSON patch document", e);
        }
    }

    /**
     * Validates every operation without inspecting or modifying a target.
     * This does not guarantee that the addressed nodes exist, are mutable,
     * or accept the operation's payload.
     */
    public void validate() {
        int size = size();
        for (int i = 0; i < size; i++) {
            try {
                _operationAt(i).validate();
            } catch (PatchException e) {
                throw new PatchException("invalid patch operation at index " + i + ": " + e.getMessage(), e);
            }
        }
    }

    private PatchOperation _operationAt(int index) {
        Object value = getNode(index);
        if (value instanceof PatchOperation) return (PatchOperation) value;
        throw new PatchException("unsupported patch operation at index " + index + ": '" + Types.name(value) + "'");
    }

    /**
     * Computes patch operations that transform source into target. Operation
     * payload values may still reference the target graph.
     */
    public static JsonPatch diff(Object source, Object target) {
        List<PatchOperation> ops = Patches.diff(source, target);
        return new JsonPatch(ops);
    }

    /**
     * Computes patch operations with the selected array matching strategy.
     *
     * @see Patches#diff(Object, Object, Patches.ArrayDiff)
     */
    public static JsonPatch diff(Object source, Object target, Patches.ArrayDiff arrayDiff) {
        return new JsonPatch(Patches.diff(source, target, arrayDiff));
    }


    /**
     * Adds one patch operation.
     */
    public void add(PatchOperation operation) {
        Asserts.notNull(operation, "operation");
        super.add(operation);
    }


    /**
     * Applies all operations to target in document order.
     * <p>
     * Execution is stateful: each op observes mutations produced by previous ops.
     * Mutating non-root operations write addressed containers of {@code target};
     * {@code test} and {@code exist} are read-only. This patch document is not
     * directly written. To keep it unchanged, the target must not alias the patch
     * or a mutable representation reachable from the patch; otherwise in-place
     * operations can change the patch. Capture the return value when an operation
     * may replace or remove the root document. For a literal null root in Java,
     * call {@code apply((Object) null)} to select this overload rather than the
     * inherited {@code apply(JsonPatch)}. A failing later operation does not
     * roll back earlier mutations.
     *
     * @return the resulting root, which may differ from {@code target} or be null
     */
    public Object apply(Object target) {
        Object current = target;
        int size = size();
        for (int i = 0; i < size; i++) {
            current = _operationAt(i).apply(current);
        }
        return current;
    }

    /**
     * Applies this patch to a deep copy of the target, copying each operation's
     * relevant value before execution. Irrelevant built-in fields are discarded
     * by PatchOperation. The original target and patch payloads are not
     * modified by the built-in operations, even when a later operation fails.
     * Root replacement and removal follow {@link #apply(Object)}.
     *
     * <p>Isolation follows {@link Sjf4j#deepCopy(Object)}: immutable values may
     * be shared; unsupported values or custom handlers/codecs must satisfy
     * their own copy and mutation contracts. This is not a graph-identity
     * preserving copy. Each operation receives its own copied payload.
     *
     * @return the resulting copied root, possibly null
     */
    public Object copyApply(Object target) {
        Sjf4j sjf4j = Sjf4j.global();
        try {
            Object current = sjf4j.deepCopy(target);
            int size = size();
            for (int i = 0; i < size; i++) {
                PatchOperation operation = _operationAt(i);
                Object value = sjf4j.deepCopy(operation.getValue());
                current = new PatchOperation(operation.getOp(), operation.getPath(),
                        value, operation.getFrom()).apply(current);
            }
            return current;
        } catch (PatchException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PatchException("failed to apply patch to a copy", e);
        }
    }

}
