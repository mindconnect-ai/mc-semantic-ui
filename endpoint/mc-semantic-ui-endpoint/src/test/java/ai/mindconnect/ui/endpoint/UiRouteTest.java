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

    @Test
    void takesAPathWithATrailingSlashAsThePathWithout() {
        assertEquals(UiRoute.get("/agents"), UiRoute.get("/agents/"));
        assertEquals("/", UiRoute.get("/").path());
        assertEquals(Map.of("name", "billing"), UiRoute.get("/agents/{name}").match("/agents/billing/"));
        assertEquals(Map.of(), UiRoute.get("/agents/").match("/agents"));
        assertNull(UiRoute.get("/agents").match("/agents//"));
    }

    @Test
    void keepsInAPathValueWhatASegmentMayHoldAndEscapesTheRest() {
        var route = UiRoute.get("/skills/{ref}");
        assertEquals("/skills/acme:billing@2", route.url("acme:billing@2"));
        assertEquals("/skills/a%2Fb%20c%3F%23%25%C3%A4", route.url("a/b c?#%ä"));
        assertEquals("a/b c?#%ä", route.match(route.url("a/b c?#%ä")).get("ref"));
        assertEquals("1+1=2", route.match(route.url("1+1=2")).get("ref"));
        // In the query string ':' and '@' are still escaped: a form would send them so.
        assertEquals("/skills/x?at=a%3Ab%40c", route.to("x").query("at", "a:b@c").url());
    }
}
