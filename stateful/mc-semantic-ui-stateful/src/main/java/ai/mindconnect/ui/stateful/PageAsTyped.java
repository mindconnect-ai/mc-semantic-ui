package ai.mindconnect.ui.stateful;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Collection;
import java.util.Map;

/**
 * The page as the browser has it when an event arrives: the page the server
 * sent, with the input the event carried in the fields its handler read. The
 * answer is the difference to this page, so a render that shows other input
 * than the user typed — a form cleared after a valid submit, a value written
 * back in its own spelling — patches the field's value, and one that shows
 * what was typed leaves it alone. Input no handler read is not the view's
 * business yet: its field is not patched, and the browser keeps it.
 */
final class PageAsTyped {

    private PageAsTyped() {
    }

    /** {@code page} with {@code typed}'s values in the fields of those ids; {@code page} itself when there are none. */
    static JsonNode of(JsonNode page, Map<String, Object> typed, ObjectMapper mapper) {
        if (page == null || typed == null || typed.isEmpty()) return page;
        JsonNode copy = page.deepCopy();
        overlay(copy, typed, mapper);
        return copy;
    }

    private static void overlay(JsonNode node, Map<String, Object> payload, ObjectMapper mapper) {
        if (node.isArray()) {
            node.forEach(child -> overlay(child, payload, mapper));
            return;
        }
        if (!node.isObject()) return;
        String id = node.path("id").asText(null);
        if (id != null && "field".equals(node.path("type").asText()) && payload.containsKey(id)) {
            ((ObjectNode) node).set("value", asShown(payload.get(id), node.get("value"), mapper));
        }
        node.forEach(child -> overlay(child, payload, mapper));
    }

    /** The submitted value in the shape the page holds the field's value in, so an unchanged one compares equal. */
    private static JsonNode asShown(Object submitted, JsonNode shown, ObjectMapper mapper) {
        if (submitted == null) return mapper.nullNode();
        boolean shownAsText = shown == null || shown.isNull() || shown.isTextual();
        if (shownAsText && !(submitted instanceof Collection<?>)) return mapper.getNodeFactory().textNode(submitted.toString());
        return mapper.valueToTree(submitted);
    }
}
