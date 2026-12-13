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
        assertThrows(IllegalStateException.class, () -> router.handle(UiRoute.post("/agents/"), r -> null));
    }

    @Test
    void findsARouteWithOrWithoutATrailingSlash() {
        var router = new UiRouter().handle(SAVE, r -> UiResponse.notFound()).handle(UiRoute.get("/"), r -> UiResponse.notFound());
        assertEquals(SAVE, router.find("POST", "/agents/").orElseThrow().route());
        assertEquals("/", router.find("GET", "/").orElseThrow().route().path());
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
    void showsAFilterTheAnswerWithoutHeadersAndKeepsThemAroundWhatItAnswers() throws Exception {
        var shown = new ArrayList<UiResponse>();
        var layout = UiPage.show(new UiText());
        var router = new UiRouter()
                .filter((r, next) -> next.handle(r).withHeader("X-Frame-Options", "DENY").withHeader("X-Outer", "1"))
                .filter((r, next) -> {
                    UiResponse response = next.handle(r);
                    shown.add(response);
                    return response instanceof UiResponse.Page ? UiResponse.page(layout).withHeader("X-Frame-Options", "SAMEORIGIN")
                            : response;
                })
                .handle(DETAIL, r -> UiResponse.page(UiPage.show(new UiText())).withHeader("ETag", "\"1\"")
                        .withHeader("X-Frame-Options", "ALLOW").cacheFor(java.time.Duration.ofMinutes(1)));

        var answer = assertInstanceOf(UiResponse.WithHeaders.class,
                router.dispatch(UiRequest.of(DETAIL).path("name", "a").build()));
        assertInstanceOf(UiResponse.Page.class, shown.get(0));
        assertSame(layout, assertInstanceOf(UiResponse.Page.class, answer.response()).page());
        assertEquals(Map.of("ETag", "\"1\"", "X-Frame-Options", "DENY", "X-Outer", "1"), Map.copyOf(answer.headers()));
        assertEquals(java.time.Duration.ofMinutes(1), answer.caching().duration());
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
    void worksOutALazyHostValueOnceAndOnlyWhenRead() {
        var asked = new int[1];
        var request = UiRequest.of(SAVE)
                .value("tenant", () -> "acme" + ++asked[0])
                .value(Integer.class, () -> 42)
                .build();
        assertEquals(0, asked[0]);
        assertEquals("acme1", request.value("tenant", String.class));
        assertEquals("acme1", request.value("tenant", String.class));
        assertEquals(42, request.value(Integer.class));
        assertEquals(null, request.value(Long.class));
    }

    @Test
    void runsAGroupsFiltersAroundItsOwnRoutesOnly() throws Exception {
        var seen = new ArrayList<String>();
        UiFilter all = (r, next) -> { seen.add("all"); return next.handle(r); };
        UiFilter admin = (r, next) -> { seen.add("admin"); return next.handle(r); };
        UiFilter newOnly = UiFilter.only(route -> route.path().endsWith("/new"),
                (r, next) -> { seen.add("new"); return next.handle(r); });
        var router = new UiRouter()
                .filter(all).filter(newOnly)
                .add(r -> r.handle(DETAIL, request -> UiResponse.notFound()), admin)
                .add(r -> r.handle(NEW, request -> UiResponse.notFound()));

        router.dispatch(UiRequest.of(DETAIL).path("name", "x").build());
        assertEquals(java.util.List.of("all", "admin"), seen);
        seen.clear();
        router.dispatch(UiRequest.of(NEW).build());
        assertEquals(java.util.List.of("all", "new"), seen);
    }

    record Tagged(String name, java.util.List<String> tags) {
    }

    @Test
    void keepsEveryValueOfAFormFieldThatWasSentMoreThanOnce() {
        var request = UiRequest.of(SAVE).fields(Map.of(
                "name", java.util.List.of("billing"), "tags", java.util.List.of("a", "b"))).build();
        assertEquals(java.util.List.of("a", "b"), request.fields("tags"));
        assertEquals("a", request.form().get("tags"));
        assertEquals(new Tagged("billing", java.util.List.of("a", "b")), request.body(Tagged.class));
        assertEquals(java.util.List.of("a", "b"), request.body(Map.class).get("tags"));

        // One ticked checkbox is still a list where the type asks for one.
        var one = UiRequest.of(SAVE).form(Map.of("name", "billing", "tags", "a")).build();
        assertEquals(new Tagged("billing", java.util.List.of("a")), one.body(Tagged.class));
    }

    @Test
    void refusesAMissingBodyWhereOneIsRequiredAndReadsWithTheHostsMapper() throws Exception {
        var router = new UiRouter().handle(SAVE, r -> UiResponse.patch(UiPatch.of().toast(
                ai.mindconnect.ui.model.UiToast.success(r.requireBody(AgentForm.class).name()))));
        var invalid = assertInstanceOf(UiResponse.Invalid.class, router.dispatch(UiRequest.of(SAVE).build()));
        assertEquals("The request has no body", invalid.message());

        // The host's mapper decides how a body is read: this one knows names in upper case.
        var shouting = new com.fasterxml.jackson.databind.ObjectMapper()
                .setPropertyNamingStrategy(com.fasterxml.jackson.databind.PropertyNamingStrategies.UPPER_SNAKE_CASE);
        var request = UiRequest.of(SAVE).json("{\"NAME\":\"billing\",\"RETRIES\":2}").mapper(shouting).build();
        assertEquals(new AgentForm("billing", 2), request.body(AgentForm.class));
    }

    @Test
    void readsQueryValuesAndTheSession() {
        var request = UiRequest.of(SAVE).query("page", "2").query("tag", "a", "b").value("namespace", "acme").build();

        assertEquals(2, request.query("page", 1));
        assertEquals(1, request.query("size", 1));
        assertEquals("fallback", request.query("q", "fallback"));
        assertEquals(java.util.List.of("a", "b"), request.queries("tag"));
        assertEquals(java.util.List.of("page", "tag"), java.util.List.copyOf(request.queries().keySet()));
        assertEquals(java.util.List.of("a", "b"), request.queries().get("tag"));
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

    @Test
    void sendsATriggerAsTheEventTheClientFires() {
        var sent = new java.util.ArrayList<String>();
        UiEventSink sink = new UiEventSink() {
            public void send(String event, Object data) { sent.add(UiEventSink.frame(event, null, data)); }
            public void send(String event, long id, Object data) { }
            public void heartbeat() { }
            public void close() { }
            public void onClose(Runnable whenClosed) { }
        };
        sink.trigger(ai.mindconnect.ui.model.UiTrigger.api("POST", "/refresh"));
        assertEquals(java.util.List.of(
                "event: trigger\ndata: {\"url\":\"/refresh\",\"method\":\"POST\",\"behavior\":\"APPLY_RESPONSE\"}\n\n"), sent);
    }

    @Test
    void answersABrowserThatLoadsAPageWithTheShell() throws Exception {
        var shown = new ArrayList<UiResponse>();
        var router = new UiRouter()
                .shell((r, page) -> UiResponse.html("<html>" + r.host() + "</html>"))
                .filter((r, next) -> {
                    UiResponse response = next.handle(r);
                    shown.add(response);
                    return response;
                })
                .handle(DETAIL, r -> UiResponse.page(UiPage.show(new UiText())).withHeader("ETag", "\"1\""))
                .handle(SAVE, r -> UiResponse.page(UiPage.show(new UiText())))
                .handle(UiRoute.get("/export"), r -> UiResponse.text("a,b", "text/csv"))
                .handle(UiRoute.get("/missing"), r -> UiResponse.notFound());
        String browser = "text/html,application/xhtml+xml,*/*;q=0.8";

        var shell = router.dispatch(UiRequest.of(DETAIL).path("name", "a").header("Accept", browser).host("b.example").build());
        assertEquals(new UiResponse.Text("<html>b.example</html>", "text/html"), shell);
        assertInstanceOf(UiResponse.Page.class, shown.get(0));

        var json = router.dispatch(UiRequest.of(DETAIL).path("name", "a").header("Accept", "application/json").build());
        assertInstanceOf(UiResponse.Page.class, assertInstanceOf(UiResponse.WithHeaders.class, json).response());
        assertInstanceOf(UiResponse.Page.class, router.dispatch(UiRequest.of(SAVE).header("Accept", browser).build()));
        assertInstanceOf(UiResponse.Text.class, router.dispatch(UiRequest.of(UiRoute.get("/export")).header("Accept", browser).build()));
        assertInstanceOf(UiResponse.NotFound.class, router.dispatch(UiRequest.of(UiRoute.get("/missing")).header("Accept", browser).build()));
    }
}
