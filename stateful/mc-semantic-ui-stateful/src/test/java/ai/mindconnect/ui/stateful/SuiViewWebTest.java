package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiUpload;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.InputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The endpoints end to end over HTTP, on the JDK's server: the views of
 * {@link SuiViewEngineTest} registered on a {@link SuiViewEndpoint}, the
 * router mounted as any application would — once keeping the state on the
 * server, once in the client. A client keeps its session in its cookie jar; a
 * second client is somebody else.
 */
class SuiViewWebTest {

    /** Collects what an upload brought: field, file name and content of each file. */
    /** A page whose dialog holds a component, as the Spring demo's edit dialog does. */
    @SuiRoute("/edit")
    public static class EditView extends SuiView<EditView.Model> {
        public static class Model {
            Draft editing;
            int saves;
        }

        public static class Draft {
            String name = "draft";
        }

        public static class Editor extends SuiComponent<Draft> {
            final Event<Draft> saved = event();

            @Override
            protected UiNode render(Draft draft) {
                return UiStack.of(UiText.of(draft.name), on(UiAction.primary("Save")).click(e -> saved.fire(draft)));
            }
        }

        private final Editor editor = new Editor();

        public EditView() {
            on(editor.saved, (model, draft) -> {
                model.saves++;
                model.editing = null;
            });
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("Saved " + model.saves + " times"),
                    on(UiAction.secondary("Edit")).click(e -> model.editing = new Draft()),
                    on(dialog("Edit", editor.of(model.editing))).close(e -> model.editing = null));
        }
    }

    @SuiRoute("/upload")
    public static class UploadView extends SuiView<UploadView.Model> {
        public static class Model {
            List<String> received = new ArrayList<>();
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("received", String.join(",", model.received)),
                    on(UiUpload.of("drop", "Files")).upload(e -> {
                        for (var file : e.attachments()) {
                            try (InputStream in = file.content().open()) {
                                model.received.add(file.field() + "/" + file.name() + "="
                                        + new String(in.readAllBytes(), StandardCharsets.UTF_8) + " note=" + e.value("note"));
                            }
                        }
                    }));
        }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private final InMemoryViewStateStore clientModeStore = new InMemoryViewStateStore();
    private final Map<StateLocation, UiHttpServer> servers = new EnumMap<>(StateLocation.class);
    private UiHttpServer server;

    static SuiViewSettings settings(StateLocation location) {
        SuiViewSettings settings = SuiViewSettings.defaults().withStateLocation(location);
        return location == StateLocation.CLIENT ? settings.withClientStateKey(SuiViewEngineTest.KEY) : settings;
    }

    @BeforeEach
    void start() throws Exception {
        for (StateLocation location : StateLocation.values()) {
            var store = location == StateLocation.CLIENT ? clientModeStore : new InMemoryViewStateStore();
            var views = new SuiViewEndpoint(settings(location), store, new ObjectMapper().findAndRegisterModules())
                    .register(SuiViewEngineTest.CounterView::new)
                    .register(SuiViewEngineTest.OtherView::new)
                    .register(UploadView::new)
                    .register(EditView::new);
            servers.put(location, UiHttpServer.on(new UiRouter().add(views)).start());
        }
        server = servers.get(StateLocation.SERVER);
    }

    @AfterEach
    void stop() {
        servers.values().forEach(UiHttpServer::close);
    }

    // ── plumbing ───────────────────────────────────────────────────────────

    private HttpRequest.Builder to(String path) {
        return to(server, path);
    }

    private static HttpRequest.Builder to(UiHttpServer server, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return send(client, request);
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getJson(String path) throws Exception {
        return send(to(path).header("Accept", "application/json"));
    }

    private static HttpRequest.Builder json(HttpRequest.Builder request) {
        return request.header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
    }

    private JsonNode json(HttpResponse<String> response) throws Exception {
        return mapper.readTree(response.body());
    }

    private static String header(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name).orElse(null);
    }

    private String open(String route) throws Exception {
        HttpResponse<String> r = getJson(route);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(header(r, SuiViewEndpoint.VERSION_HEADER)).isEqualTo("1");
        String navigate = json(r).get("navigate").asText();
        assertThat(navigate).startsWith(route + "?_v=");
        return navigate.substring(navigate.indexOf("_v=") + 3);
    }

    /**
     * One browser tab running the SPA, with its own session: it addresses
     * events as the page's triggers do and sends back what the page and every
     * answer ask it to ({@code UiPage.requestHeaders}), the way the bus does.
     */
    private final class Tab {
        final UiHttpServer server;
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        /** The instance segment of the event URLs, as the page's triggers spell it. */
        String instance;
        /** The packet, while the client keeps the state. */
        String packet;

        Tab(StateLocation location) {
            this.server = servers.get(location);
        }

        JsonNode open(String route) throws Exception {
            HttpResponse<String> r = send(to(server, route).header("Accept", "application/json"));
            assertThat(r.statusCode()).isEqualTo(200);
            JsonNode page = mapper.readTree(r.body());
            String url = page.at("/node/children/1/onClick/url").asText(page.at("/node/children/1/onUpload/url").asText(""));
            instance = url.isEmpty() ? instance : url.split("/")[3];
            return page;
        }

        HttpRequest.Builder event(String node, String event, String query) {
            var request = to(server, "/sui/s/" + instance + "/" + node + "/" + event + query);
            return packet == null ? request : request.header(SuiViewEndpoint.STATE_HEADER, packet);
        }

        HttpRequest.Builder event(String node, String event) {
            return event(node, event, "");
        }

        HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
            HttpResponse<String> r = SuiViewWebTest.send(http, request);
            String next = header(r, SuiViewEndpoint.STATE_HEADER);
            if (next != null) packet = next;
            // A page brings its own triggers: on the server, they name the new instance.
            String navigate = r.body().startsWith("{") ? mapper.readTree(r.body()).path("navigate").asText() : "";
            if (navigate.contains("_v=")) instance = navigate.substring(navigate.indexOf("_v=") + 3);
            return r;
        }

        HttpResponse<String> click(String node) throws Exception {
            return send(json(event(node, "click")));
        }
    }

    // ── both modes ─────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theQueryAPageIsOpenedWithReachesItsInitialState(StateLocation location) throws Exception {
        JsonNode page = new Tab(location).open("/counter?start=7");
        assertThat(page.at("/node/children/0/text").asText()).isEqualTo("Clicked 7 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aJsonEventAnswersWithAPatch(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.open("/counter");
        HttpResponse<String> r = tab.click("plus-1-action");
        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode patch = json(r);
        assertThat(patch.get("patches")).hasSize(1);
        assertThat(patch.at("/patches/0/op").asText()).isEqualTo("MERGE");
        assertThat(patch.at("/patches/0/attributes/text").asText()).isEqualTo("Clicked 1 times");
        // The second click goes out with what the first answer left.
        assertThat(json(tab.click("plus-1-action")).at("/patches/0/attributes/text").asText()).isEqualTo("Clicked 2 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void jsonValuesReachTheHandler(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.open("/counter");
        HttpResponse<String> r = tab.send(tab.event("save-action", "click")
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"note\":\"from json\"}")));
        assertThat(json(r).at("/toasts/0/message").asText()).isEqualTo("saved");
        // Read and shown as typed: no patch (it would set the field back to "" had the value not arrived).
        assertThat(json(r).get("patches")).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void placeholdersInTheQueryReachTheHandlerAsPayload(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.instance = location == StateLocation.CLIENT ? "client" : null;
        JsonNode opened = tab.open("/other");
        tab.instance = opened.at("/node/children/1/rowActions/0/onClick/url").asText().split("/")[3];
        HttpResponse<String> r = tab.send(json(tab.event("pick-action", "click", "?row=p-carol")));
        assertThat(r.statusCode()).isEqualTo(200);
        // A tiny page: the row swap outweighs the budget, so a page comes back — showing the new name.
        JsonNode body = json(r);
        String text = body.has("patches") ? body.toString() : body.at("/node/children/0/text").asText();
        assertThat(text).contains("p-carol");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void uploadsArriveAsAttachmentsWithTheFormFields(StateLocation location) throws Exception {
        var tab = new Tab(location);
        JsonNode opened = tab.open("/upload");
        tab.instance = opened.at("/node/children/1/onUpload/url").asText().split("/")[3];
        String body = "--XX\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\nhello\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\nx,y\r\n--XX--\r\n";
        HttpResponse<String> r = tab.send(tab.event("drop", "upload")
                .header("Content-Type", "multipart/form-data; boundary=XX").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("files/a.csv=x,y note=hello");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anotherSessionCannotTouchTheInstance(StateLocation location) throws Exception {
        var owner = new Tab(location);
        owner.open("/counter");
        var stranger = new Tab(location);
        stranger.instance = owner.instance;
        stranger.packet = owner.packet;
        HttpResponse<String> r = stranger.click("plus-1-action");
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).contains("expired");
        // And the owner's instance is untouched.
        assertThat(json(owner.click("plus-1-action")).at("/patches/0/attributes/text").asText()).isEqualTo("Clicked 1 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anExpiredInstanceIsReopenedFromTheReferer(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.instance = location == StateLocation.CLIENT ? "client" : "does-not-exist";
        tab.packet = location == StateLocation.CLIENT ? "1.ZXhwaXJlZA.c2lnbmF0dXJl" : null;
        HttpResponse<String> r = tab.send(json(tab.event("plus-1-action", "click").header("Referer", "http://localhost/counter")));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json(r).get("navigate").asText()).startsWith("/counter");
        assertThat(json(r).at("/toasts/0/message").asText()).contains("expired");
        // The fresh page works.
        assertThat(json(tab.click("plus-1-action")).at("/patches/0/attributes/text").asText()).isEqualTo("Clicked 1 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDoubleClickOnTheBackdropClosesTheDialogOnce_theSecondCloseChangesNothing(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.open("/edit");
        tab.click("edit-action");
        HttpResponse<String> first = tab.send(json(tab.event("editing-dialog", "close")));
        assertThat(json(first).at("/patches/0/op").asText()).isEqualTo("REMOVE");
        for (int i = 0; i < 2; i++) {
            HttpResponse<String> again = tab.send(json(tab.event("editing-dialog", "close")));
            assertThat(again.statusCode()).isEqualTo(200);
            assertThat(json(again).get("patches")).isEmpty();
            assertThat(json(again).path("toasts")).isEmpty();
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDoubleClickOnSaveSavesOnce_theButtonIsGoneForTheSecond(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.open("/edit");
        tab.click("edit-action");
        assertThat(tab.click("editing.save-action").body()).contains("Saved 1 times");
        HttpResponse<String> again = tab.click("editing.save-action");
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json(again).get("patches")).isEmpty();
        assertThat(json(again).path("toasts")).isEmpty();
        assertThat(json(tab.click("edit-action")).toString()).contains("Saved 1 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anEventForAControlThePageNoLongerHasChangesNothing(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.open("/counter");
        HttpResponse<String> r = tab.click("nothing");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json(r).get("patches")).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aFailingHandlerReportsAnErrorToastAndKeepsTheState(StateLocation location) throws Exception {
        var tab = new Tab(location);
        tab.open("/counter");
        HttpResponse<String> r = tab.click("fail-action");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json(r).at("/toasts/0/level").asText()).isEqualTo("ERROR");
        assertThat(json(r).at("/toasts/0/message").asText()).isEqualTo("kaboom");
        assertThat(json(tab.click("plus-1-action")).at("/patches/0/attributes/text").asText()).isEqualTo("Clicked 1 times");
    }

    // ── the server keeps the state ─────────────────────────────────────────

    @Test
    void theSpaGetsAPageWhoseAddressNamesTheInstance() throws Exception {
        String id = open("/counter");
        HttpResponse<String> again = getJson("/counter?_v=" + id);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json(again).get("navigate").asText()).isEqualTo("/counter?_v=" + id);
        assertThat(json(again).at("/node/children/0/text").asText()).isEqualTo("Clicked 0 times");
    }

    @Test
    void anEventAnswerCarriesTheVersion() throws Exception {
        String id = open("/counter");
        HttpResponse<String> r = send(json(to("/sui/s/" + id + "/plus-1-action/click")));
        assertThat(header(r, SuiViewEndpoint.VERSION_HEADER)).isEqualTo("2");
        assertThat(header(r, SuiViewEndpoint.STATE_HEADER)).isNull();
    }

    @Test
    void aBrowserWithoutScriptIsRedirectedToTheInstance() throws Exception {
        HttpResponse<String> r = send(to("/counter").header("Accept", "text/html"));
        assertThat(r.statusCode()).isEqualTo(303);
        assertThat(header(r, "Location")).startsWith("/counter?_v=");
    }

    @Test
    void aFormPostIsAppliedAndRedirectedBack_toastsWaitForThePage() throws Exception {
        String id = open("/counter");
        HttpResponse<String> r = send(to("/sui/s/" + id + "/save-action/click")
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "text/html")
                .POST(HttpRequest.BodyPublishers.ofString("note=" + URLEncoder.encode("hi there", StandardCharsets.UTF_8))));
        assertThat(r.statusCode()).isEqualTo(303);
        assertThat(header(r, "Location")).isEqualTo("/counter?_v=" + id);
        HttpResponse<String> page = getJson("/counter?_v=" + id);
        assertThat(json(page).at("/toasts/0/message").asText()).isEqualTo("saved");
        assertThat(json(page).at("/node/children/6/fields/0/value").asText()).isEqualTo("hi there");
    }

    @Test
    void anotherSessionOpeningTheAddressGetsAnInstanceOfItsOwn() throws Exception {
        String id = open("/counter");
        HttpClient stranger = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        HttpResponse<String> r = send(stranger, to("/counter?_v=" + id).header("Accept", "application/json"));
        assertThat(json(r).get("navigate").asText()).startsWith("/counter?_v=").isNotEqualTo("/counter?_v=" + id);
    }

    // ── the client keeps the state ─────────────────────────────────────────

    @Test
    void thePageAndEveryAnswerCarryThePacket_theServerStoresNothing() throws Exception {
        var tab = new Tab(StateLocation.CLIENT);
        HttpResponse<String> opened = tab.send(to(tab.server, "/counter?start=3").header("Accept", "application/json"));
        JsonNode page = json(opened);
        assertThat(page.get("navigate").asText()).isEqualTo("/counter?start=3");
        assertThat(page.at("/requestHeaders/" + SuiViewEndpoint.STATE_HEADER).asText()).isEqualTo(tab.packet).isNotBlank();
        assertThat(header(opened, SuiViewEndpoint.VERSION_HEADER)).isNull();
        tab.instance = "client";

        String first = tab.packet;
        HttpResponse<String> r = tab.click("plus-1-action");
        assertThat(header(r, SuiViewEndpoint.STATE_HEADER)).isNotEqualTo(first);
        tab.click("dialog-action");
        tab.send(json(tab.event("away", "click")));
        assertThat(clientModeStore.size()).isZero();
    }

    @Test
    void aTamperedPacketFindsThePageExpired() throws Exception {
        var tab = new Tab(StateLocation.CLIENT);
        tab.open("/counter");
        tab.packet = tab.packet.substring(0, tab.packet.length() - 2) + (tab.packet.endsWith("AA") ? "BB" : "AA");
        HttpResponse<String> r = tab.click("plus-1-action");
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).contains("expired");
    }

    @Test
    void aBrowserWithoutScriptGetsThePageAtItsOwnAddress() throws Exception {
        HttpResponse<String> r = send(to(servers.get(StateLocation.CLIENT), "/counter?start=2").header("Accept", "text/html"));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(header(r, "Location")).isNull();
    }

    @Test
    void aFormPostWithoutThePacketStartsThePageOver() throws Exception {
        HttpResponse<String> r = send(to(servers.get(StateLocation.CLIENT), "/sui/s/client/save-action/click")
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "text/html")
                .header("Referer", "http://localhost/counter")
                .POST(HttpRequest.BodyPublishers.ofString("note=hi")));
        assertThat(r.statusCode()).isEqualTo(303);
        assertThat(header(r, "Location")).isEqualTo("/counter");
    }

    @Test
    void clientStateWithoutAKeyFailsWhenTheEndpointIsBuilt() {
        assertThatThrownBy(() -> new SuiViewEndpoint(SuiViewSettings.defaults().withStateLocation(StateLocation.CLIENT),
                new InMemoryViewStateStore(), new ObjectMapper()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("key");
    }
}
