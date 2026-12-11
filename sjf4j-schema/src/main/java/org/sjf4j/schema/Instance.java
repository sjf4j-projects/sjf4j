package org.sjf4j.schema;

import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.exception.NodeException;
import org.sjf4j.NodeKind;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.LazyTypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.path.PathSegment;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Runtime wrapper around the representation validated by a schema, with cached
 * type metadata.
 * <p>
 * Also carries mutable per-validation state such as evaluated-location marks
 * and recursion-detection stack. Instances are validation-scoped and not
 * thread-safe. The original node is preserved; a {@code @NodeValue} instance's
 * encoded representation is available through {@link #raw()}. Native Optional
 * layers are transparent to evaluation without replacing the original node.
 * Structural schema keywords never descend into a logical value node, even
 * when its raw encoding is a Map/List.
 */
public final class Instance {
    private Object node;
    private Object raw;
    private NodeKind kind;
    // Lazily cached for POJO, JOJO, and external object traversal.
    private TypeInfo typeInfo;

    private Map<Object, Instance> subInstanceCache;
    private Instance pathParent;
    private String pathKey;
    private int pathIndex;
    private boolean pathByIndex;

    // runtime state
    private Deque<EvaluationBits> evaluatedStack;
    // Active references for this instance only; the common single-ref case
    // needs no stack allocation.
    private SchemaPlan firstActiveRef;
    private Deque<SchemaPlan> nestedActiveRefs;


    private Instance(Object node, Object raw, NodeKind kind) {
        this.node = node;
        this.raw = raw;
        this.kind = kind;
    }

    /** Returns the original Java node, including any Optional layers. */
    public Object node() {
        return node;
    }

    /** Returns the evaluation value after Optional unwrapping and any value codec conversion. */
    public Object raw() {
        return raw;
    }

    /** Returns the JSON-semantic shape of the evaluated representation. */
    public JsonType jsonType() {
        return kind.jsonType();
    }

    /** Returns the logical representation selected by ValueRaw conversion. */
    public NodeKind kind() {
        return kind;
    }

    /** Resolves object-binding metadata at most once for this instance. */
    TypeInfo typeInfo() {
        TypeInfo info = typeInfo;
        if (info == null) {
            info = TypeRegistry.registerTypeInfo(raw.getClass());
            typeInfo = info;
        }
        return info;
    }

    Instance reuse(Object node, Object raw, NodeKind kind) {
        this.node = node;
        this.raw = raw;
        this.kind = kind;
        this.typeInfo = null;
        return reset();
    }

    /**
     * Resets mutable validation state for wrapper reuse.
     * <p>
     * Node/type metadata is preserved.
     */
    Instance reset() {
        this.evaluatedStack = null;
        this.firstActiveRef = null;
        this.nestedActiveRefs = null;
        return this;
    }

    private Instance bindPathKey(Instance pathParent, String pathKey) {
        this.pathParent = pathParent;
        this.pathKey = pathKey;
        this.pathByIndex = false;
        return this;
    }

    private Instance bindPathIndex(Instance pathParent, int pathIndex) {
        this.pathParent = pathParent;
        this.pathIndex = pathIndex;
        this.pathByIndex = true;
        return this;
    }

    PathSegment materializePath() {
        if (pathParent == null) return PathSegment.Root.INSTANCE;
        PathSegment parentPs = pathParent.materializePath();
        return pathByIndex ? new PathSegment.Index(parentPs, pathIndex) : new PathSegment.Name(parentPs, pathKey);
    }

    static Instance infer(Object node) {
        return infer(node, null, null, false);
    }

    static Instance infer(Object node, ValidationContext ctx) {
        return infer(node, null, ctx, false);
    }

    static Instance inferLeaf(Object node, ValidationContext ctx) {
        return infer(node, null, ctx, true);
    }

    /** Plain nodes need no ValueRaw conversion or temporary access holder. */
    private static Instance infer(Object node, PropertyInfo property, ValidationContext ctx,
                                  boolean reuseLeaf) {
        if (node == null) return plain(null, NodeKind.VALUE_NULL, ctx, reuseLeaf);
        if (property != null && property.valueInfo != null) {
            return encode(node, property.valueInfo);
        }
        Class<?> clazz = node.getClass();
        NodeKind kind = NodeKind.plainOf(clazz);
        if (kind == NodeKind.UNKNOWN) return inferManaged(node, clazz, property, ctx, reuseLeaf);
        return plain(node, kind, ctx, reuseLeaf);
    }

    private static Instance plain(Object node, NodeKind kind, ValidationContext ctx, boolean reuseLeaf) {
        if (reuseLeaf && ctx != null && kind.jsonType().isValue()) {
            return ctx.reusedLeaf().reuse(node, node, kind);
        }
        return new Instance(node, node, kind);
    }

    /** Managed classification and codec selection use the cached type metadata. */
    private static Instance inferManaged(Object node, Class<?> clazz, PropertyInfo property,
                                         ValidationContext ctx, boolean reuseLeaf) {
        LazyTypeInfo declared = property == null ? null : property.typeInfo;
        TypeInfo ti = declared != null && declared.clazz == clazz
                ? declared.get() : TypeRegistry.registerTypeInfo(clazz);
        if (ti.valueSet != null) return encode(node, ti.valueSet.defaultInfo);
        if (ti.oneOfInfo != null) return new Instance(node, node, NodeKind.UNKNOWN);
        if (ti.externalNode != null) {
            NodeKind kind = ti.externalNode.nodeKind(node);
            Instance result = plain(node, kind, ctx, reuseLeaf);
            if (kind.jsonType() == JsonType.OBJECT) result.typeInfo = ti;
            return result;
        }
        if (ti.pojoInfo != null) {
            Instance result = new Instance(node, node, NodeKind.OBJECT_POJO);
            result.typeInfo = ti;
            return result;
        }
        if (ti.optionalKind != null) return inferOptional(node, ctx, reuseLeaf);
        return new Instance(node, node, NodeKind.UNKNOWN);
    }

    private static Instance encode(Object node, ValueInfo codec) {
        return new Instance(node, NodeMapper.toValueRaw(node, codec, null, NodeConfig.DEFAULT),
                NodeKind.ofCodec(codec.rawJsonType));
    }

    /** Optional contents have no fixed kind; only this path needs projection scratch. */
    private static Instance inferOptional(Object node, ValidationContext ctx, boolean reuseLeaf) {
        NodeWalker.Access access = ctx == null ? new NodeWalker.Access() : ctx.valueAccess();
        Object raw = NodeMapper.toValueRaw(node, null, access, NodeConfig.DEFAULT);
        NodeKind kind = access.kind;
        if (reuseLeaf && ctx != null && kind.jsonType().isValue() && !kind.isValueCodec()) {
            return ctx.reusedLeaf().reuse(node, raw, kind);
        }
        return new Instance(node, raw, kind);
    }

    /**
     * Marks one property/item index as evaluated.
     */
    void markEvaluated(int propIdx) {
        if (evaluatedStack == null) return;
        EvaluationBits evaluated = evaluatedStack.peek();
        if (evaluated == null) return;
        evaluated.set(propIdx);
    }
    
    /**
     * Marks a range of property/item indexes as evaluated.
     */
    void markEvaluated(int fromIdx, int toIdx) {
        if (evaluatedStack == null) return;
        EvaluationBits evaluated = evaluatedStack.peek();
        if (evaluated == null) return;
        evaluated.set(fromIdx, toIdx);
    }

    /**
     * Initializes evaluated tracking with a fresh frame.
     * <p>
     * Called only when unevaluated* keywords are present.
     */
    void createEvaluated() {
        if (evaluatedStack == null) evaluatedStack = new ArrayDeque<>();
        evaluatedStack.push(new EvaluationBits());
    }

    /**
     * Pushes an empty evaluated frame.
     */
    void pushEvaluated() {
        if (evaluatedStack == null) return;
        evaluatedStack.push(new EvaluationBits());
    }

    /**
     * Pushes an existing evaluated frame.
     */
    void pushEvaluated(EvaluationBits evaluated) {
        if (evaluatedStack == null) return;
        evaluatedStack.push(evaluated);
    }

    /**
     * Pops the current evaluated frame.
     */
    EvaluationBits popEvaluated() {
        if (evaluatedStack == null || evaluatedStack.isEmpty()) return null;
        return evaluatedStack.pop();
    }

    /**
     * Returns the current evaluated frame.
     */
    EvaluationBits peekEvaluated() {
        if (evaluatedStack == null || evaluatedStack.isEmpty()) return null;
        return evaluatedStack.peek();
    }

    /**
     * Merges all evaluated frames into one EvaluationBits snapshot.
     */
    EvaluationBits mergedEvaluated() {
        EvaluationBits merged = new EvaluationBits();
        if (evaluatedStack != null) {
            for (EvaluationBits bs : evaluatedStack) merged.or(bs);
        }
        return merged;
    }

    /**
     * Returns child instance for an object key.
     * <p>
     * Encoded children are cached by key to avoid repeated value-binding encoding.
     */
    Instance inferSubByKey(String key, Object subNode, PropertyInfo property, ValidationContext ctx) {
        if (jsonType() != JsonType.OBJECT)
            throw new NodeException("Type mismatch: inferSubByKey() requires OBJECT node, but was " + jsonType());
        if (subInstanceCache != null) {
            Instance subInstance = subInstanceCache.get(key);
            if (subInstance != null) return subInstance.reset();
        }

        Instance subInstance = infer(subNode, property, ctx, true).bindPathKey(this, key);
        if (subInstance != ctx.reusedLeaf() && subInstance.kind.isValueCodec()) {
            if (subInstanceCache == null) subInstanceCache = new HashMap<>();
            subInstanceCache.put(key, subInstance);
        }
        return subInstance;
    }

    /**
     * Returns child instance for an array index.
     * <p>
     * Encoded children are cached by index key to avoid repeated encoding.
     */
    Instance inferSubByIndex(int idx, Object subNode, ValidationContext ctx) {
        if (jsonType() != JsonType.ARRAY)
            throw new NodeException("Type mismatch: inferSubByIndex() requires ARRAY node, but was " + jsonType());
        if (subInstanceCache != null) {
            Instance subInstance = subInstanceCache.get(idx);
            if (subInstance != null) return subInstance.reset();
        }

        Instance subInstance = inferLeaf(subNode, ctx).bindPathIndex(this, idx);
        if (subInstance != ctx.reusedLeaf() && subInstance.kind.isValueCodec()) {
            if (subInstanceCache == null) subInstanceCache = new HashMap<>();
            subInstanceCache.put(idx, subInstance);
        }
        return subInstance;
    }


    /**
     * Checks only the active reference chain for this instance. Sequential
     * references to the same plan are valid; nested references to an active
     * plan without advancing to a child instance are cyclic.
     */
    void enterRef(SchemaPlan plan, PathSegment keywordPs) {
        if (firstActiveRef == null) {
            firstActiveRef = plan;
            return;
        }
        if (firstActiveRef == plan || (nestedActiveRefs != null && nestedActiveRefs.contains(plan))) {
            throw new NodeException(SchemaUtil.formatSchemaLine(SchemaUtil.Code.SCHEMA_RESOLVE,
                    "cyclic schema reference detected", keywordPs, plan.resourceUri));
        }
        if (nestedActiveRefs == null) nestedActiveRefs = new ArrayDeque<>();
        nestedActiveRefs.push(plan);
    }

    /** Leaves the reference entered by the matching enterRef call. */
    void leaveRef() {
        if (nestedActiveRefs != null && !nestedActiveRefs.isEmpty()) {
            nestedActiveRefs.pop();
        } else {
            firstActiveRef = null;
        }
    }

}
