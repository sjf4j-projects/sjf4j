package org.sjf4j.processor;

import org.sjf4j.JsonType;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.external.ExternalProvider;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** A service-loaded adapter that has no compile-time extension declaration. */
public final class RuntimeOnlyExternalProvider implements ExternalProvider {
    public static final class Node {
        public String text;
        private final Map<String, Object> members;

        public Node(String text) {
            this.text = text;
            this.members = Collections.singletonMap("text", "runtime:" + text);
        }
    }

    @Override
    public ExternalNode<?, ?> externalNode() {
        return new ExternalNode<Node, Object>() {
            @Override public Class<Node> nodeType() { return Node.class; }
            @Override public Class<Object> childType() { return Object.class; }
            @Override public JsonType jsonType(Node node) { return JsonType.OBJECT; }
            @Override public JsonType jsonTypeOfClass(Class<?> type) { return JsonType.OBJECT; }
            @Override public Object getInObject(Node node, String key) {
                return node.members.get(key);
            }
            @Override public boolean containsInObject(Node node, String key) {
                return node.members.containsKey(key);
            }
            @Override public int sizeInObject(Node node) { return node.members.size(); }
            @Override public Set<String> keySetInObject(Node node) {
                return node.members.keySet();
            }
            @Override public Set<Map.Entry<String, Object>> entrySetInObject(Node node) {
                return node.members.entrySet();
            }
            @Override public void forEachObject(Node node, BiConsumer<String, ? super Object> consumer) {
                node.members.forEach(consumer);
            }
        };
    }
}
