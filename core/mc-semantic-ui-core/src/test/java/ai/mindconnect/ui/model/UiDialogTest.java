package ai.mindconnect.ui.model;

import ai.mindconnect.ui.ssr.SuiServerRenderer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** UiDialog's close trigger: on the wire, and in the server-rendered markup, where the × posts without JavaScript. */
class UiDialogTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void aDialogWithIdAndCloseTriggerGoesOverTheWire() throws Exception {
        UiDialog dialog = UiDialog.withId("edit", "Edit product", UiText.of("body", "hi"))
                .onClose(UiTrigger.api("POST", "/sui/s/1/edit/close"));
        JsonNode json = mapper.valueToTree(dialog);
        assertEquals("edit", json.get("id").asText());
        assertEquals("Edit product", json.get("title").asText());
        assertEquals("/sui/s/1/edit/close", json.get("onClose").get("url").asText());
        assertFalse(json.has("closeHref"));

        UiDialog back = assertInstanceOf(UiDialog.class, mapper.treeToValue(json, UiNode.class));
        assertEquals(json, mapper.valueToTree(back), "lossless");
    }

    @Test
    void withACloseTriggerTheXIsAFormPostingToIt() {
        String html = new SuiServerRenderer().render(UiDialog.withId("edit", "Edit", UiText.of("body", "hi"))
                .onClose(UiTrigger.api("POST", "/sui/s/1/edit/close")));
        assertTrue(html.contains("<form class=\"sui-dialog-close-form\" method=\"post\" action=\"/sui/s/1/edit/close\">"
                + "<button type=\"submit\" class=\"sui-dialog-close\" data-sui-dialog-close aria-label=\"Close\">&times;</button></form>"), html);
        assertTrue(html.contains("data-close-trigger='{"), html);
        assertFalse(html.contains("<a class=\"sui-dialog-close\""), html);
    }

    @Test
    void withoutOneTheXIsStillTheCloseHrefLink() {
        String html = new SuiServerRenderer().render(UiDialog.of("Edit", "/products", UiText.of("body", "hi")));
        assertTrue(html.contains("<a class=\"sui-dialog-close\" data-sui-dialog-close href=\"/products\""), html);
        assertFalse(html.contains("data-close-trigger"), html);
    }
}
