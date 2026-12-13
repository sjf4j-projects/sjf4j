package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.sjf4j.testbench.model.fabien.FabienDataGenerator;

import java.io.IOException;
import java.util.Map;

/** Shared deterministic JSON documents and explicit RFC 6902 edits; setup only. */
final class FabienPatchFixtures {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long SEED = 12345L;

    final Object source, target;
    final JsonNode nativeSource, nativeTarget;
    final String forwardJson, roundTripJson;

    FabienPatchFixtures(int sizeKb) throws IOException {
        byte[] input = JSON.writeValueAsBytes(FabienDataGenerator.users(sizeKb * 1000, SEED));
        nativeSource = JSON.readTree(input);
        ObjectNode edited = (ObjectNode) JSON.readTree(input);
        ArrayNode users = (ArrayNode) edited.get("users");
        int count = users.size();
        int index = 0;
        // Reserve the last two users for independent deletion and movement.
        while (index < count - 2 && (users.get(index).get("tags").isEmpty()
                || users.get(index).get("friends").isEmpty())) index++;
        if (index >= count - 2) throw new IllegalStateException("Insufficient Users fixture");

        ObjectNode user = (ObjectNode) users.get(index);
        ArrayNode tags = (ArrayNode) user.get("tags");
        ArrayNode friends = (ArrayNode) user.get("friends");
        ObjectNode friend = (ObjectNode) friends.get(0);
        String path = "/users/" + index;
        ArrayNode forward = JSON.createArrayNode();
        ArrayNode inverse = JSON.createArrayNode();

        forward.add(op("test", path + "/id", user.get("id"), null));
        JsonNode age = user.get("age");
        user.put("age", age.intValue() + 1);
        edit(forward, inverse, op("replace", path + "/age", user.get("age"), null),
                op("replace", path + "/age", age, null));
        JsonNode email = user.remove("email");
        edit(forward, inverse, op("remove", path + "/email", null, null),
                op("add", path + "/email", email, null));
        user.put("nickname", "patch-nickname");
        edit(forward, inverse, op("add", path + "/nickname", user.get("nickname"), null),
                op("remove", path + "/nickname", null, null));

        // Insert and remove at distinct indices, retaining a genuine array shift.
        tags.insert(0, "patch-tag");
        edit(forward, inverse, op("add", path + "/tags/0", tags.get(0), null),
                op("remove", path + "/tags/0", null, null));
        int lastTag = tags.size() - 1;
        JsonNode removedTag = tags.remove(lastTag);
        edit(forward, inverse, op("remove", path + "/tags/" + lastTag, null, null),
                op("add", path + "/tags/" + lastTag, removedTag, null));

        JsonNode name = friend.get("name");
        friend.put("name", name.asText() + "-updated");
        edit(forward, inverse, op("replace", path + "/friends/0/name", friend.get("name"), null),
                op("replace", path + "/friends/0/name", name, null));
        int friendCount = friends.size();
        friends.add(friend.deepCopy());
        edit(forward, inverse, op("copy", path + "/friends/" + friendCount, null, path + "/friends/0"),
                op("remove", path + "/friends/" + friendCount, null, null));

        JsonNode removed = users.remove(count - 1);
        edit(forward, inverse, op("remove", "/users/" + (count - 1), null, null),
                op("add", "/users/" + (count - 1), removed, null));
        JsonNode moved = users.remove(count - 2);
        users.insert(0, moved);
        edit(forward, inverse, op("move", "/users/0", null, "/users/" + (count - 2)),
                op("move", "/users/" + (count - 2), null, "/users/0"));
        JsonNode added = JSON.valueToTree(FabienDataGenerator.users(1000, 324L)).get("users").get(0);
        users.add(added);
        edit(forward, inverse, op("add", "/users/" + (count - 1), added, null),
                op("remove", "/users/" + (count - 1), null, null));

        byte[] output = JSON.writeValueAsBytes(edited);
        nativeTarget = JSON.readTree(output);
        source = JSON.readValue(input, Map.class);
        target = JSON.readValue(output, Map.class);
        forwardJson = JSON.writeValueAsString(forward);
        roundTripJson = JSON.writeValueAsString(forward.deepCopy().addAll(inverse));
        System.out.printf("PATCH_FIXTURE %d %d %d %d %d %d%n",
                sizeKb, input.length, output.length, users.size(), forward.size(), forward.size() + inverse.size());
    }

    private static ObjectNode op(String kind, String path, JsonNode value, String from) {
        ObjectNode op = JSON.createObjectNode().put("op", kind).put("path", path);
        if (value != null) op.set("value", value.deepCopy());
        if (from != null) op.put("from", from);
        return op;
    }

    private static void edit(ArrayNode forward, ArrayNode inverse, ObjectNode op, ObjectNode undo) {
        forward.add(op);
        inverse.insert(0, undo);
    }
}
