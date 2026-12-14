package org.sjf4j.processor.type;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.JavaWriter;

/** Shared source expressions for resolved OneOf metadata. */
public final class OneOfEmitter {

    private OneOfEmitter() {
    }

    public static String infoSource(CompilationContext context, TypePlan value) {
        return value.oneOfCreatorIndex() >= 0
                ? "org.sjf4j.meta.TypeRegistry.requireRegisteredPojoInfo("
                        + value.oneOfOwner() + ".class).creatorInfo.argOneOfInfos["
                        + value.oneOfCreatorIndex() + "]"
                : value.oneOfOwner() == null
                ? "org.sjf4j.meta.TypeRegistry.registerTypeInfo("
                        + context.typeUtils.erasure(value.type()) + ".class).oneOfInfo"
                : "org.sjf4j.meta.TypeRegistry.requireRegisteredPojoInfo("
                        + value.oneOfOwner() + ".class).propertyLookup.get("
                        + JavaWriter.stringLiteral(value.oneOfProperty()) + ").oneOfInfo";
    }
}
