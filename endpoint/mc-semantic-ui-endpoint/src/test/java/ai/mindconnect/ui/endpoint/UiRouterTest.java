package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiText;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiRouterTest {

    private static final UiRoute DETAIL = UiRoute.get("/agents/{name}");
    private static final UiRoute NEW = UiRoute.get("/agents/new");
    private static final UiRoute SAVE = UiRoute.post("/agents");

    record AgentForm(String name, int retries) {
    }

    @Test
    void callsTheHandlerOfTheRoute() throws Exception {
        var page = UiPage.show(new UiText());
        var router = new UiRouter().handle(DETAIL, r -> "billing".equals(r.path("name"))
                ? UiResponse.page(page) : UiResponse.page(Optional.empty()));

        var found = router.dispatch(UiRequest.of(DETAIL).path("name", "billing").build());
        assertSame(page, assertInstanceOf(UiResponse.Page.class, found).page());

        assertInstanceOf(UiResponse.NotFound.class, router.dispatch(UiRequest.of(DETAIL).path("name", "x").build()));
        assertInstanceOf(UiResponse.NotFound.class, router.dispatch(UiRequest.of(SAVE).build()));
    }

    @Test
    void refusesToHandleARouteTwice() {
        var router = new UiRouter().handle(SAVE, r -> UiResponse.notFound());
        assertThrows(IllegalStateException.class, () -> router.handle(UiRoute.post("/agents"), r -> null));
    }

    @Test
    void findsTheMoreLiteralRouteFirst() {
        var router = new UiRouter()
                .handle(DETAIL, r -> UiResponse.notFound())
                .handle(NEW, r -> UiResponse.notFound());

        assertEquals(NEW, router.find("GET", "/agents/new").orElseThrow().route());
        var detail = router.find("get", "/agents/billing").orElseThrow().build();
        assertEquals(DETAIL, detail.route());
        assertEquals("billing", detail.path("name"));
        assertTrue(router.find("POST", "/agents/billing").isEmpty());
    }

    @Test
    void runsFiltersAroundTheHandlerInOrder() throws Exception {
        var trail = new ArrayList<String>();
        var router = new UiRouter()
                .filter((r, next) -> {
                    trail.add("outer in");
                    var response = next.handle(r);
                    trail.add("outer out");
                    return response;
                })
                .filter((r, next) -> r.user() == null ? UiResponse.forbidden() : next.handle(r))
                .handle(SAVE, r -> {
                    trail.add("handler");
                    return UiResponse.patch(UiPatch.of());
                });

        assertInstanceOf(UiResponse.Forbidden.class, router.dispatch(UiRequest.of(SAVE).build()));
        assertEquals(java.util.List.of("outer in", "outer out"), trail);

        trail.clear();
        assertInstanceOf(UiResponse.Patch.class, router.dispatch(UiRequest.of(SAVE).user(() -> "ada").build()));
        assertEquals(java.util.List.of("outer in", "handler", "outer out"), trail);
    }

    @Test
    void mapsExceptionsByTheClosestTypeAndRethrowsTheRest() throws Exception {
        var router = new UiRouter()
                .onError(RuntimeException.class, e -> UiResponse.forbidden())
                .onError(NoSuchElementException.class, e -> UiResponse.notFound())
                .handle(DETAIL, r -> {
                    switch (r.path("name")) {
                        case "missing" -> throw new NoSuchElementException();
                        case "broken" -> throw new IllegalStateException();
                        default -> throw new java.io.IOException("disk");
                    }
                });

        assertInstanceOf(UiResponse.NotFound.class, router.dispatch(UiRequest.of(DETAIL).path("name", "missing").build()));
        assertInstanceOf(UiResponse.Forbidden.class, router.dispatch(UiRequest.of(DETAIL).path("name", "broken").build()));
        assertThrows(java.io.IOException.class, () -> router.dispatch(UiRequest.of(DETAIL).path("name", "x").build()));
    }

    @Test
    void readsTheBodyTheSameFromAFormAndFromJson() {
        var fromJson = UiRequest.of(SAVE).json("{\"name\":\"billing\",\"retries\":3,\"extra\":true}").build();
        var fromForm = UiRequest.of(SAVE).form(Map.of("name", "billing", "retries", "3")).build();

        assertEquals(new AgentForm("billing", 3), fromJson.body(AgentForm.class));
        assertEquals(new AgentForm("billing", 3), fromForm.body(AgentForm.class));
        assertEquals("3", fromJson.form().get("retries"));
        assertEquals("billing", fromForm.form().get("name"));
        assertTrue(UiRequest.of(SAVE).build().form().isEmpty());
    }

    @Test
    void answersAnUnreadableRequestAsInvalidUnlessAMappingSaysOtherwise() throws Exception {
        var router = new UiRouter().handle(SAVE, r -> UiResponse.patch(UiPatch.of().toast(
                ai.mindconnect.ui.model.UiToast.success(r.body(AgentForm.class).name()))));
        var broken = UiRequest.of(SAVE).json("{\"retries\":\"many\"}").build();

        var invalid = assertInstanceOf(UiResponse.Invalid.class, router.dispatch(broken));
        assertEquals("The request body is not a AgentForm", invalid.message());

        router.onError(IllegalArgumentException.class, e -> UiResponse.forbidden());
        assertInstanceOf(UiResponse.Forbidden.class, router.dispatch(broken));
    }

    @Test
    void sendsPatchAndDoneUnderTheNamesClientsKnow() {
        var sent = new ArrayList<String>();
        UiEventSink sink = new UiEventSink() {
            public void send(String event, Object data) { sent.add(event + "=" + UiEventSink.text(data)); }
            public void send(String event, long id, Object data) { send(event, data); }
            public void heartbeat() { }
            public void close() { }
            public void onClose(Runnable whenClosed) { }
        };
        sink.patch(UiPatch.of());
        sink.done();
        assertEquals(java.util.List.of("patch={\"patches\":[]}", "done="), sent);
    }

    @Test
    void readsQueryValuesAndTheSession() {
        var request = UiRequest.of(SAVE).query("page", "2").query("tag", "a", "b").value("namespace", "acme").build();

        assertEquals(2, request.query("page", 1));
        assertEquals(1, request.query("size", 1));
        assertEquals("fallback", request.query("q", "fallback"));
        assertEquals(java.util.List.of("a", "b"), request.queries("tag"));
        assertEquals("acme", request.value("namespace", String.class));

        var counter = request.session().get("counter", () -> new int[1]);
        counter[0]++;
        assertEquals(1, request.session().get("counter", () -> new int[1])[0]);
    }

    @Test
    void framesEventsForTheWire() {
        assertEquals("event: delta\nid: 4\ndata: {\"text\":\"hi\"}\n\n",
                UiEventSink.frame("delta", 4L, Map.of("text", "hi")));
        assertEquals("event: log\ndata: one\ndata: two\n\n", UiEventSink.frame("log", null, "one\ntwo"));
    }
}
