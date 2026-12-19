package org.sjf4j.schema;

import org.sjf4j.JsonType;
import org.sjf4j.exception.NodeException;
import org.sjf4j.NodeKind;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.meta.PojoInfo;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.meta.LazyTypeInfo;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.path.PathSegment;
import org.sjf4j.util.Optionals;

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
    private ObjectProjection projection;
    private boolean projectionInitialized;
    private SchemaPlan projectionPlan;
    private SchemaNullability.Scope projectionScope;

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

    void initializeProjection(SchemaPlan scope) {
        if (projectionInitialized) return;
        projectionInitialized = true;
        projectionPlan = scope;
        if (kind != NodeKind.OBJECT_POJO && kind != NodeKind.OBJECT_JOJO) return;
        PojoInfo pojo = typeInfo().pojoInfo;
        if (pojo != null) projection = ObjectProjection.of(projectionScope().projection(), raw, pojo);
    }

    /** Resolve only for POJO/JOJO descendants; raw Map/List input never builds scopes. */
    private SchemaNullability.Scope projectionScope() {
        if (projectionScope == null) {
            if (pathParent == null) projectionScope = SchemaNullability.Scope.of(projectionPlan);
            else {
                SchemaNullability.Scope parent = pathParent.projectionScope();
                projectionScope = pathByIndex ? parent.item(pathIndex) : parent.member(pathKey);
            }
        }
        return projectionScope;
    }

    boolean containsProperty(int index) {
        return projection == null || projection.contains(index);
    }

    boolean containsProperty(String name) {
        if (projection != null) {
            int index = 0;
            for (PropertyInfo property : typeInfo().pojoInfo.gettableProperties) {
                if (property.name.equals(name)) return projection.contains(index);
                index++;
            }
        }
        return NodeWalker.containsInObject(raw, name);
    }

    int objectSize() {
        int size = NodeWalker.sizeInObject(raw);
        return projection == null ? size : projection.size(size);
    }

    Instance reuse(Object node, Object raw, NodeKind kind) {
        this.node = node;
        this.raw = raw;
        this.kind = kind;
        this.typeInfo = null;
        this.projection = null;
        this.projectionInitialized = false;
        this.projectionPlan = null;
        this.projectionScope = null;
        this.pathParent = null;
        this.pathKey = null;
        this.pathByIndex = false;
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
        return infer(node, null);
    }

    static Instance infer(Object node, Instance reusedLeaf) {
        return infer(node, null, reusedLeaf);
    }

    /** Plain nodes need no ValueRaw conversion. */
    private static Instance infer(Object node, PropertyInfo property, Instance reusedLeaf) {
        Class<?> clazz = node == null ? null : node.getClass();
        NodeKind kind = clazz == null ? NodeKind.VALUE_NULL : NodeKind.plainOf(clazz);
        if (property != null && property.valueInfo != null && node != null) {
            ValueInfo codec = property.valueInfo;
            return new Instance(node, codec.valueToRaw(node), codec.nodeKind);
        }
        TypeInfo ti = null;
        if (kind == NodeKind.UNKNOWN) {
            LazyTypeInfo declared = property == null ? null : property.typeInfo;
            ti = declared != null && declared.clazz == clazz
                    ? declared.get() : TypeRegistry.registerTypeInfo(clazz);
            if (ti.valueSet != null) {
                ValueInfo codec = ti.valueSet.defaultInfo;
                return new Instance(node, codec.valueToRaw(node), codec.nodeKind);
            } else if (ti.oneOfInfo != null) {
                kind = NodeKind.UNKNOWN;
            } else if (ti.externalNode != null) {
                kind = ti.externalNode.nodeKind(node);
            } else if (ti.pojoInfo != null) {
                kind = NodeKind.OBJECT_POJO;
            } else if (ti.optionalKind != null) {
                Instance instance = infer(Optionals.unwrapAll(node), reusedLeaf);
                instance.node = node;
                return instance;
            }
        }
        if (reusedLeaf != null && kind.jsonType().isValue()) {
            return reusedLeaf.reuse(node, node, kind);
        }
        Instance result = new Instance(node, node, kind);
        result.typeInfo = ti;
        return result;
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
    Instance inferSubByKey(String key, Object subNode, PropertyInfo property, Instance reusedLeaf) {
        if (jsonType() != JsonType.OBJECT)
            throw new NodeException("Type mismatch: inferSubByKey() requires OBJECT node, but was " + jsonType());
        if (subInstanceCache != null) {
            Instance subInstance = subInstanceCache.get(key);
            if (subInstance != null) return subInstance.reset();
        }

        Instance subInstance = infer(subNode, property, reusedLeaf).bindPathKey(this, key);
        if (subInstance != reusedLeaf && subInstance.kind.isValueCodec()) {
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
    Instance inferSubByIndex(int idx, Object subNode, Instance reusedLeaf) {
        if (jsonType() != JsonType.ARRAY)
            throw new NodeException("Type mismatch: inferSubByIndex() requires ARRAY node, but was " + jsonType());
        if (subInstanceCache != null) {
            Instance subInstance = subInstanceCache.get(idx);
            if (subInstance != null) return subInstance.reset();
        }

        Instance subInstance = infer(subNode, reusedLeaf).bindPathIndex(this, idx);
        if (subInstance != reusedLeaf && subInstance.kind.isValueCodec()) {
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

