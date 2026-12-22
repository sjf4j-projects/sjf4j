package org.sjf4j.patch;

import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.JsonObject;
import org.sjf4j.Sjf4j;
import org.sjf4j.exception.NodeException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.util.Optionals;
import org.sjf4j.util.Numbers;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.path.PathSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
     * means remove), use {@link #merge(Object, Object)}.</p>
     */
    public static void mergeIndexed(Object target, Object patch, boolean overwrite, boolean deepCopy) {
        NodeKind.requireObnt(target);
        NodeKind.requireObnt(patch);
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
                        mergeIndexed(subTarget, subPatch, overwrite, deepCopy);
                    } else if (overwrite || subTargetJt.isNull()) {
                        subPatch = deepCopy ? Sjf4j.global().deepCopy(subPatch) : subPatch;
                        NodeWalker.putInObject(target, key, subPatch);
                    }
                } else if (subPatchJt.isArray()) {
                    if (subTargetJt.isArray()) {
                        mergeIndexed(subTarget, subPatch, overwrite, deepCopy);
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
                        mergeIndexed(subTarget, subPatch, overwrite, deepCopy);
                    } else if (overwrite || subTargetJt.isNull()) {
                        subPatch = deepCopy ? Sjf4j.global().deepCopy(subPatch) : subPatch;
                        NodeWalker.putInArray(target, i, subPatch);
                    }
                } else if (subPatchJt.isArray()) {
                    if (subTargetJt.isArray()) {
                        mergeIndexed(subTarget, subPatch, overwrite, deepCopy);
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
     * from {@link #mergeIndexed(Object, Object, boolean, boolean)}.</p>
     */
    public static Object merge(Object target, Object patch) {
        NodeKind.requireObnt(target);
        NodeKind.requireObnt(patch);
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
                Object subMerged = merge(subTarget, subPatch);
                NodeWalker.putInObject(current, key, subMerged);
            } else {
                NodeWalker.putInObject(current, key, subPatch);
            }
        });
        return current;
    }


    private static final int MYERS_MAX_DISTANCE = 64;
    private static final int MYERS_MAX_ITEMS = 65536;
    private static final int MYERS_MAX_COMPARISONS = 262144;

    /**
     * Computes a JSON Patch document using bounded Myers array alignment by default.
     * Myers falls back to indexed comparison when its per-array search budget is exceeded.
     *
     * @see #diff(Object, Object, DiffStrategy)
     */
    public static JsonPatch diff(Object source, Object target) {
        return diff(source, target, DiffStrategy.MYERS);
    }

    /**
     * Computes a JSON Patch document that transforms {@code source} into
     * {@code target} using the selected array strategy.
     *
     * <p>{@link DiffStrategy#MYERS} aligns semantically equal elements and recursively
     * compares paired elements in unmatched runs before emitting inserts/removals.
     * It is not a globally minimal JSON Patch. Neither strategy infers move or copy.
     * The no-strategy overload {@link #diff(Object, Object)} uses Myers by default.
     * Its search falls back to indexed comparison when a single array pair exceeds
     * 65536 total elements, edit distance 64, or 262144 equality comparisons.</p>
     *
     * <p>Equality follows OBNT semantics, including Optional, numeric values and
     * property-specific codecs. Java null at the root retains the existing
     * document-add/remove convention. A Java array with a different length is
     * replaced as a whole; equal-length Java arrays use indexed comparison.
     * Set values compare in encounter order but are replaced as a whole, never
     * addressed by index. When different object representations have explicit
     * property codecs, unequal objects are conservatively replaced as a whole
     * rather than transplanting a physical property value into a different
     * codec context.</p>
     *
     * <p>The framework does not actively write either input graph, although invoked
     * getters and extensions can have side effects. Operation value payloads
     * reference physical values from {@code target}; the returned document is not
     * a detached copy. Use {@link JsonPatch#copyApply(Object)} for copy isolation.
     * Applying the result requires a representation that supports every emitted
     * mutation and accepts replacement values (e.g. POJO fields may not be
     * removable or accept a different Java representation).</p>
     */
    public static JsonPatch diff(Object source, Object target, DiffStrategy strategy) {
        NodeKind.requireObnt(source);
        NodeKind.requireObnt(target);
        Objects.requireNonNull(strategy, "strategy");
        List<PatchOperation> operations = new ArrayList<>();
        _diff(operations, null, null, 0, source, target, strategy);
        return new JsonPatch(operations);
    }

    // Materialize the current segment only for a traversed container or an emitted operation.
    private static PathSegment _diffSegment(PathSegment parent, String key, int index) {
        if (parent == null) return PathSegment.Root.INSTANCE;
        return index >= 0 ? new PathSegment.Index(parent, index) : new PathSegment.Name(parent, key);
    }

    private static void _diff(List<PatchOperation> operations, PathSegment parent, String key, int index,
                              Object source, Object target, DiffStrategy strategy) {
        if (source == target) return;
        if (parent == null && source == null) {
            operations.add(new PatchOperation(PatchOperation.STD_ADD,
                    JsonPointer.fromLast(PathSegment.Root.INSTANCE), target, null));
        } else if (parent == null && target == null) {
            operations.add(new PatchOperation(PatchOperation.STD_REMOVE,
                    JsonPointer.fromLast(PathSegment.Root.INSTANCE), null, null));
        } else {
            NodeKind sourceKind = NodeKind.of(source);
            NodeKind targetKind = NodeKind.of(target);
            JsonType sourceJt = sourceKind.isOptional() ? JsonType.of(source) : sourceKind.jsonType();
            JsonType targetJt = targetKind.isOptional() ? JsonType.of(target) : targetKind.jsonType();

            // A single root-level probe avoids diffing identical external trees.
            // Keep it root-only: nested probes would rescan unequal subtrees.
            if (parent == null && sourceKind == targetKind && sourceKind.isExternal()
                    && (sourceJt.isObject() || sourceJt.isArray())
                    && NodeWalker.equals(source, sourceKind, target, targetKind, NodeConfig.DEFAULT)) {
                return;
            }

            if (sourceJt.isObject() && targetJt.isObject()) {
                PathSegment ps = _diffSegment(parent, key, index);
                if (sourceKind == NodeKind.OBJECT_EXTERNAL && targetKind == NodeKind.OBJECT_EXTERNAL) {
                    _diffExternalObject(operations, ps, source, target, strategy);
                    return;
                }
                if (!((source instanceof Map || source.getClass() == JsonObject.class)
                        && (target instanceof Map || target.getClass() == JsonObject.class))
                        && _diffCodecObject(operations, ps, source, target, strategy)) {
                    return;
                }
                NodeWalker.forEachObject(source, (k, v) -> {
                    if (NodeWalker.containsInObject(target, k)) {
                        Object newTarget = NodeWalker.getInObject(target, k);
                        _diff(operations, ps, k, -1, v, newTarget, strategy);
                    } else {
                        operations.add(new PatchOperation(PatchOperation.STD_REMOVE,
                                JsonPointer.fromLast(new PathSegment.Name(ps, k)), null, null));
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
                PathSegment ps = _diffSegment(parent, key, index);
                int sourceSize = NodeWalker.sizeInArray(source);
                int targetSize = NodeWalker.sizeInArray(target);
                boolean fixed = Optionals.unwrapAll(source).getClass().isArray();
                if (fixed && sourceSize != targetSize) {
                    operations.add(new PatchOperation(PatchOperation.STD_REPLACE, JsonPointer.fromLast(ps), target, null));
                } else if (fixed || strategy == DiffStrategy.INDEXED
                        || !_diffMyers(operations, ps, source, target, sourceSize, targetSize)) {
                    if (sourceKind == NodeKind.ARRAY_EXTERNAL && targetKind == NodeKind.ARRAY_EXTERNAL) {
                        _diffExternalIndexed(operations, ps, source, target, sourceSize, targetSize, strategy);
                    } else {
                        _diffIndexed(operations, ps, source, target, sourceSize, targetSize, strategy);
                    }
                }
            } else if (!_diffValueEquals(source, sourceKind, target, targetKind)) {
                operations.add(new PatchOperation(PatchOperation.STD_REPLACE,
                        JsonPointer.fromLast(_diffSegment(parent, key, index)), target, null));
            }
        }
    }

    // Preserve primitive fast paths and wrapper normalization for Optional
    // and ValueCodec values. Other values already have resolved kinds.
    private static boolean _diffValueEquals(Object source, NodeKind sourceKind,
                                            Object target, NodeKind targetKind) {
        if (sourceKind == targetKind) {
            if (sourceKind == NodeKind.VALUE_NUMBER) {
                return Numbers.compare((Number) source, (Number) target) == 0;
            }
            if (sourceKind == NodeKind.VALUE_STRING || sourceKind == NodeKind.VALUE_BOOLEAN) {
                return source.equals(target);
            }
            if (sourceKind.isOptional() || sourceKind.isValueCodec()) {
                return NodeWalker.equals(source, target, NodeConfig.DEFAULT);
            }
        } else if (sourceKind.isOptional() || targetKind.isOptional()
                || sourceKind.isValueCodec() || targetKind.isValueCodec()) {
            return NodeWalker.equals(source, target, NodeConfig.DEFAULT);
        }
        return NodeWalker.equals(source, sourceKind, target, targetKind, NodeConfig.DEFAULT);
    }

    // Both owners have already been classified as external objects. Resolve
    // each adapter once for the container rather than redispatching per member.
    private static void _diffExternalObject(List<PatchOperation> operations, PathSegment ps,
                                            Object source, Object target, DiffStrategy strategy) {
        ExternalNode<Object, Object> left = TypeRegistry.registerTypeInfo(source.getClass()).externalNode;
        ExternalNode<Object, Object> right = TypeRegistry.registerTypeInfo(target.getClass()).externalNode;
        left.forEachObject(source, (k, v) -> {
            if (right.containsInObject(target, k)) {
                _diff(operations, ps, k, -1, v, right.getInObject(target, k), strategy);
            } else {
                operations.add(new PatchOperation(PatchOperation.STD_REMOVE,
                        JsonPointer.fromLast(new PathSegment.Name(ps, k)), null, null));
            }
        });
        right.forEachObject(target, (k, v) -> {
            if (!left.containsInObject(source, k)) {
                operations.add(new PatchOperation(PatchOperation.STD_ADD,
                        JsonPointer.fromLast(new PathSegment.Name(ps, k)), v, null));
            }
        });
    }

    private static void _diffExternalIndexed(List<PatchOperation> operations, PathSegment ps,
                                             Object source, Object target, int sourceSize, int targetSize,
                                             DiffStrategy strategy) {
        ExternalNode<Object, Object> left = TypeRegistry.registerTypeInfo(source.getClass()).externalNode;
        ExternalNode<Object, Object> right = TypeRegistry.registerTypeInfo(target.getClass()).externalNode;
        int size = Math.min(sourceSize, targetSize);
        for (int i = 0; i < size; i++) {
            _diff(operations, ps, null, i, left.getInArray(source, i),
                    right.getInArray(target, i), strategy);
        }
        if (targetSize > sourceSize) {
            JsonPointer path = JsonPointer.fromLast(new PathSegment.Append(ps));
            for (int i = sourceSize; i < targetSize; i++) {
                operations.add(new PatchOperation(PatchOperation.STD_ADD, path, right.getInArray(target, i), null));
            }
        }
        for (int i = sourceSize - 1; i >= targetSize; i--) {
            operations.add(new PatchOperation(PatchOperation.STD_REMOVE,
                    JsonPointer.fromLast(new PathSegment.Index(ps, i)), null, null));
        }
    }

    // Handle only explicit property codec contexts. Ordinary objects use the
    // direct recursive traversal, without capturing metadata in their callbacks.
    private static boolean _diffCodecObject(List<PatchOperation> operations, PathSegment ps,
                                            Object source, Object target, DiffStrategy strategy) {
        PojoInfo sourcePojo = _diffPojoInfo(source);
        PojoInfo targetPojo = _diffPojoInfo(target);
        if (!_hasPropertyCodec(sourcePojo) && !_hasPropertyCodec(targetPojo)) return false;
        if (sourcePojo != targetPojo) {
            if (!NodeWalker.equals(source, target, NodeConfig.DEFAULT)) {
                operations.add(new PatchOperation(PatchOperation.STD_REPLACE, JsonPointer.fromLast(ps), target, null));
            }
            return true;
        }
        NodeWalker.forEachObject(source, (k, v) -> {
            PathSegment cps = new PathSegment.Name(ps, k);
            if (NodeWalker.containsInObject(target, k)) {
                Object newTarget = NodeWalker.getInObject(target, k);
                PropertyInfo property = sourcePojo.getPropertyNoAlias(k);
                ValueInfo codec = property == null ? null : property.valueInfo;
                if (codec == null) {
                    _diff(operations, ps, k, -1, v, newTarget, strategy);
                } else {
                    NodeWalker.Access left = new NodeWalker.Access();
                    NodeWalker.Access right = new NodeWalker.Access();
                    NodeMapper.toValueRaw(v, codec, left, NodeConfig.DEFAULT);
                    NodeMapper.toValueRaw(newTarget, codec, right, NodeConfig.DEFAULT);
                    if (!NodeWalker.equals(left.node, left.kind, right.node, right.kind, NodeConfig.DEFAULT)) {
                        operations.add(new PatchOperation(PatchOperation.STD_REPLACE,
                                JsonPointer.fromLast(cps), newTarget, null));
                    }
                }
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
        return true;
    }

    private static PojoInfo _diffPojoInfo(Object node) {
        node = Optionals.unwrapAll(node);
        if (node instanceof Map || node.getClass() == JsonObject.class) return null;
        return TypeRegistry.registerTypeInfo(node.getClass()).pojoInfo;
    }

    private static boolean _hasPropertyCodec(PojoInfo pojo) {
        if (pojo != null) {
            for (PropertyInfo property : pojo.gettableProperties) {
                if (property.valueInfo != null) return true;
            }
        }
        return false;
    }

    private static void _diffIndexed(List<PatchOperation> operations, PathSegment ps, Object source, Object target,
                                     int sourceSize, int targetSize, DiffStrategy strategy) {
        int size = Math.min(sourceSize, targetSize);
        for (int i = 0; i < size; i++) {
            _diff(operations, ps, null, i, NodeWalker.getInArray(source, i), NodeWalker.getInArray(target, i), strategy);
        }
        if (targetSize > sourceSize) {
            PathSegment cps = new PathSegment.Append(ps);
            for (int i = sourceSize; i < targetSize; i++) {
                operations.add(new PatchOperation(PatchOperation.STD_ADD, JsonPointer.fromLast(cps),
                        NodeWalker.getInArray(target, i), null));
            }
        }
        for (int i = sourceSize - 1; i >= targetSize; i--) {
            PathSegment cps = new PathSegment.Index(ps, i);
            operations.add(new PatchOperation(PatchOperation.STD_REMOVE, JsonPointer.fromLast(cps), null, null));
        }
    }

    // Bounded Myers shortest insert/delete search. Snapshot physical children once
    // so even non-random-access lists are traversed linearly during the search.
    // No operation is emitted until the search completes; fallback is clean.
    private static boolean _diffMyers(List<PatchOperation> operations, PathSegment ps, Object source, Object target,
                                      int sourceSize, int targetSize) {
        if ((long) sourceSize + targetSize > MYERS_MAX_ITEMS
                || Math.abs(sourceSize - targetSize) > MYERS_MAX_DISTANCE) return false;
        Object[] left = new Object[sourceSize];
        Object[] right = new Object[targetSize];
        NodeWalker.forEachArray(source, (i, v) -> left[i] = v);
        NodeWalker.forEachArray(target, (i, v) -> right[i] = v);

        int limit = Math.min(MYERS_MAX_DISTANCE, sourceSize + targetSize);
        int offset = limit + 1;
        int[] frontier = new int[2 * limit + 3];
        int[][] trace = new int[limit + 1][];
        int remaining = MYERS_MAX_COMPARISONS;
        for (int d = 0; d <= limit; d++) {
            for (int k = -d; k <= d; k += 2) {
                int x = k == -d || (k != d && frontier[offset + k - 1] < frontier[offset + k + 1])
                        ? frontier[offset + k + 1] : frontier[offset + k - 1] + 1;
                int y = x - k;
                while (x < sourceSize && y < targetSize) {
                    if (remaining-- == 0) return false;
                    if (!NodeWalker.equals(left[x], right[y], NodeConfig.DEFAULT)) break;
                    x++;
                    y++;
                }
                frontier[offset + k] = x;
                if (x >= sourceSize && y >= targetSize) {
                    _emitMyers(operations, ps, left, right, trace, offset, d);
                    return true;
                }
            }
            trace[d] = frontier.clone();
        }
        return false;
    }

    // Backtrack only the edit positions, not every matched element. Consecutive
    // edits form a gap between equal runs; pair replacements inside each gap.
    private static void _emitMyers(List<PatchOperation> operations, PathSegment ps, Object[] left, Object[] right,
                                   int[][] trace, int offset, int distance) {
        if (distance == 0) return;
        int[] xs = new int[distance];
        int[] ys = new int[distance];
        boolean[] inserts = new boolean[distance];
        int x = left.length, y = right.length;
        for (int d = distance; d > 0; d--) {
            int k = x - y;
            int[] prev = trace[d - 1];
            boolean insert = k == -d || (k != d && prev[offset + k - 1] < prev[offset + k + 1]);
            int prevK = insert ? k + 1 : k - 1;
            x = prev[offset + prevK];
            y = x - prevK;
            xs[d - 1] = x;
            ys[d - 1] = y;
            inserts[d - 1] = insert;
        }
        for (int i = 0; i < distance; ) {
            int sx = xs[i], sy = ys[i], ex = sx, ey = sy;
            do {
                if (inserts[i]) ey++;
                else ex++;
                i++;
            } while (i < distance && xs[i] == ex && ys[i] == ey);

            int removed = ex - sx, added = ey - sy;
            int paired = Math.min(removed, added);
            // The prefix before this gap already has its target length, so sy
            // is the index in the evolving document, not in the original array.
            for (int j = 0; j < paired; j++) {
                _diff(operations, ps, null, sy + j,
                        left[sx + j], right[sy + j], DiffStrategy.MYERS);
            }
            for (int j = removed - 1; j >= paired; j--) {
                operations.add(new PatchOperation(PatchOperation.STD_REMOVE,
                        JsonPointer.fromLast(new PathSegment.Index(ps, sy + j)), null, null));
            }
            for (int j = paired; j < added; j++) {
                operations.add(new PatchOperation(PatchOperation.STD_ADD,
                        JsonPointer.fromLast(new PathSegment.Index(ps, sy + j)), right[sy + j], null));
            }
        }
    }

}
