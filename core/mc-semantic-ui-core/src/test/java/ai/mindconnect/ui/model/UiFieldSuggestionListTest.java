package ai.mindconnect.ui.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UiField.suggest(trigger, suggestions) on the wire and in the rule the
 * renderers share: which field offers its own list, and with which entries.
 */
class UiFieldSuggestionListTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static List<UiSuggestion> commands() {
        return List.of(
                UiSuggestion.of("/compress", "Shorten the conversation").group("Commands"),
                UiSuggestion.of("/review").label("Review").group("Skills"));
    }

    @Test
    void theTriggerAndItsEntriesTravelAndComeBack() throws Exception {
        String json = mapper.writeValueAsString(UiField.textarea("message", "Message", "").asEditable().suggest("/", commands()));
        assertTrue(json.contains("\"suggestTrigger\":\"/\""), json);
        assertTrue(json.contains("\"suggestions\":[{\"value\":\"/compress\",\"description\":\"Shorten the conversation\",\"group\":\"Commands\"},"
                + "{\"value\":\"/review\",\"label\":\"Review\",\"group\":\"Skills\"}]"), json);
        // The derived rule is for the renderers, not the wire.
        assertFalse(json.contains("suggestionEntries"), json);

        UiField back = (UiField) mapper.readValue(json, UiNode.class);
        assertEquals("/", back.getSuggestTrigger());
        assertEquals(commands(), back.getSuggestions());
        assertNull(back.getSuggest());
    }

    @Test
    void aFieldWithoutAListSaysNothingAboutOne() throws Exception {
        String json = mapper.writeValueAsString(UiField.textarea("message", "Message", "").asEditable());
        assertFalse(json.contains("suggest"), json);
    }

    @Test
    void anEntryIsItsValueUnlessMoreIsSaid() throws Exception {
        assertEquals("{\"value\":\"/clear\"}", mapper.writeValueAsString(UiSuggestion.of("/clear")));
        var full = UiSuggestion.of("/clear", "Start over").label("Clear").group("Commands");
        assertEquals("Clear", full.getLabel());
        assertEquals("Start over", full.getDescription());
        assertEquals("Commands", full.getGroup());
    }

    @Test
    void theListIsForAnEditableTextOrTextareaWithATrigger() {
        assertEquals(2, UiField.textarea("a", "A", null).asEditable().suggest("/", commands()).getSuggestionEntries().size());
        assertEquals(2, UiField.text("a", "A", null).asEditable().suggest("/", commands()).getSuggestionEntries().size());
        // Entries without a value are not offered.
        assertEquals(1, UiField.text("a", "A", null).asEditable()
                .suggest("/", List.of(UiSuggestion.of("/a"), UiSuggestion.of(null), UiSuggestion.of(""))).getSuggestionEntries().size());
        // Not where it cannot apply.
        assertTrue(UiField.textarea("a", "A", null).suggest("/", commands()).getSuggestionEntries().isEmpty());
        assertTrue(UiField.textarea("a", "A", null).asEditable().suggest("", commands()).getSuggestionEntries().isEmpty());
        assertTrue(UiField.textarea("a", "A", null).asEditable().suggest("/", null).getSuggestionEntries().isEmpty());
        assertTrue(UiField.number("a", "A", null).asEditable().suggest("/", commands()).getSuggestionEntries().isEmpty());
        assertTrue(UiField.select("a", "A", null, List.of()).asEditable().suggest("/", commands()).getSuggestionEntries().isEmpty());
    }
}
