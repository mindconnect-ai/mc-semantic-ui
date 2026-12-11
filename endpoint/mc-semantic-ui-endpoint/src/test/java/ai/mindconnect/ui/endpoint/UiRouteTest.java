package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiTrigger;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UiRouteTest {

    private static final UiRoute TOOL = UiRoute.delete("/agents/{name}/tools/{id}");

    @Test
    void fillsPathValuesInOrderAndEncodesThem() {
        assertEquals("/agents/billing%20bot/tools/7", TOOL.url("billing bot", 7));
        assertEquals(List.of("name", "id"), TOOL.names());
    }

    @Test
    void rejectsTheWrongNumberOfValues() {
        assertThrows(IllegalArgumentException.class, () -> TOOL.url("billing"));
        assertThrows(IllegalArgumentException.class, () -> TOOL.url("billing", null));
    }

    @Test
    void keepsTheRowPlaceholderLiteral() {
        assertEquals("/agents/billing/tools/{id}", TOOL.url("billing", UiRoute.ROW_ID));
    }

    @Test
    void buildsATriggerWithVerbUrlPayloadAndBehavior() {
        UiTrigger trigger = TOOL.triggerFrom("form", "billing", 7);
        assertEquals("DELETE", trigger.getMethod());
        assertEquals("/agents/billing/tools/7", trigger.getUrl());
        assertEquals("form", trigger.getPayload());
        assertEquals(UiTrigger.Behavior.APPLY_RESPONSE, trigger.getBehavior());

        assertEquals(UiTrigger.Behavior.STREAM, UiRoute.post("/chat").streaming().trigger().getBehavior());
        assertEquals(UiTrigger.Behavior.DOWNLOAD, UiRoute.get("/export").download().trigger().getBehavior());
        assertEquals(UiTrigger.Behavior.UPLOAD, UiRoute.post("/import").upload().trigger().getBehavior());
    }

    @Test
    void addsQueryValues() {
        assertEquals("/files?path=a%2Fb%20c&page=2",
                UiRoute.get("/files").to().query("path", "a/b c").query("skip", null).query("page", 2).url());
    }

    @Test
    void matchesAPathAndReadsItsValues() {
        assertEquals(Map.of("name", "billing bot", "id", "7"), TOOL.match("/agents/billing%20bot/tools/7"));
        assertNull(TOOL.match("/agents/billing/tools"));
        assertNull(TOOL.match("/agents/billing/other/7"));
        assertEquals(Map.of(), UiRoute.get("/").match("/"));
    }
}
