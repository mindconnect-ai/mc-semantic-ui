package ai.mindconnect.ui.stateful;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Completes the ids of a rendered page, on its JSON: a node without an id is
 * named after its parent and its place among the parent's nodes without an
 * id — {@code "sui-root~0"}, {@code "apples~1"} —, so the diff can match it
 * across renders; and an id used twice fails the render, naming both places.
 *
 * <p>Counting only the id-less siblings keeps a generated id stable when a
 * node with an id of its own comes or goes next to it; a node without an id
 * coming or going still renames the ones after it, which costs the parent a
 * {@code REPLACE} — give a node an id where that matters. Rows, list items
 * and tree nodes carry the data's ids: they are not checked.
 */
final class PageIds {

    static final String ROOT_ID = "sui-root";
    private static final String GENERATED = "~";
    private static final Set<String> DATA_KEYED = Set.of("row", "item", "tree-node");

    private PageIds() {
    }

    static JsonNode complete(JsonNode page) {
        Map<String, String> seen = new HashMap<>();
        JsonNode root = page.get("node");
        if (root != null && root.isObject()) {
            if (!hasId(root)) ((ObjectNode) root).put("id", ROOT_ID);
            walk(root, "node", seen);
        }
        JsonNode dialogs = page.get("dialogs");
        if (dialogs != null && dialogs.isArray()) {
            for (JsonNode dialog : dialogs) {
                if (!hasId(dialog)) continue;
                walk(dialog, "dialogs", seen);
            }
        }
        return page;
    }

    private static void walk(JsonNode node, String where, Map<String, String> seen) {
        String id = node.get("id").asText();
        String type = node.path("type").asText();
        if (!DATA_KEYED.contains(type)) {
            String other = seen.putIfAbsent(id, where);
            if (other != null) {
                throw new IllegalStateException("the id \"" + id + "\" is used twice on the page (" + type + " under "
                        + where + " and under " + other + ") — ids must be unique: inside a component every id gets "
                        + "its prefix, in the view choose another");
            }
        }
        int idless = 0;
        var properties = node.fields();
        while (properties.hasNext()) {
            var property = properties.next();
            if (property.getKey().startsWith("on") || property.getKey().equals("pagination")) continue;
            JsonNode value = property.getValue();
            if (isNode(value)) {
                if (!hasId(value)) ((ObjectNode) value).put("id", id + GENERATED + idless++);
                walk(value, id, seen);
            } else if (value.isArray() || value.isObject() && !value.has("type")) {
                for (JsonNode child : value) {
                    if (!isNode(child)) continue;
                    if (!hasId(child)) ((ObjectNode) child).put("id", id + GENERATED + idless++);
                    walk(child, id, seen);
                }
            }
        }
    }

    private static boolean isNode(JsonNode value) {
        return value != null && value.isObject() && value.path("type").isTextual();
    }

    private static boolean hasId(JsonNode node) {
        JsonNode id = node.get("id");
        return id != null && id.isTextual() && !id.asText().isBlank();
    }
}
