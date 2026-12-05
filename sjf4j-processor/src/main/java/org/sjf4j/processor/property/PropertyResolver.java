package org.sjf4j.processor.property;

import org.sjf4j.annotation.node.NodeIgnore;
import org.sjf4j.annotation.node.NodeObject;
import org.sjf4j.annotation.node.PropertyStrategy;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.processor.annotation.NodeAnnotations;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.util.Asserts;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.annotation.processing.Messager;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Resolves node-facing Java object properties with getter/field and
 * setter/field access.
 */
public final class PropertyResolver {

    private static final String JSON_OBJECT = "org.sjf4j.JsonObject";
    private static final String JSON_CONTAINER = "org.sjf4j.JsonContainer";
    private static final String JAVA_OBJECT = "java.lang.Object";

    private final Types typeUtils;
    private final Elements elements;
    private final Messager messager;
    private final TypeSystem types;
    private final NodeAnnotations annotations;

    private final Map<String, Map<String, Property>> cache = new HashMap<>();

    public PropertyResolver(Types typeUtils, Elements elements, Messager messager,
                            TypeSystem types, NodeAnnotations annotations) {

        this.typeUtils = Asserts.notNull(typeUtils, "typeUtils");
        this.elements = Asserts.notNull(elements, "elements");
        this.messager = Asserts.notNull(messager, "messager");
        this.types = Asserts.notNull(types, "types");
        this.annotations = Asserts.notNull(annotations, "annotations");
    }

    /**
     * Resolves all node-facing properties of a POJO or JOJO.
     */
    public Map<String, Property> resolve(TypeMirror owner) {
        owner = types.concrete(owner);

        if (!(owner instanceof DeclaredType)) return Collections.emptyMap();

        CompiledNodeKind kind = types.nodeKind(owner);
        if (kind != CompiledNodeKind.OBJECT_POJO && kind != CompiledNodeKind.OBJECT_JOJO) return Collections.emptyMap();

        TypeElement type = types.typeElement(owner);
        if (type == null) return Collections.emptyMap();

        String cacheKey = owner.toString();
        Map<String, Property> cached = cache.get(cacheKey);
        if (cached != null) return cached;

        DeclaredType declaredOwner = (DeclaredType) owner;
        boolean jojo = kind == CompiledNodeKind.OBJECT_JOJO;

        Map<String, Builder> builders = new LinkedHashMap<>();

        // Runtime POJO metadata groups a field and its JavaBean getter into
        // one property family. Carry the field's @NodeProperty metadata to
        // its public getter, even when the backing field is private.
        Map<String, VariableElement> annotatedFields = new LinkedHashMap<>();
        for (Element member : elements.getAllMembers(type)) {
            if (member.getKind() == ElementKind.FIELD
                    && member.getAnnotation(NodeProperty.class) != null
                    && !member.getModifiers().contains(Modifier.STATIC)
                    && !member.getModifiers().contains(Modifier.TRANSIENT)
                    && !ignored(member, member.asType())) {
                annotatedFields.putIfAbsent(member.getSimpleName().toString(), (VariableElement) member);
            }
        }

        for (Element member : elements.getAllMembers(type)) {
            if (jojo && isJsonBaseMember(member)) continue;

            Set<Modifier> modifiers = member.getModifiers();

            if (!modifiers.contains(Modifier.PUBLIC)
                    || modifiers.contains(Modifier.STATIC)) {
                continue;
            }

            if (member.getKind() == ElementKind.FIELD) {
                if (!modifiers.contains(Modifier.TRANSIENT) && !ignored(member, member.asType())) {
                    addField(builders, type, declaredOwner, (VariableElement) member);
                }
            } else if (member.getKind() == ElementKind.METHOD) {
                addMethod(builders, type, declaredOwner, (ExecutableElement) member, annotatedFields);
            }
        }

        Map<String, Property> result = new LinkedHashMap<>(builders.size());

        for (Map.Entry<String, Builder> entry : builders.entrySet()) {
            Builder builder = entry.getValue();

            result.put(entry.getKey(), new Property(entry.getKey(),
                    builder.read == null ? null : builder.read.access,
                    builder.write == null ? null : builder.write.access,
                    builder.valueFormat, builder.valuePattern, builder.aliases.toArray(new String[0])));
        }

        Map<String, Property> resolved = Collections.unmodifiableMap(result);
        cache.put(cacheKey, resolved);

        return resolved;
    }

    /**
     * Binder-specific resolution of the four Runtime POJO property strategies.
     *
     * Unlike navigation/mapping discovery, this deliberately retains non-public
     * candidates. The Binder compiler must reject an inaccessible selected
     * member, rather than silently emitting a different JSON representation.
     */
    public Map<String, Property> resolveForBinding(TypeMirror owner) {
        owner = types.concrete(owner);
        if (!(owner instanceof DeclaredType)) return Collections.emptyMap();
        TypeElement type = types.typeElement(owner);
        if (type == null) return Collections.emptyMap();

        NodeObject options = nodeObject(type);
        PropertyStrategy strategy = bindingStrategy(owner);
        String cacheKey = "binding:" + strategy + ":" + owner;
        Map<String, Property> cached = cache.get(cacheKey);
        if (cached != null) return cached;

        boolean fields = strategy != PropertyStrategy.BEAN_ONLY;
        boolean beans = strategy != PropertyStrategy.FIELD_ONLY;
        boolean fieldFirst = strategy == PropertyStrategy.FIELD_ONLY
                || strategy == PropertyStrategy.FIELD_BEAN;
        int fieldPriority = fieldFirst ? 2 : 1;
        int beanPriority = fieldFirst ? 1 : 2;

        DeclaredType declaredOwner = (DeclaredType) owner;
        boolean jojo = types.nodeKind(owner) == CompiledNodeKind.OBJECT_JOJO;
        Map<String, BindingFamily> families = new LinkedHashMap<>();
        Set<String> beanFamilyNames = new HashSet<>();
        Set<String> seenFields = new HashSet<>();
        Set<String> transientFields = new HashSet<>();
        List<TypeElement> hierarchy = new ArrayList<>();

        for (TypeElement current = type; current != null; ) {
            String qualifiedName = current.getQualifiedName().toString();
            if (qualifiedName.equals(JAVA_OBJECT)
                    || (jojo && (qualifiedName.equals(JSON_OBJECT)
                            || qualifiedName.equals(JSON_CONTAINER)))) break;
            hierarchy.add(current);
            TypeMirror superclass = current.getSuperclass();
            current = superclass.getKind() == TypeKind.NONE
                    ? null : types.typeElement(superclass);
        }

        // Runtime associates a field renamed with @NodeProperty("name") with
        // an existing Bean family named "name", even when the Java field's
        // implicit name differs. Discover those Bean family names before
        // collecting field candidates so their metadata is not stranded.
        if (beans) {
            for (TypeElement current : hierarchy) {
                for (Element member : current.getEnclosedElements()) {
                    if (member.getKind() != ElementKind.METHOD
                            || (jojo && isJsonBaseMember(member))) continue;
                    Set<Modifier> modifiers = member.getModifiers();
                    if (modifiers.contains(Modifier.STATIC)) continue;
                    boolean explicit = member.getAnnotation(NodeProperty.class) != null
                            || annotations.explicitPropertyName(member) != null
                            || annotations.propertyAliases(member).length != 0;
                    if (!modifiers.contains(Modifier.PUBLIC) && !explicit) continue;
                    ExecutableElement method = (ExecutableElement) member;
                    String name = method.getParameters().isEmpty()
                            ? getterPropertyName(type, method, method.getReturnType())
                            : method.getParameters().size() == 1
                                    && method.getReturnType().getKind() == TypeKind.VOID
                                    ? setterPropertyName(method) : null;
                    if (name != null) beanFamilyNames.add(name);
                }
            }
        }

        // Visit most-derived fields first, preserving Runtime's field-hiding
        // and transient-field suppression semantics. BEAN_ONLY never inspects
        // field declarations, even transient ones.
        if (fields) for (TypeElement current : hierarchy) {
            for (Element member : current.getEnclosedElements()) {
                if (member.getKind() != ElementKind.FIELD) continue;
                Set<Modifier> modifiers = member.getModifiers();
                if (modifiers.contains(Modifier.STATIC)
                        || member.getSimpleName().toString().startsWith("this$")) continue;
                String name = member.getSimpleName().toString();
                // Only the nearest declaration controls transient suppression;
                // an ineligible child field must not hide an eligible parent.
                if (seenFields.add(name) && modifiers.contains(Modifier.TRANSIENT)) {
                    transientFields.add(name);
                }
                if (modifiers.contains(Modifier.TRANSIENT)) continue;
                if (!fields || ignored(member, member.asType())) continue;
                VariableElement field = (VariableElement) member;

                boolean explicit = member.getAnnotation(NodeProperty.class) != null
                        || annotations.explicitPropertyName(member) != null
                        || annotations.propertyAliases(member).length != 0;
                if (strategy == PropertyStrategy.BEAN_FIELD
                        && !modifiers.contains(Modifier.PUBLIC) && !explicit) continue;

                String fieldName = annotations.explicitPropertyName(member);
                String familyName = beans && fieldName != null
                        && !fieldName.equals(name) && beanFamilyNames.contains(fieldName)
                        ? fieldName : name;
                BindingFamily family = families.computeIfAbsent(familyName,
                        key -> new BindingFamily(new Builder(type, key)));
                if (family.fieldExplicitName == null) {
                    family.fieldExplicitName = annotations.explicitPropertyName(member);
                }
                TypeMirror fieldTypeMirror;
                try {
                    fieldTypeMirror = typeUtils.asMemberOf(declaredOwner, field);
                } catch (IllegalArgumentException notInherited) {
                    // Private superclass fields are visible to Runtime reflection,
                    // but not inherited Java members. Keep them for the explicit
                    // compiled-access diagnostic rather than dropping them.
                    if (modifiers.contains(Modifier.PUBLIC)) throw notInherited;
                    fieldTypeMirror = field.asType();
                }
                PropertyAccess access = new PropertyAccess(field, fieldTypeMirror);
                family.builder.recordMetadata(field);
                family.builder.offerRead(access, fieldPriority);
                if (!modifiers.contains(Modifier.FINAL)) {
                    family.builder.offerWrite(access, fieldPriority);
                }
            }
        }

        if (beans) {
            for (TypeElement current : hierarchy) {
                for (Element member : current.getEnclosedElements()) {
                    if (member.getKind() != ElementKind.METHOD
                            || (jojo && isJsonBaseMember(member))) continue;
                    Set<Modifier> modifiers = member.getModifiers();
                    if (modifiers.contains(Modifier.STATIC)) continue;
                    boolean explicit = member.getAnnotation(NodeProperty.class) != null
                            || annotations.explicitPropertyName(member) != null
                            || annotations.propertyAliases(member).length != 0;
                    if (!modifiers.contains(Modifier.PUBLIC) && !explicit) continue;

                    if (member.getAnnotation(NodeIgnore.class) != null) continue;
                    ExecutableElement method = (ExecutableElement) member;
                    ExecutableType resolved;
                    try {
                        resolved = (ExecutableType) typeUtils.asMemberOf(declaredOwner, method);
                    } catch (IllegalArgumentException notInherited) {
                        if (modifiers.contains(Modifier.PUBLIC)) throw notInherited;
                        // Explicit private superclass accessors are included
                        // by Runtime reflection but cannot be called directly.
                        resolved = (ExecutableType) method.asType();
                    }
                    boolean getter = method.getParameters().isEmpty()
                            && resolved.getReturnType().getKind() != TypeKind.VOID;
                    boolean setter = method.getParameters().size() == 1
                            && resolved.getReturnType().getKind() == TypeKind.VOID;
                    String name = getter
                            ? getterPropertyName(type, method, resolved.getReturnType())
                            : setter ? setterPropertyName(method) : null;
                    if (name == null || ignored(member, getter ? method.getReturnType()
                            : method.getParameters().get(0).asType())) continue;
                    BindingFamily family = families.computeIfAbsent(name,
                            key -> new BindingFamily(new Builder(type, key)));
                    String renamed = annotations.explicitPropertyName(method);
                    if (renamed != null) {
                        if (family.beanExplicitName != null && !family.beanExplicitName.equals(renamed)) {
                            messager.printMessage(Diagnostic.Kind.ERROR,
                                    "conflicting explicit names for property '" + name + "'", method);
                        }
                        family.beanExplicitName = renamed;
                    }
                    family.builder.recordMetadata(method);
                    PropertyAccess access = new PropertyAccess(method,
                            getter ? resolved.getReturnType() : resolved.getParameterTypes().get(0));
                    if (getter) family.builder.offerRead(access, beanPriority);
                    else family.builder.offerWrite(access, beanPriority);
                }
            }
        }

        Map<String, Property> result = new LinkedHashMap<>();
        for (Map.Entry<String, BindingFamily> entry : families.entrySet()) {
            if (transientFields.contains(entry.getKey())) continue;
            BindingFamily family = entry.getValue();
            Builder builder = family.builder;
            if (builder.read == null && builder.write == null) continue;
            if (family.beanExplicitName != null && family.fieldExplicitName != null
                    && !family.beanExplicitName.equals(family.fieldExplicitName)) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "conflicting @NodeProperty names for property '" + entry.getKey()
                                + "': field declares '" + family.fieldExplicitName
                                + "', Bean declares '" + family.beanExplicitName + "'", type);
                continue;
            }
            String name = family.beanExplicitName != null ? family.beanExplicitName
                    : family.fieldExplicitName != null ? family.fieldExplicitName
                    : options == null ? entry.getKey() : options.naming().translate(entry.getKey());
            Property property = new Property(name,
                    builder.read == null ? null : builder.read.access,
                    builder.write == null ? null : builder.write.access,
                    builder.valueFormat, builder.valuePattern,
                    builder.aliases.toArray(new String[0]));
            if (result.putIfAbsent(name, property) != null) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "duplicate compiled property name '" + name + "'", type);
            }
        }
        Map<String, Property> resolved = Collections.unmodifiableMap(result);
        cache.put(cacheKey, resolved);
        return resolved;
    }

    /** Matches @NodeObject's inherited Runtime strategy selection. */
    public PropertyStrategy bindingStrategy(TypeMirror owner) {
        TypeElement type = types.typeElement(owner);
        NodeObject options = type == null ? null : nodeObject(type);
        return options == null ? PropertyStrategy.BEAN_FIELD : options.propertyStrategy();
    }

    private NodeObject nodeObject(TypeElement type) {
        for (TypeElement current = type; current != null; ) {
            NodeObject annotation = current.getAnnotation(NodeObject.class);
            if (annotation != null) return annotation;
            TypeMirror parent = current.getSuperclass();
            current = parent.getKind() == TypeKind.NONE ? null : types.typeElement(parent);
        }
        return null;
    }

    private static final class BindingFamily {
        final Builder builder;
        String beanExplicitName;
        String fieldExplicitName;

        BindingFamily(Builder builder) {
            this.builder = builder;
        }
    }

    /**
     * Resolves one node-facing property.
     */
    public Property resolve(TypeMirror owner, String name) {
        if (name == null || name.isEmpty()) return null;

        return resolve(owner).get(name);
    }

    private void addField(
            Map<String, Builder> builders,
            TypeElement type,
            DeclaredType owner,
            VariableElement field) {

        String javaName = field.getSimpleName().toString();
        String explicitName = annotations.explicitPropertyName(field);
        String propertyName = explicitName == null ? javaName : explicitName;
        int priority = priority(explicitName != null, false);
        TypeMirror fieldType = typeUtils.asMemberOf(owner, field);
        PropertyAccess access = new PropertyAccess(field, fieldType);

        Builder property = builder(builders, propertyName, type);
        property.recordMetadata(field);
        property.offerRead(access, priority);

        if (!field.getModifiers().contains(Modifier.FINAL)) {
            builder(builders, propertyName, type)
                    .offerWrite(access, priority);
        }
    }

    private void addMethod(
            Map<String, Builder> builders,
            TypeElement type,
            DeclaredType owner,
            ExecutableElement method,
            Map<String, VariableElement> annotatedFields) {

        if (method.getAnnotation(NodeIgnore.class) != null) return;
        ExecutableType resolved = (ExecutableType) typeUtils.asMemberOf(owner, method);
        String explicitName = annotations.explicitPropertyName(method);

        /*
         * Getter:
         *
         *   getX()
         *   isX()
         *   record x()
         *   @NodeProperty arbitraryMethod()
         */
        if (method.getParameters().isEmpty()
                && resolved.getReturnType().getKind()
                != TypeKind.VOID && !ignored(method, method.getReturnType())) {

            String baseName = getterPropertyName(type, method, resolved.getReturnType());

            if (explicitName != null || baseName != null) {
                VariableElement backing = baseName == null ? null : annotatedFields.get(baseName);
                String fieldName = backing == null ? null : annotations.explicitPropertyName(backing);
                String propertyName = explicitName != null ? explicitName
                        : fieldName != null ? fieldName : baseName;
                int priority = priority(explicitName != null || backing != null, true);

                Builder property = builder(builders, propertyName, type);
                if (backing != null) property.recordMetadata(backing);
                property.recordMetadata(method);
                property.offerRead(new PropertyAccess(method, resolved.getReturnType()), priority);
            }
        }

        /*
         * Setter:
         *
         *   setX(value)
         *
         * An annotation may rename a setter, but does not turn an arbitrary
         * one-argument method into a setter.
         */
        if (method.getParameters().size() == 1
                && resolved.getReturnType().getKind()
                == TypeKind.VOID && !ignored(method, method.getParameters().get(0).asType())) {

            String baseName = setterPropertyName(method);

            if (baseName != null) {
                String propertyName = explicitName == null ? baseName : explicitName;
                int priority = priority(explicitName != null, true);

                Builder property = builder(builders, propertyName, type);
                property.recordMetadata(method);
                property.offerWrite(new PropertyAccess(method, resolved.getParameterTypes().get(0)),
                        priority);
            }
        }
    }

    /** Exclude a property source, not the other sources of its family. */
    private boolean ignored(Element member, TypeMirror valueType) {
        if (member.getAnnotation(NodeIgnore.class) != null) return true;
        TypeElement type = types.typeElement(valueType);
        return type != null && type.getAnnotation(NodeIgnore.class) != null;
    }

    private String getterPropertyName(
            TypeElement type,
            ExecutableElement method,
            TypeMirror returnType) {

        String name = method.getSimpleName().toString();

        if (name.equals("getClass")) return null;

        if (isRecordAccessor(type, name)) return name;

        if (name.startsWith("get")
                && name.length() > 3) {
            return decap(name.substring(3));
        }

        if (name.startsWith("is")
                && name.length() > 2
                && types.isBoolean(returnType)) {

            return decap(name.substring(2));
        }

        return null;
    }

    private String setterPropertyName(
            ExecutableElement method) {

        String name = method.getSimpleName().toString();

        if (name.startsWith("set")
                && name.length() > 3) {
            return decap(name.substring(3));
        }

        return null;
    }

    private boolean isRecordAccessor(
            TypeElement type,
            String methodName) {

        if (!"RECORD".equals(type.getKind().name())) return false;

        for (Element element : type.getEnclosedElements()) {
            if ("RECORD_COMPONENT".equals(element.getKind().name())
                    && element.getSimpleName().contentEquals(methodName)) {
                return true;
            }
        }

        return false;
    }

    private boolean isJsonBaseMember(Element member) {
        Element owner = member.getEnclosingElement();

        if (!(owner instanceof TypeElement)) return false;

        String name = ((TypeElement) owner).getQualifiedName().toString();

        return name.equals(JSON_OBJECT)
                || name.equals(JSON_CONTAINER)
                || name.equals(JAVA_OBJECT);
    }

    /**
     * Resolution precedence:
     *
     * explicit method > explicit field > method > field
     */
    private int priority(boolean explicit, boolean method) {
        return (explicit ? 2 : 0) + (method ? 1 : 0);
    }

    private Builder builder(
            Map<String, Builder> builders,
            String name,
            TypeElement owner) {

        Builder builder = builders.get(name);

        if (builder == null) {
            builder = new Builder(owner, name);
            builders.put(name, builder);
        }

        return builder;
    }

    private String decap(String value) {
        if (value.length() < 2 ||
                !Character.isUpperCase(value.charAt(0)) ||
                !Character.isUpperCase(value.charAt(1))) {

            return value.isEmpty()
                    ? value
                    : Character.toLowerCase(value.charAt(0))
                    + value.substring(1);
        }

        return value;
    }

    private static final class Candidate {

        final PropertyAccess access;
        final int priority;

        Candidate(PropertyAccess access, int priority) {
            this.access = access;
            this.priority = priority;
        }
    }

    private final class Builder {

        private final TypeElement owner;
        private final String name;

        Candidate read;
        Candidate write;
        String valueFormat;
        String valuePattern;

        final Set<String> aliases = new LinkedHashSet<>();

        void recordMetadata(Element member) {
            Collections.addAll(aliases, annotations.propertyAliases(member));
            String format = annotations.valueFormat(member);
            if (format != null) {
                if (valueFormat == null) valueFormat = format;
                else if (!valueFormat.equals(format)) {
                    messager.printMessage(Diagnostic.Kind.ERROR,
                            "conflicting valueFormat for property '" + name + "'", member);
                }
            }
            String pattern = annotations.valuePattern(member);
            if (pattern != null) {
                if (valuePattern == null) valuePattern = pattern;
                else if (!valuePattern.equals(pattern)) {
                    messager.printMessage(Diagnostic.Kind.ERROR,
                            "conflicting valuePattern for property '" + name + "'", member);
                }
            }
        }

        Builder(TypeElement owner, String name) {
            this.owner = owner;
            this.name = name;
        }

        void offerRead(PropertyAccess access, int priority) {
            read = offer(read, access, priority, true);
        }

        void offerWrite(PropertyAccess access, int priority) {
            write = offer(write, access, priority, false);
        }

        private Candidate offer(
                Candidate current,
                PropertyAccess candidate,
                int priority,
                boolean readable) {

            if (current == null || priority > current.priority) return new Candidate(candidate, priority);

            if (priority < current.priority) return current;

            int specificity = compareSpecificity(owner, current.access, candidate, readable);

            if (specificity < 0) return current;

            if (specificity > 0) return new Candidate(candidate, priority);

            reportAmbiguous(name, readable, current.access, candidate);

            return candidateKey(candidate).compareTo(candidateKey(current.access)) < 0
                    ? new Candidate(candidate, priority) : current;
        }
    }

    /**
     * Returns -1 for current, +1 for candidate and 0 for a real ambiguity.
     */
    private int compareSpecificity(
            TypeElement owner,
            PropertyAccess current,
            PropertyAccess candidate,
            boolean readable) {

        if (current.member().equals(candidate.member())) return -1;

        if (current.isMethod() &&
                candidate.isMethod()) {

            ExecutableElement currentMethod = (ExecutableElement) current.member();
            ExecutableElement candidateMethod = (ExecutableElement) candidate.member();

            try {
                if (elements.overrides(candidateMethod, currentMethod, owner)) return 1;

                if (elements.overrides(currentMethod, candidateMethod, owner)) return -1;
            } catch (IllegalArgumentException ignored) {
                // Fall through to signature/type comparison.
            }

            if (readable) {
                int booleanGetter = compareBooleanGetter(currentMethod, candidateMethod);

                if (booleanGetter != 0) return booleanGetter;
            }

            if (sameMethodSignature(current, candidate)) {
                if (readable) {
                    boolean candidateToCurrent = typeUtils.isAssignable(candidate.type(), current.type());
                    boolean currentToCandidate = typeUtils.isAssignable(current.type(), candidate.type());

                    if (candidateToCurrent &&
                            !currentToCandidate) {
                        return 1;
                    }

                    if (currentToCandidate &&
                            !candidateToCurrent) {
                        return -1;
                    }
                }

                /*
                 * Equivalent diamond declarations represent one Java member
                 * contract and are not an ambiguous node property.
                 */
                return candidateKey(candidate).compareTo(candidateKey(current)) < 0 ? 1 : -1;
            }

            return 0;
        }

        if (current.isField() &&
                candidate.isField()) {

            TypeElement currentOwner = memberOwner(current.member());
            TypeElement candidateOwner = memberOwner(candidate.member());

            if (currentOwner != null &&
                    candidateOwner != null) {

                boolean candidateToCurrent =
                        typeUtils.isSubtype(candidateOwner.asType(), currentOwner.asType());
                boolean currentToCandidate =
                        typeUtils.isSubtype(currentOwner.asType(), candidateOwner.asType());

                if (candidateToCurrent &&
                        !currentToCandidate) {
                    return 1;
                }

                if (currentToCandidate &&
                        !candidateToCurrent) {
                    return -1;
                }
            }
        }

        return 0;
    }

    private int compareBooleanGetter(
            ExecutableElement current,
            ExecutableElement candidate) {

        String currentName = current.getSimpleName().toString();
        String candidateName = candidate.getSimpleName().toString();
        boolean currentIs = isBooleanGetterName(currentName);
        boolean candidateIs = isBooleanGetterName(candidateName);

        if (currentIs == candidateIs) return 0;

        String isName = currentIs ? currentName : candidateName;
        String otherName = currentIs ? candidateName : currentName;

        if (!otherName.startsWith("get") ||
                otherName.length() <= 3 ||
                !isName.substring(2)
                        .equals(otherName.substring(3))) {
            return 0;
        }

        return candidateIs ? 1 : -1;
    }

    private boolean isBooleanGetterName(String name) {
        return name.startsWith("is") && name.length() > 2;
    }

    private boolean sameMethodSignature(
            PropertyAccess first,
            PropertyAccess second) {

        ExecutableElement firstMethod = (ExecutableElement) first.member();
        ExecutableElement secondMethod = (ExecutableElement) second.member();

        if (!firstMethod.getSimpleName().contentEquals(secondMethod.getSimpleName())) return false;

        int parameters = firstMethod.getParameters().size();

        if (parameters != secondMethod.getParameters().size()) return false;

        if (parameters == 0) return true;

        if (parameters == 1) {
            return typeUtils.isSameType(
                    typeUtils.erasure(first.type()),
                    typeUtils.erasure(second.type()));
        }

        return false;
    }

    private TypeElement memberOwner(
            Element member) {

        Element owner = member.getEnclosingElement();

        return owner instanceof TypeElement
                ? (TypeElement) owner
                : null;
    }

    private void reportAmbiguous(
            String name,
            boolean readable,
            PropertyAccess first,
            PropertyAccess second) {

        messager.printMessage(
                Diagnostic.Kind.ERROR,
                "Ambiguous " +
                        (readable ? "readable" : "writable") +
                        " node property '" +
                        name +
                        "': " +
                        memberDescription(first) +
                        " and " +
                        memberDescription(second),
                second.member());
    }

    private String memberDescription(
            PropertyAccess access) {

        TypeElement owner = memberOwner(access.member());

        return (owner == null
                ? ""
                : owner.getQualifiedName() + "#") +
                access.member().toString();
    }

    private String candidateKey(
            PropertyAccess access) {

        return memberDescription(access) + ':' + access.type();
    }

}
