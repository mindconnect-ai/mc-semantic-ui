package ai.mindconnect.ui.ssr;

import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiSuggestion;
import ai.mindconnect.ui.model.UiTrigger;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server writes a field's own suggestion list the way the browser's
 * enhancer reads it — the same attributes, byte for byte, as
 * renderers/field.ts (suggest-commands.test.mjs holds that side to the same
 * text).
 */
class FieldSuggestionListRenderTest {

    private final SuiServerRenderer renderer = new SuiServerRenderer();
    private static final String COMBOBOX = " autocomplete=\"off\" role=\"combobox\" aria-autocomplete=\"list\" aria-expanded=\"false\"";
    private static final String LIST = " data-sui-suggest-trigger=\"/\" data-sui-suggestions='[{\"value\":\"/compress\","
            + "\"description\":\"Shorten the conversation\",\"group\":\"Commands\"},{\"value\":\"/review\",\"group\":\"Skills\"},"
            + "{\"value\":\"/x\",\"label\":\"R&amp;D über it&#39;s\"}]'";

    private static List<UiSuggestion> entries() {
        return List.of(
                UiSuggestion.of("/compress", "Shorten the conversation").group("Commands"),
                UiSuggestion.of("/review").label("/review").group("Skills"),
                UiSuggestion.of("/x").label("R&D über it's"),
                UiSuggestion.of(null).label("no value"));
    }

    @Test
    void aTextareaCarriesTheTriggerAndItsEntries_beforeTheSubmitMarker() {
        String html = renderer.render(UiField.textarea("message", "Message", "").asEditable().submitOnEnter().suggest("/", entries()));
        assertTrue(html.contains("<textarea id=\"message__input\" name=\"message\" rows=\"4\" data-sui-type=\"TEXTAREA\"" + COMBOBOX + LIST
                + " data-submit-on-enter=\"true\"></textarea>"), html);
    }

    @Test
    void aTextFieldToo_andAfterTheUrlOfAFieldThatAlsoAsksTheServer() {
        String html = renderer.render(UiField.text("message", "Message", "").asEditable()
                .suggest(UiTrigger.go("/s")).suggest("/", entries()));
        assertTrue(html.contains("data-sui-type=\"TEXT\"" + COMBOBOX + " data-sui-suggest=\"/s\"" + LIST + ">"), html);
    }

    @Test
    void noListWhereItDoesNotApply() {
        for (UiField f : List.of(
                UiField.textarea("a", "A", "").suggest("/", entries()),
                UiField.textarea("b", "B", "").asEditable().suggest("", entries()),
                UiField.textarea("c", "C", "").asEditable().suggest("/", List.of()),
                UiField.number("d", "D", 1).asEditable().suggest("/", entries()),
                UiField.select("e", "E", null, List.of()).asEditable().suggest("/", entries()))) {
            String html = renderer.render(f);
            assertFalse(html.contains("data-sui-suggest"), f.getId());
            assertFalse(html.contains("combobox"), f.getId());
        }
    }

    @Test
    void aFieldWithoutSuggestionsIsWrittenAsItAlwaysWas() {
        String html = renderer.render(UiField.textarea("message", "Message", "").asEditable().submitOnEnter());
        assertTrue(html.contains("<textarea id=\"message__input\" name=\"message\" rows=\"4\" data-sui-type=\"TEXTAREA\""
                + " data-submit-on-enter=\"true\"></textarea>"), html);
    }
}
