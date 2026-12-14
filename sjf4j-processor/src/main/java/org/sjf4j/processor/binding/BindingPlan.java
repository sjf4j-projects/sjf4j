package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;

import org.sjf4j.processor.method.ResolvedMethod;
import org.sjf4j.util.Asserts;

import javax.lang.model.type.TypeMirror;

/** An analyzed @CompiledBinder operation before recursive value compilation. */
final class BindingPlan {

    enum WriteOutput {
        STRING,
        BYTES,
        OUTPUT_STREAM,
        WRITER
    }

    private final ResolvedMethod method;
    private final TypePlan.Direction direction;
    private final TypeMirror valueType;
    private final WriteOutput writeOutput;

    private BindingPlan(ResolvedMethod method, TypePlan.Direction direction, TypeMirror valueType,
                        WriteOutput writeOutput) {
        this.method = Asserts.notNull(method, "method");
        this.direction = Asserts.notNull(direction, "direction");
        this.valueType = Asserts.notNull(valueType, "valueType");
        this.writeOutput = writeOutput;
    }

    static BindingPlan readFrom(ResolvedMethod method, TypeMirror valueType) {
        return new BindingPlan(method, TypePlan.Direction.READ_FROM, valueType, null);
    }

    static BindingPlan writeTo(ResolvedMethod method, TypeMirror valueType, WriteOutput output) {
        return new BindingPlan(method, TypePlan.Direction.WRITE_TO, valueType,
                Asserts.notNull(output, "output"));
    }

    ResolvedMethod method() {
        return method;
    }

    TypePlan.Direction direction() {
        return direction;
    }

    TypeMirror valueType() {
        return valueType;
    }

    WriteOutput writeOutput() {
        return writeOutput;
    }
}
