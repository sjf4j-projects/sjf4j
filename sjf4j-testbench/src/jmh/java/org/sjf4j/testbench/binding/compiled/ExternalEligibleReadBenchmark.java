package org.sjf4j.testbench.binding.compiled;
import org.sjf4j.annotation.Backend;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonType;
import org.sjf4j.annotation.binding.*;
import org.sjf4j.external.ExternalNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Local recursive external adapter: identical Native-first and Portable semantics. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class ExternalEligibleReadBenchmark {
    @Param({"jackson2", "jackson3", "fastjson2"}) public String backend;
    @Param({"compiled", "portable"}) public String implementation;
    @Param({"root", "envelope"}) public String workload;
    @Param({"string", "bytes"}) public String input;

    private ReaderFunction read;
    @FunctionalInterface interface ReaderFunction { Object read() throws IOException; }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        String raw = "{\"items\":[\"雪\",null,{\"flag\":true},1.25],\"empty\":null}";
        boolean root = workload.equals("root");
        String json = root ? raw : "{\"id\":7,\"tree\":" + raw + ",\"after\":9}";
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        boolean utf8 = input.equals("bytes");
        boolean portable = implementation.equals("portable");
        Methods binder = switch (backend) {
            case "jackson2" -> portable ? CompiledInstances.create(J2Portable.class) : CompiledInstances.create(J2.class);
            case "jackson3" -> portable ? CompiledInstances.create(J3Portable.class) : CompiledInstances.create(J3.class);
            case "fastjson2" -> portable ? CompiledInstances.create(F2Portable.class) : CompiledInstances.create(F2.class);
            default -> throw new IllegalArgumentException(backend);
        };
        read = root ? (utf8 ? () -> binder.tree(bytes) : () -> binder.tree(json))
                : (utf8 ? () -> binder.envelope(bytes) : () -> binder.envelope(json));
        Object result = read.read();
        Tree node;
        if (root) node = (Tree) result;
        else {
            Envelope e = (Envelope) result;
            if (e.id != 7 || e.after != 9) throw new IllegalStateException("envelope differs");
            node = e.tree;
        }
        Map<?, ?> map = (Map<?, ?>) node.raw;
        List<?> list = (List<?>) ((Tree) map.get("items")).raw;
        if (!map.containsKey("empty") || map.get("empty") != null || list.size() != 4
                || !"雪".equals(((Tree) list.get(0)).raw) || list.get(1) != null
                || !Boolean.TRUE.equals(((Tree) ((Map<?, ?>) ((Tree) list.get(2)).raw).get("flag")).raw)
                || !new java.math.BigDecimal("1.25").equals(((Tree) list.get(3)).raw)) {
            throw new IllegalStateException("tree differs");
        }
    }

    @Benchmark public Object read() throws IOException { return read.read(); }

    // A concrete node below the adapter root keeps the required cast valid
    // in both the baseline and candidate generated code under -Werror.
    public static class TreeBase {
        public final Object raw;
        protected TreeBase(Object raw) { this.raw = raw; }
    }
    public static final class Tree extends TreeBase {
        public Tree(Object raw) { super(raw); }
    }

    public static final class Envelope {
        public int id;
        public Tree tree;
        public int after;
    }

    public interface Methods {
        ExternalNode<TreeBase, Tree> TREE = new ExternalNode<TreeBase, Tree>() {
            @Override
            public Class<TreeBase> nodeType() { return TreeBase.class; }
            @Override
            public Class<Tree> childType() { return Tree.class; }
            @Override
            public JsonType jsonType(TreeBase node) { return JsonType.of(node.raw); }
            @Override
            public TreeBase createValueNode(Object value) { return new Tree(value); }
            @Override
            public TreeBase createObjectNode(Class<?> type) { return new Tree(new LinkedHashMap<String, Tree>()); }
            @Override
            public TreeBase createArrayNode(Class<?> type) { return new Tree(new ArrayList<Tree>()); }
            @SuppressWarnings("unchecked")
            @Override
            public Tree putInObject(TreeBase node, String key, Object value) {
                return ((Map<String, Tree>) node.raw).put(key, (Tree) value);
            }
            @SuppressWarnings("unchecked")
            @Override
            public void addInArray(TreeBase node, Object value) { ((List<Tree>) node.raw).add((Tree) value); }
        };
        @Read Tree tree(String json) throws IOException;
        @Read Tree tree(byte[] json) throws IOException;
        @Read Envelope envelope(String json) throws IOException;
        @Read Envelope envelope(byte[] json) throws IOException;
    }
    @CompiledBinder(backend = Backend.JACKSON2, exactNumbers = true) public interface J2 extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON2, exactNumbers = true, implementation = Implementation.PORTABLE) public interface J2Portable extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON3, exactNumbers = true) public interface J3 extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON3, exactNumbers = true, implementation = Implementation.PORTABLE) public interface J3Portable extends Methods {}
    @CompiledBinder(backend = Backend.FASTJSON2, exactNumbers = true) public interface F2 extends Methods {}
    @CompiledBinder(backend = Backend.FASTJSON2, exactNumbers = true, implementation = Implementation.PORTABLE) public interface F2Portable extends Methods {}
}
