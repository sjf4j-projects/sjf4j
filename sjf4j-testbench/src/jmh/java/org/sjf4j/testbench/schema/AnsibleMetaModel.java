package org.sjf4j.testbench.schema;

import com.fasterxml.jackson.annotation.*;
import java.util.*;

/** Schema-derived experimental POJOs. Null fields mean absent; explicit null on typed fields is rejected by binding. */
public final class AnsibleMetaModel {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class Meta {
        @JsonSetter(nulls = Nulls.FAIL)
        public Boolean allow_duplicates;
        @JsonSetter(nulls = Nulls.FAIL)
        public List<String> collections;
        @JsonSetter(nulls = Nulls.FAIL)
        public List<Dependency> dependencies;
        @JsonSetter(nulls = Nulls.FAIL)
        public Galaxy galaxy_info;
        private final Map<String, Object> extra = new LinkedHashMap<>();
        @JsonAnySetter public void extra(String key, Object value) { extra.put(key, value); }
        @JsonAnyGetter public Map<String, Object> extra() { return extra; }
        @JsonIgnore public boolean forbidden;
        @JsonSetter("additionalProperties") public void forbidden(Object value) { forbidden = true; }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class Galaxy {
        @JsonSetter(nulls = Nulls.FAIL)
        public String author;
        @JsonSetter(nulls = Nulls.FAIL)
        public String company;
        @JsonSetter(nulls = Nulls.FAIL)
        public String description;
        @JsonSetter(nulls = Nulls.FAIL)
        public List<String> galaxy_tags;
        @JsonSetter(nulls = Nulls.FAIL)
        public String github_branch;
        @JsonSetter(nulls = Nulls.FAIL)
        public String issue_tracker_url;
        @JsonSetter(nulls = Nulls.FAIL)
        public String license;
        @JsonSetter(nulls = Nulls.FAIL)
        public String min_ansible_container_version;
        @JsonSetter(nulls = Nulls.FAIL)
        public String min_ansible_version;
        @JsonSetter(nulls = Nulls.FAIL)
        public String namespace;
        @JsonSetter(nulls = Nulls.FAIL)
        public List<Platform> platforms;
        @JsonSetter(nulls = Nulls.FAIL)
        public String role_name;
        @JsonSetter(nulls = Nulls.FAIL)
        public Boolean standalone;
        @JsonSetter(nulls = Nulls.FAIL)
        public List<Object> video_links;
        @JsonIgnore public boolean cloudPresent;
        @JsonIgnore public Object cloud_platforms;
        @JsonAnyGetter @JsonInclude(value = JsonInclude.Include.ALWAYS, content = JsonInclude.Include.ALWAYS)
        public Map<String, Object> nullableMembers() {
            return cloudPresent ? Collections.singletonMap("cloud_platforms", cloud_platforms)
                    : Collections.emptyMap();
        }
        @JsonSetter("cloud_platforms") public void cloud(Object value) { cloudPresent = true; cloud_platforms = value; }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class Dependency {
        @JsonSetter(nulls = Nulls.FAIL)
        public Boolean become;
        @JsonSetter(nulls = Nulls.FAIL)
        public String name;
        @JsonSetter(nulls = Nulls.FAIL)
        public String role;
        @JsonSetter(nulls = Nulls.FAIL)
        public String scm;
        @JsonSetter(nulls = Nulls.FAIL)
        public String src;
        @JsonSetter(nulls = Nulls.FAIL)
        public Object tags;
        @JsonSetter(nulls = Nulls.FAIL)
        public Map<String, Object> vars;
        @JsonSetter(nulls = Nulls.FAIL)
        public String version;
        @JsonSetter(nulls = Nulls.FAIL)
        public Object when;
        private final Map<String, Object> extra = new LinkedHashMap<>();
        @JsonAnySetter public void extra(String key, Object value) { extra.put(key, value); }
        @JsonAnyGetter public Map<String, Object> extra() { return extra; }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class Platform {
        @JsonSetter(nulls = Nulls.FAIL)
        public String name;
        @JsonSetter(nulls = Nulls.FAIL)
        public List<String> versions;
        private final Map<String, Object> extra = new LinkedHashMap<>();
        @JsonAnySetter public void extra(String key, Object value) { extra.put(key, value); }
        @JsonAnyGetter public Map<String, Object> extra() { return extra; }
    }
}
