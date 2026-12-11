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
     * Malformed documents fail with {@link PatchException}.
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
     * Validates every operation without modifying a target.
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
     * may replace or remove the root document. A failing later operation does not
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

}
