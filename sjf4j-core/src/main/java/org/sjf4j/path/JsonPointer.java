package org.sjf4j.path;


import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.annotation.node.ValueCopy;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.exception.NodeException;
import org.sjf4j.util.Asserts;

import java.util.Arrays;

/**
 * JSON Pointer wrapper for JSON Patch paths and single-location OBNT access.
 *
 * <p>This class is a restricted {@link JsonPath}. It accepts the empty root
 * pointer and slash-delimited tokens with RFC 6901 escaping. Nonnegative
 * 32-bit integer tokens select an array index for array node parents and
 * retain their token as an object key for object node parents. Likewise,
 * the terminal {@code -} selects an object member named {@code "-"} or the
 * append position after an array's last element. Array append positions are
 * only writable, not readable. Nonterminal {@code -} tokens are object names.
 */
@NodeValue
public class JsonPointer extends JsonPath {

    /**
     * Creates a pointer by copying another pointer.
     */
    protected JsonPointer(JsonPointer pointer) {
        super(pointer);
    }

    /**
     * Creates a pointer from raw expression and parsed segments.
     */
    protected JsonPointer(String raw, PathSegment[] segments) {
        super(raw, _validateSegments(segments));
    }

    // Internally parsed or derived segments are already valid.
    private JsonPointer(String raw, PathSegment[] segments, boolean trusted) {
        super(raw, segments);
    }

    private static PathSegment[] _validateSegments(PathSegment[] segments) {
        if (segments == null || segments.length == 0 || segments[0] != PathSegment.Root.INSTANCE) {
            throw new NodeException("JSON Pointer must start with the root segment");
        }
        for (int i = 1; i < segments.length; i++) {
            PathSegment segment = segments[i];
            if (segment == null || segment.parent() != segments[i - 1]) {
                throw new NodeException("invalid JSON Pointer segment chain");
            }
            _validateSegment(segment, i == segments.length - 1);
        }
        return segments;
    }

    private static void _validateSegment(PathSegment segment, boolean terminal) {
        if (segment instanceof PathSegment.Name) {
            if (((PathSegment.Name) segment).name == null) {
                throw new NodeException("JSON Pointer name must not be null");
            }
        } else if (segment instanceof PathSegment.Index) {
            PathSegment.Index index = (PathSegment.Index) segment;
            if (index.index < 0 || (index.pointerRaw != null
                    && !Integer.toString(index.index).equals(index.pointerRaw))) {
                throw new NodeException("invalid JSON Pointer index");
            }
        } else if (segment instanceof PathSegment.Append) {
            String token = ((PathSegment.Append) segment).pointerRaw;
            if (!terminal || (token != null && !"-".equals(token))) {
                throw new NodeException("invalid JSON Pointer append segment");
            }
        } else {
            throw new NodeException("unsupported JSON Pointer segment: " + segment.getClass().getName());
        }
    }

    /**
     * Parses the supported JSON Pointer subset. A {@code null} expression maps
     * to {@code null}; the empty string denotes root; every non-root expression
     * must start with {@code /}. Unlike {@link JsonPath#parse(String)}, this
     * method does not trim the expression, since whitespace can be part of a token.
     */
    @RawToValue
    public static JsonPointer parse(String expr) {
        if (expr == null) return null;

        PathSegment[] segments;
        if (expr.isEmpty()) {
            segments = new PathSegment[]{PathSegment.Root.INSTANCE};
        } else if (expr.startsWith("/")) {
            segments = PathSyntax.parsePointer(expr);
        } else {
            throw new NodeException("invalid JSON Pointer expression '" + expr + "': must start with '/'");
        }
        return new JsonPointer(expr, segments, true);
    }

    /**
     * Creates a pointer from the last segment in a chain.
     */
    public static JsonPointer fromLast(PathSegment lastSegment) {
        Asserts.notNull(lastSegment, "lastSegment");
        // Validate while counting the chain, rather than rescanning the array.
        int size = 1;
        for (PathSegment p = lastSegment; p != PathSegment.Root.INSTANCE; p = p.parent()) {
            if (p == null) throw new NodeException("JSON Pointer must start with the root segment");
            _validateSegment(p, p == lastSegment);
            size++;
        }
        PathSegment[] segments = new PathSegment[size];
        int idx = size - 1;
        for (PathSegment p = lastSegment; p != null; p = p.parent()) {
            segments[idx--] = p;
        }
        return new JsonPointer(null, segments, true);
    }

    /**
     * Returns parent pointer, or {@code null} when this pointer is root.
     */
    public JsonPointer parent() {
        if (segments.length <= 1) return null;
        PathSegment[] parentSegs = new PathSegment[segments.length - 1];
        System.arraycopy(segments, 0, parentSegs, 0, parentSegs.length);
        PathSegment last = parentSegs[parentSegs.length - 1];
        if (last instanceof PathSegment.Name && "-".equals(((PathSegment.Name) last).name)) {
            parentSegs[parentSegs.length - 1] = new PathSegment.Append(last.parent(), "-");
        }
        return new JsonPointer(null, parentSegs, true);
    }

    /**
     * Returns true when this pointer ends with append token {@code /-}.
     */
    public boolean isAppend() {
        if (segments.length <= 1) return false;
        return segments[segments.length - 1] instanceof PathSegment.Append;
    }

    /**
     * Returns a child pointer with one nonnegative array index segment appended.
     * An append-only segment cannot be used as an intermediate parent.
     */
    public JsonPointer childIndex(int index) {
        if (index < 0 || isAppend()) {
            throw new NodeException("invalid JSON Pointer child index or append parent");
        }
        PathSegment[] childSegs = Arrays.copyOf(segments, segments.length + 1);
        PathSegment parent = segments[segments.length - 1];
        childSegs[segments.length] = new PathSegment.Index(parent, index);
        return new JsonPointer(null, childSegs, true);
    }


    /**
     * Compares segment types and tokens rather than only the RFC 6901 text.
     * Pointers built via {@link #fromLast(PathSegment)} retain their segment
     * types: {@code Name("0")} and {@code Index(0)} remain distinct even
     * though both serialize to {@code /0}. The {@code Name("-")} and
     * {@code Append("-")} forms are intentionally treated as equivalent.
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || obj.getClass() != this.getClass()) return false;
        JsonPointer other = (JsonPointer) obj;
        if (segments.length != other.segments.length) return false;
        for (int i = 0; i < segments.length; i++) {
            PathSegment a = segments[i];
            PathSegment b = other.segments[i];
            // A nonterminal "-" is Name and a terminal "-" is Append.
            // They identify the same RFC 6901 token after parent() truncation.
            if (a.getClass() != b.getClass()) {
                if (a instanceof PathSegment.Append && b instanceof PathSegment.Name
                        && "-".equals(((PathSegment.Name) b).name)) continue;
                if (b instanceof PathSegment.Append && a instanceof PathSegment.Name
                        && "-".equals(((PathSegment.Name) a).name)) continue;
                return false;
            }
            if (a instanceof PathSegment.Name) {
                if (!((PathSegment.Name) a).name.equals(((PathSegment.Name) b).name)) return false;
            } else if (a instanceof PathSegment.Index) {
                PathSegment.Index ai = (PathSegment.Index) a;
                PathSegment.Index bi = (PathSegment.Index) b;
                String at = ai.pointerRaw != null ? ai.pointerRaw : Integer.toString(ai.index);
                String bt = bi.pointerRaw != null ? bi.pointerRaw : Integer.toString(bi.index);
                if (!at.equals(bt)) return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int hash = 1;
        for (PathSegment seg : segments) {
            int segHash = (seg instanceof PathSegment.Append
                    ? PathSegment.Name.class : seg.getClass()).hashCode();
            if (seg instanceof PathSegment.Append) {
                segHash = 31 * segHash + "-".hashCode();
            } else if (seg instanceof PathSegment.Name) {
                segHash = 31 * segHash + ((PathSegment.Name) seg).name.hashCode();
            } else if (seg instanceof PathSegment.Index) {
                PathSegment.Index index = (PathSegment.Index) seg;
                String token = index.pointerRaw != null ? index.pointerRaw : Integer.toString(index.index);
                segHash = 31 * segHash + token.hashCode();
            }
            hash = 31 * hash + segHash;
        }
        return hash;
    }
    
    /**
     * Returns this pointer as an RFC 6901 expression.
     */
    @ValueToRaw
    @Override
    public String toExpr() {
        return toPointerExpr();
    }

    /**
     * Returns this pointer as an RFC 6901 expression.
     */
    @Override
    public String toString() {
        return toPointerExpr();
    }

    /**
     * Returns a copy of this pointer.
     */
    @ValueCopy
    public JsonPointer copy() {
        return new JsonPointer(this);
    }

}
