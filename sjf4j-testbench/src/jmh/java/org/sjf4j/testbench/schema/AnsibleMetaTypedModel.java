package org.sjf4j.testbench.schema;

import org.sjf4j.JsonObject;

import java.util.List;
import java.util.Map;

/**
 * Schema-derived Ansible Meta projection for the pinned corpus.
 * Open properties and unconstrained cloud_platforms remain dynamic JOJO members.
 * Platform alternatives share the name/versions shape; the schema checks their values.
 */
public final class AnsibleMetaTypedModel {
    private AnsibleMetaTypedModel() {}

    public static final class Meta extends JsonObject {
        public Boolean allow_duplicates;
        public List<String> collections;
        public List<Dependency> dependencies;
        public Galaxy galaxy_info;
    }

    public static final class Galaxy extends JsonObject {
        public String author;
        public String company;
        public String description;
        public List<String> galaxy_tags;
        public String github_branch;
        public String issue_tracker_url;
        public String license;
        public String min_ansible_container_version;
        public String min_ansible_version;
        public String namespace;
        public List<Platform> platforms;
        public String role_name;
        public Boolean standalone;
        public List<Object> video_links;
    }

    public static final class Dependency extends JsonObject {
        public Boolean become;
        public String name;
        public String role;
        public String scm;
        public String src;
        public Object tags;
        public Map<String, Object> vars;
        public String version;
        public Object when;
    }

    public static final class Platform extends JsonObject {
        public String name;
        public List<String> versions;
    }
}
