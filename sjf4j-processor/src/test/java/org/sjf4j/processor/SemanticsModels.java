package org.sjf4j.processor;

import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;

import java.util.List;

/** Shared semantic models, independent of a particular Compiled API. */
public final class SemanticsModels {

    private SemanticsModels() {}

    public static final class Row {
        public int id;
        public String name;
    }

    public static final class RowCopy {
        public int id;
        public String name;
    }

    @OneOf(discriminatorPath = "$.kind", cases = @OneOfCase(type = Named.class, when = "named"))
    public interface PathChoice {}

    @OneOf(discriminatorKey = "kind", cases = @OneOfCase(type = Named.class, when = "named"))
    public interface KeyChoice {}

    public static final class Named implements PathChoice, KeyChoice {
        public String kind;
        public String name;
    }

    public static final class Envelope {
        public Row row;
        public List<Row> rows;
        public Object extra;
        @OneOf(cases = {@OneOfCase(type = String.class), @OneOfCase(type = Row.class)})
        public Object shape;
        public PathChoice selected;
        public int after;
    }
}
