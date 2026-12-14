package org.sjf4j.processor.type;

import org.sjf4j.processor.code.NameAllocator;

import org.sjf4j.processor.code.NameHints;

import org.sjf4j.processor.code.GeneratedNames;

import javax.lang.model.type.TypeMirror;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Names of generated streaming helpers and metadata, assigned once per generated class.
 *
 * <p>Semantic roles are private to the compiler and never become Java
 * identifiers. The shared GeneratedNames allocator guarantees collisions are
 * resolved consistently even for similarly named types and properties.</p>
 */
public final class TypeNames {

    private final GeneratedNames generated;
    private final Map<TypePlan, Map<String, String>> values = new IdentityHashMap<>();
    private final Map<String, String> enums = new LinkedHashMap<>();
    private final Map<String, String> shared = new HashMap<>();
    private final Map<TypeProperty, String> creatorLocals = new IdentityHashMap<>();
    private final Map<TypeProperty, String> pendingFlags = new IdentityHashMap<>();

    public TypeNames(GeneratedNames generated) {
        this.generated = generated;
    }

    public void primaryHelper(TypePlan value, String suggestion) {
        helper(value, "primary", suggestion);
    }

    public String primaryHelper(TypePlan value) {
        return require(value, "helper:primary");
    }

    public String preparedName(TypePlan value, int index) {
        return require(value, "field:prepared:" + index);
    }

    private String require(TypePlan value, String role) {
        Map<String, String> owned = values.get(value);
        String allocated = owned == null ? null : owned.get(role);
        if (allocated == null) {
            throw new IllegalStateException("name not allocated for " + value.type() + ": " + role);
        }
        return allocated;
    }

    public String field(TypePlan value, String role, String suggestion) {
        return name(value, "field:" + role, suggestion, false);
    }

    public String helper(TypePlan value, String role, String suggestion) {
        return name(value, "helper:" + role, suggestion, true);
    }

    private String name(TypePlan value, String role, String suggestion, boolean method) {
        Map<String, String> owned = values.get(value);
        if (owned == null) {
            owned = new LinkedHashMap<>();
            values.put(value, owned);
        }
        String allocated = owned.get(role);
        if (allocated == null) {
            allocated = method ? generated.helperMethod(suggestion) : generated.field(suggestion);
            owned.put(role, allocated);
        }
        return allocated;
    }

    public String enumField(TypeMirror type, String role, String suggestion) {
        return enumName(type, "field:" + role, suggestion, false);
    }

    public String enumHelper(TypeMirror type, String role, String suggestion) {
        return enumName(type, "helper:" + role, suggestion, true);
    }

    private String enumName(TypeMirror type, String role, String suggestion, boolean method) {
        String key = type.toString() + ":" + role;
        String allocated = enums.get(key);
        if (allocated == null) {
            allocated = method ? generated.helperMethod(suggestion) : generated.field(suggestion);
            enums.put(key, allocated);
        }
        return allocated;
    }

    public String sharedField(String suggestion) {
        String key = "field:" + suggestion;
        String allocated = shared.get(key);
        if (allocated == null) {
            allocated = generated.field(suggestion);
            shared.put(key, allocated);
        }
        return allocated;
    }

    public String sharedHelper(String suggestion) {
        String allocated = shared.get(suggestion);
        if (allocated == null) {
            allocated = generated.helperMethod(suggestion);
            shared.put(suggestion, allocated);
        }
        return allocated;
    }

    public NameAllocator propertyLocals(String... reserved) {
        // These package roots can occur in generated static expressions.
        return generated.memberSafeHelperLocals(reserved)
                .reserve("java").reserve("javax").reserve("org").reserve("com")
                .reserve("tools").reserve("jakarta");
    }

    /** Allocate all creator locals before emitting any assignment. */
    public void prepareCreatorLocals(TypePlan value) {
        NameAllocator locals = propertyLocals("parser", "nativeParser", "value", "seen",
                "name", "nameIndex", "expectedNameIndex", "nameMatcher", "prefixNames", "prefixValues",
                "prefixSize", "prefixIndex", "prefixRaw", "prefixValue", "prefixCodec",
                "token", "nameToken", "discriminator", "unknownName", "dynamic");
        for (TypeProperty property : value.properties()) {
            if (property.creatorIndex() < 0 && property.pendingIndex() < 0) continue;
            String hint = NameHints.lowerCamel(property.name());
            creatorLocals.put(property, locals.newName(hint));
        }
        for (TypeProperty property : value.properties()) {
            if (property.pendingIndex() >= 0) {
                pendingFlags.put(property, locals.newName(NameHints.lowerCamel(property.name()) + "Present"));
            }
        }
    }

    public String creatorLocal(TypeProperty property) {
        String name = creatorLocals.get(property);
        if (name == null) throw new IllegalStateException("creator local not allocated: " + property.name());
        return name;
    }

    public String pendingFlag(TypeProperty property) {
        String name = pendingFlags.get(property);
        if (name == null) throw new IllegalStateException("pending flag not allocated: " + property.name());
        return name;
    }

    public static String simpleType(TypeMirror type) {
        return NameHints.simpleType(type);
    }

    public static String fieldType(TypeMirror type) {
        return NameHints.upperSnake(simpleType(type));
    }

    public static String upperSnake(String text) {
        return NameHints.upperSnake(text);
    }

    public static String lowerType(TypeMirror type) {
        return NameHints.lowerCamel(simpleType(type));
    }
}
