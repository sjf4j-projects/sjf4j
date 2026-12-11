package org.sjf4j.patch;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.JsonObject;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.NodeException;
import org.sjf4j.util.Optionals;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.path.PathSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Patch utilities for OBNT documents: RFC 7396 JSON Merge Patch, indexed deep
 * merge, and JSON Patch diff.
 */
public final class Patches {

    /**
     * Applies indexed deep-merge semantics to {@code target} in place.
     *
     * <p>This is a practical merge utility, not RFC 7396. Object members merge by key,
     * array elements merge by index, and recursion happens only when both sides are the
     * same container shape. At a child slot, otherwise the patch value is assigned
     * according to {@code overwrite}. This method never replaces the root: null
     * arguments, scalar roots and mismatched root shapes are no-ops.</p>
     *
     * <p>Object {@code null} is a normal assigned value. In array-to-array merge, non-final
     * array {@code null} means skip that index; a final {@code null} means truncate to the
     * preceding length. Examples: {@code [null, 2, 3]} updates indexes 1 and 2 only,
     * {@code [1, 2, null]} becomes {@code [1, 2]}, and {@code [null]} clears the array.
     * Truncation is independent of {@code overwrite}, and never extends an array.
     * Skipping a missing index does not create a slot; later writes beyond the
     * current length fail rather than creating holes. When such a trailing-{@code null}
     * array patch is assigned into a non-array target slot, the stored value is a
     * copy of the patch array with that sentinel removed. Otherwise a newly assigned
     * container is treated as a value: nested arrays inside it are not interpreted
     * recursively as patches.</p>
     *
     * <p>Use {@code overwrite=true} to replace existing non-null values, or
     * {@code overwrite=false} to fill only missing or {@code null} target values.
     * Use {@code deepCopy=true} to copy assigned object and array values.
     * Non-container values are assigned as-is. Existing same-shaped containers
     * are merged in place even with {@code deepCopy=true}. The patch is not
     * directly mutated, but a target that aliases the patch may mutate shared
     * values. A failed merge does not roll back earlier writes.</p>
     *
     * <p>Set is not an indexed array: array-to-array merges reject Set on either side,
     * and a Set patch cannot supply positional array-patch semantics, even when empty.
     * Optional wrappers do not change this restriction. Fixed-size Java arrays cannot
     * be truncated and fail with {@code NodeException}.
     * If you need RFC 7396 semantics instead (array replace and object {@code null}
     * means remove), use {@link #mergePatch(Object, Object)}.</p>
     */
    public static void indexedMerge(Object target, Object patch, boolean overwrite, boolean deepCopy) {
        JsonType targetJt = JsonType.of(target);
        JsonType patchJt = JsonType.of(patch);
        if (targetJt.isNull() || patchJt.isNull()) return;

        if (targetJt.isObject() && patchJt.isObject()) {
            NodeWalker.forEachObject(patch, (key, subPatch) -> {
                Object subTarget = NodeWalker.getInObject(target, key);
                JsonType subTargetJt = JsonType.of(subTarget);
                JsonType subPatchJt = JsonType.of(subPatch);
                if (subPatchJt.isObject()) {
                    if (subTargetJt.isObject()) {
                        indexedMerge(subTarget, subPatch, overwrite, deepCopy);
                    } else if (overwrite || subTargetJt.isNull()) {
                        subPatch = deepCopy ? Sjf4j.global().deepCopy(subPatch) : subPatch;
                        NodeWalker.putInObject(target, key, subPatch);
                    }
                } else if (subPatchJt.isArray()) {
                    if (subTargetJt.isArray()) {
                        indexedMerge(subTarget, subPatch, overwrite, deepCopy);
                    } else if (overwrite || subTargetJt.isNull()) {
                        subPatch = _normalizeArrayPatch(subPatch, deepCopy);
                        NodeWalker.putInObject(target, key, subPatch);
                    }
                } else if (overwrite || subTargetJt.isNull()) {
                    NodeWalker.putInObject(target, key, subPatch);
                }
            });
        } else if (targetJt.isArray() && patchJt.isArray()) {
            _requireIndexedArray(target);
            _requireIndexedArray(patch);
            int patchSize = NodeWalker.sizeInArray(patch);
            boolean truncate = patchSize > 0 && JsonType.of(NodeWalker.getInArray(patch, patchSize - 1)).isNull();
            int size = truncate ? patchSize - 1 : patchSize;
            for (int i = 0; i < size; i++) {
                Object subPatch = NodeWalker.getInArray(patch, i);
                if (JsonType.of(subPatch).isNull()) continue;
                Object subTarget = NodeWalker.getInArray(target, i);
                JsonType subTargetJt = JsonType.of(subTarget);
                JsonType subPatchJt = JsonType.of(subPatch);
                if (subPatchJt.isObject()) {
                    if (subTargetJt.isObject()) {
                        indexedMerge(subTarget, subPatch, overwrite, deepCopy);
                    } else if (overwrite || subTargetJt.isNull()) {
                        subPatch = deepCopy ? Sjf4j.global().deepCopy(subPatch) : subPatch;
                        NodeWalker.putInArray(target, i, subPatch);
                    }
                } else if (subPatchJt.isArray()) {
                    if (subTargetJt.isArray()) {
                        indexedMerge(subTarget, subPatch, overwrite, deepCopy);
                    } else if (overwrite || subTargetJt.isNull()) {
                        subPatch = _normalizeArrayPatch(subPatch, deepCopy);
                        NodeWalker.putInArray(target, i, subPatch);
                    }
                } else if (overwrite || subTargetJt.isNull()) {
                    NodeWalker.putInArray(target, i, subPatch);
                }
            }
            if (truncate) {
                for (int i = NodeWalker.sizeInArray(target); i > size; i--) {
                    NodeWalker.removeInArray(target, i - 1);
                }
            }
        }
    }

    /**
     * When an array patch is assigned into a non-array target slot (e.g. replacing a
     * scalar or object with an array), trailing-null truncation sentinels are stripped
     * because they are only meaningful for array-to-array merge.
     */
    private static Object _normalizeArrayPatch(Object patch, boolean deepCopy) {
        _requireIndexedArray(patch);
        int size = NodeWalker.sizeInArray(patch);
        if (size == 0 || !JsonType.of(NodeWalker.getInArray(patch, size - 1)).isNull()) {
            return deepCopy ? Sjf4j.global().deepCopy(patch) : patch;
        }
        Object value = deepCopy ? Sjf4j.global().deepCopy(patch) : NodeMapper.copy(patch);
        for (int i = NodeWalker.sizeInArray(value); i > size - 1; i--) {
            NodeWalker.removeInArray(value, i - 1);
        }
        return value;
    }

    /** Rejects unordered, non-indexed array representations before positional processing. */
    private static void _requireIndexedArray(Object node) {
        if (Optionals.unwrapAll(node) instanceof Set) {
            throw new NodeException("Java Set does not support indexed merge");
        }
    }

    /**
     * Applies RFC 7396 JSON Merge Patch semantics and returns the possibly replaced root.
     *
     * <p>If {@code patch} is not an object, it replaces the entire target and is returned as-is.
     * If {@code patch} is an object, object members are merged recursively. A {@code null}
     * patch member means remove that member from the target object. Non-object patch values,
     * including arrays, replace the target value at that member.</p>
     *
     * <p>When the target is not an object and the patch is an object, RFC 7396 treats the target
     * as an empty object. This implementation uses a new {@link JsonObject} for that result.</p>
     *
     * <p>For an object target, this method applies changes to that target in place and therefore
     * requires its object-member operations to be mutable. It creates a new {@link JsonObject}
     * only when the target is not an object. The patch document is not directly written. To keep
     * it unchanged, the target must not alias the patch or a mutable representation reachable
     * from the patch; otherwise in-place operations can change the patch. Replacement values are
     * assigned by reference, not copied.
     *
     * <p>Removal requires a removable object container such as {@link JsonObject}, {@link java.util.Map},
     * or a supported backend-native mutable object tree. POJO fields are structural and cannot be removed;
     * an explicit {@code null} patch member for an existing POJO property will fail with
     * {@code NodeException} rather than silently setting the property to {@code null}. A failure
     * after earlier members were processed does not roll back those mutations.</p>
     *
     * <p>Use this when you need standards-compliant merge behavior instead of indexed deep merge
     * from {@link #indexedMerge(Object, Object, boolean, boolean)}.</p>
     */
    public static Object mergePatch(Object target, Object patch) {
        JsonType patchJt = JsonType.of(patch);
        if (!patchJt.isObject()) {
            return patch;
        }

        JsonType targetJt = JsonType.of(target);
        Object current = targetJt.isObject() ? target : new JsonObject();
        NodeWalker.forEachObject(patch, (key, subPatch) -> {
            if (JsonType.of(subPatch).isNull()) {
                if (NodeWalker.containsInObject(current, key)) {
                    NodeWalker.removeInObject(current, key);
                }
                return;
            }

            JsonType subPatchJt = JsonType.of(subPatch);
            if (subPatchJt.isObject()) {
                Object subTarget = NodeWalker.getInObject(current, key);
                Object subMerged = mergePatch(subTarget, subPatch);
                NodeWalker.putInObject(current, key, subMerged);
            } else {
                NodeWalker.putInObject(current, key, subPatch);
            }
        });
        return current;
    }


    /**
     * Computes a JSON Patch operation list that transforms {@code source} into
     * {@code target}.
     * <p>
     * The framework does not actively write either input graph, although invoked
     * getters and extensions can have side effects. Operation value payloads
     * reference values from {@code target}; the returned document is not a
     * detached copy of them. Applying the result requires a target representation
     * that supports every emitted mutation; Java arrays, sets, and POJO member
     * removal cannot be assumed to support them. Set values are compared as JSON
     * arrays in encounter order, but are replaced as a whole rather than addressed
     * by index, including when wrapped in Optional.
     */
    public static List<PatchOperation> diff(Object source, Object target) {
        List<PatchOperation> operations = new ArrayList<>();
        _diff(operations, PathSegment.Root.INSTANCE, source, target, true);
        return operations;
    }

    /**
     * Recursively builds JSON Patch ops for the diff.
     * <p>
     * Array growth emits {@code add} with append path ({@code /-}); array shrink
     * emits {@code remove} from tail to head to keep indexes stable.
     */
    private static void _diff(List<PatchOperation> operations, PathSegment ps, Object source, Object target, boolean root) {
        if (root && source == null && target == null) return;
        if (root && source == null) {
            operations.add(new PatchOperation(PatchOperation.STD_ADD, JsonPointer.fromLast(ps), target, null));
        } else if (root && target == null) {
            operations.add(new PatchOperation(PatchOperation.STD_REMOVE, JsonPointer.fromLast(ps), null, null));
        } else {
            JsonType sourceJt = JsonType.of(source);
            JsonType targetJt = JsonType.of(target);
            if (sourceJt.isObject() && targetJt.isObject()) {
                NodeWalker.forEachObject(source, (k, v) -> {
                    PathSegment cps = new PathSegment.Name(ps, k);
                    if (NodeWalker.containsInObject(target, k)) {
                        Object newTarget = NodeWalker.getInObject(target, k);
                        _diff(operations, cps, v, newTarget, false);
                    } else {
                        operations.add(new PatchOperation(PatchOperation.STD_REMOVE, JsonPointer.fromLast(cps), null, null));
                    }
                });
                NodeWalker.forEachObject(target, (k, v) -> {
                   if (!NodeWalker.containsInObject(source, k)) {
                       PathSegment cps = new PathSegment.Name(ps, k);
                       operations.add(new PatchOperation(PatchOperation.STD_ADD, JsonPointer.fromLast(cps), v, null));
                   }
                });
            } else if (sourceJt.isArray() && targetJt.isArray()
                    && !(Optionals.unwrapAll(source) instanceof Set)
                    && !(Optionals.unwrapAll(target) instanceof Set)) {
                int sourceSize = NodeWalker.sizeInArray(source);
                int targetSize = NodeWalker.sizeInArray(target);
                int size = Math.min(sourceSize, targetSize);
                for (int i = 0; i < size; i++) {
                    PathSegment cps = new PathSegment.Index(ps, i);
                    _diff(operations, cps, NodeWalker.getInArray(source, i), NodeWalker.getInArray(target, i), false);
                }
                if (targetSize > sourceSize) {  // add with '/xx/-'
                    PathSegment cps = new PathSegment.Append(ps);
                    for (int i = sourceSize; i < targetSize; i++) {
                        operations.add(new PatchOperation(PatchOperation.STD_ADD, JsonPointer.fromLast(cps),
                                NodeWalker.getInArray(target, i), null));
                    }
                }
                if (targetSize < sourceSize) {  // Remove from back to front
                    for (int i = sourceSize - 1; i >= targetSize; i--) {
                        PathSegment cps = new PathSegment.Index(ps, i);
                        operations.add(new PatchOperation(PatchOperation.STD_REMOVE, JsonPointer.fromLast(cps), null, null));
                    }
                }
            } else if (!NodeWalker.equals(source, target, NodeConfig.DEFAULT)) {
                operations.add(new PatchOperation(PatchOperation.STD_REPLACE, JsonPointer.fromLast(ps), target, null));
            }
        }
    }


}
