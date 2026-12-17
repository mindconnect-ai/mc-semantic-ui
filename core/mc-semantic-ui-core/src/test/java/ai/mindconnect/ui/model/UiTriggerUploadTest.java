package ai.mindconnect.ui.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * An upload trigger on the wire: it names the node whose values travel with
 * the files the same way every other trigger names its payload, and says
 * nothing about a payload when it has none.
 */
class UiTriggerUploadTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void anUploadNamesTheNodeWhoseValuesGoAlong() {
        JsonNode json = mapper.valueToTree(UiTrigger.upload("POST", "/chat/files", "upload-options"));
        assertEquals("UPLOAD", json.get("behavior").asText());
        assertEquals("POST", json.get("method").asText());
        assertEquals("/chat/files", json.get("url").asText());
        assertEquals("upload-options", json.get("payload").asText());
    }

    @Test
    void anUploadWithoutAPayloadIsWrittenAsBefore() throws Exception {
        assertEquals("{\"url\":\"/chat/files\",\"method\":\"POST\",\"behavior\":\"UPLOAD\"}",
                mapper.writeValueAsString(UiTrigger.upload("/chat/files")));
        assertFalse(mapper.valueToTree(UiTrigger.upload("PUT", "/chat/files")).has("payload"));
    }
}
