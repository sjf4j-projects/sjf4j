package org.sjf4j.backend.jackson3.binding;

import org.sjf4j.binding.NameMatcher;
import org.sjf4j.meta.PropertyInfo;

import tools.jackson.core.sym.BinaryNameMatcher;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.SerializedString;
import tools.jackson.core.sym.PropertyNameMatcher;

import java.util.Arrays;

/** Prepared Jackson 3 property-name metadata. */
public final class Jackson3NameMatcher extends NameMatcher {

    final PropertyNameMatcher matcher;
    final SerializableString[] serializedNames;

    Jackson3NameMatcher(PropertyInfo[] properties) {
        this(properties, null, null);
    }

    /**
     * Prepares declared names for generated binding.
     * @param names the primary property names
     */
    public Jackson3NameMatcher(String... names) {
        this(null, names, null);
    }

    /**
     * Prepares declared names and index-aligned aliases for generated binding.
     * @param names the primary property names
     * @param aliases optional aliases per property
     */
    public Jackson3NameMatcher(String[] names, String[][] aliases) {
        this(null, names, aliases);
    }

    /**
     * Returns the native quad matcher used by generated Jackson 3 direct-cursor reads.
     * @return the native property name matcher
     */
    public PropertyNameMatcher nativeMatcher() {
        return matcher;
    }

    /**
     * Returns the prepared primary name at the given property index.
     * @param index the property index
     * @return the prepared primary name
     */
    public SerializableString serializedName(int index) {
        return serializedNames[index];
    }

    private Jackson3NameMatcher(PropertyInfo[] properties, String[] names, String[][] aliases) {
        super(properties, names, aliases);

        String[] propertyNames = new String[size()];
        serializedNames = new SerializableString[size()];
        for (int i = 0, len = size(); i < len; i++) {
            String name = name(i);
            propertyNames[i] = name;
            serializedNames[i] = new SerializedString(name);
        }
        matcher = BinaryNameMatcher.construct(Arrays.asList(propertyNames), false);
    }
}
