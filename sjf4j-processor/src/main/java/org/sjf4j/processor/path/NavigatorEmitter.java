package org.sjf4j.processor.path;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

/** Contributes already compiled navigator methods to the generated class. */
final class NavigatorEmitter {
    private final PathEmitter path;
    private final FindEmitter find;
    private final InputPathEmitter input;

    NavigatorEmitter(CompilationContext context, String engine, TypeNames names, boolean earlyTerminate) {
        this.path = new PathEmitter(context);
        this.find = new FindEmitter(context, engine);
        this.input = new InputPathEmitter(context, names, earlyTerminate, find);
    }

    void emitInputHelper(TypePlan value, GeneratedClass generated) {
        input.emitHelper(value, generated);
    }

    void emit(NavigatorCompiler.CompiledMethod method, GeneratedClass generated) {
        if (method.path != null) {
            path.emit(method.path, generated);
        } else if (method.find != null) {
            find.emit(method.find, generated);
        } else if (method.input != null) {
            input.emit(method.input, generated);
        } else {
            throw new AssertionError("empty compiled navigator method");
        }
    }
}
