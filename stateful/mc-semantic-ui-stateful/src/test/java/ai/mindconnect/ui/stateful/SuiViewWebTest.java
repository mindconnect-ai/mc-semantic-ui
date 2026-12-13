package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiUpload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The endpoints end to end over HTTP, on the JDK's server: the views of
 * {@link SuiViewEngineTest} registered on a {@link SuiViewEndpoint}, the
 * router mounted as any application would. A client keeps its session in its
 * cookie jar; a second client is somebody else.
 */
class SuiViewWebTest {

    /** Collects what an upload brought: field, file name and content of each file. */
    @SuiRoute("/upload")
    public static class UploadView extends SuiView<UploadView.State> {
        public static class State {
            List<String> received = new ArrayList<>();
        }

        @Override
        protected State initialState(RouteParams params) {
            return new State();
        }

        @Override
        protected UiNode render(State s) {
            return UiStack.of("upload-root")
                    .child(UiText.of("received", String.join(",", s.received)))
                    .child(on(UiUpload.of("drop", "Files")).upload(e -> {
                        for (var file : e.attachments()) {
                            try (InputStream in = file.content().open()) {
                                s.received.add(file.field() + "/" + file.name() + "="
                                        + new String(in.readAllBytes(), StandardCharsets.UTF_8) + " note=" + e.value("note"));
                            }
                        }
                    }));
        }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private UiHttpServer server;

    @BeforeEach
    void start() throws Exception {
        var views = new SuiViewEndpoint()
                .register(SuiViewEngineTest.CounterView::new)
                .register(SuiViewEngineTest.OtherView::new)
                .register(UploadView::new);
        server = UiHttpServer.on(new UiRouter().add(views)).start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    // ── plumbing ───────────────────────────────────────────────────────────

    private HttpRequest.Builder to(String path) {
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

    // ── tests ──────────────────────────────────────────────────────────────

    @Test
    void theSpaGetsAPageWhoseAddressNamesTheInstance() throws Exception {
        String id = open("/counter");
        HttpResponse<String> again = getJson("/counter?_v=" + id);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json(again).get("navigate").asText()).isEqualTo("/counter?_v=" + id);
        assertThat(json(again).at("/node/children/0/text").asText()).isEqualTo("Clicked 0 times");
    }

    @Test
    void theQueryAPageIsOpenedWithReachesItsInitialState() throws Exception {
        HttpResponse<String> r = getJson("/counter?start=7");
        assertThat(json(r).at("/node/children/0/text").asText()).isEqualTo("Clicked 7 times");
    }

    @Test
    void aBrowserWithoutScriptIsRedirectedToTheInstance() throws Exception {
        HttpResponse<String> r = send(to("/counter").header("Accept", "text/html"));
        assertThat(r.statusCode()).isEqualTo(303);
        assertThat(header(r, "Location")).startsWith("/counter?_v=");
    }

    @Test
    void aJsonEventAnswersWithAPatch() throws Exception {
        String id = open("/counter");
        HttpResponse<String> r = send(json(to("/sui/s/" + id + "/inc/click")));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(header(r, SuiViewEndpoint.VERSION_HEADER)).isEqualTo("2");
        JsonNode patch = json(r);
        assertThat(patch.get("patches")).hasSize(1);
        assertThat(patch.at("/patches/0/op").asText()).isEqualTo("MERGE");
        assertThat(patch.at("/patches/0/attributes/text").asText()).isEqualTo("Clicked 1 times");
    }

    @Test
    void jsonValuesReachTheHandler() throws Exception {
        String id = open("/counter");
        HttpResponse<String> r = send(to("/sui/s/" + id + "/save-note/click")
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"note\":\"from json\"}")));
        assertThat(json(r).at("/toasts/0/message").asText()).isEqualTo("saved");
        HttpResponse<String> page = getJson("/counter?_v=" + id);
        assertThat(json(page).at("/node/children/6/fields/0/value").asText()).isEqualTo("from json");
    }

    @Test
    void aFormPostIsAppliedAndRedirectedBack_toastsWaitForThePage() throws Exception {
        String id = open("/counter");
        HttpResponse<String> r = send(to("/sui/s/" + id + "/save-note/click")
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "text/html")
                .POST(HttpRequest.BodyPublishers.ofString("note=" + URLEncoder.encode("hi there", StandardCharsets.UTF_8))));
        assertThat(r.statusCode()).isEqualTo(303);
        assertThat(header(r, "Location")).isEqualTo("/counter?_v=" + id);
        HttpResponse<String> page = getJson("/counter?_v=" + id);
        assertThat(json(page).at("/toasts/0/message").asText()).isEqualTo("saved");
        assertThat(json(page).at("/node/children/6/fields/0/value").asText()).isEqualTo("hi there");
    }

    @Test
    void placeholdersInTheQueryReachTheHandlerAsPayload() throws Exception {
        String id = open("/other");
        HttpResponse<String> r = send(json(to("/sui/s/" + id + "/pick/click?row=p-carol")));
        assertThat(r.statusCode()).isEqualTo(200);
        // A tiny page: the row swap outweighs the budget, so a page comes back — showing the new name.
        JsonNode body = json(r);
        String text = body.has("patches") ? body.toString() : body.at("/node/children/0/text").asText();
        assertThat(text).contains("p-carol");
    }

    @Test
    void uploadsArriveAsAttachmentsWithTheFormFields() throws Exception {
        String id = open("/upload");
        String body = "--XX\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\nhello\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\nx,y\r\n--XX--\r\n";
        HttpResponse<String> r = send(to("/sui/s/" + id + "/drop/upload")
                .header("Content-Type", "multipart/form-data; boundary=XX").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("files/a.csv=x,y note=hello");
    }

    @Test
    void anotherSessionCannotTouchTheInstance() throws Exception {
        String id = open("/counter");
        HttpClient stranger = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        HttpResponse<String> r = send(stranger, json(to("/sui/s/" + id + "/inc/click")));
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).contains("expired");
        // And the owner's instance is untouched.
        assertThat(json(getJson("/counter?_v=" + id)).at("/node/children/0/text").asText()).isEqualTo("Clicked 0 times");
    }

    @Test
    void anotherSessionOpeningTheAddressGetsAnInstanceOfItsOwn() throws Exception {
        String id = open("/counter");
        HttpClient stranger = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        HttpResponse<String> r = send(stranger, to("/counter?_v=" + id).header("Accept", "application/json"));
        assertThat(json(r).get("navigate").asText()).startsWith("/counter?_v=").isNotEqualTo("/counter?_v=" + id);
    }

    @Test
    void anExpiredInstanceIsReopenedFromTheReferer() throws Exception {
        HttpResponse<String> r = send(json(to("/sui/s/does-not-exist/inc/click")
                .header("Referer", "http://localhost/counter?_v=does-not-exist")));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json(r).get("navigate").asText()).startsWith("/counter?_v=");
        assertThat(json(r).at("/toasts/0/message").asText()).contains("expired");
    }

    @Test
    void anUnboundEventIsABadRequest() throws Exception {
        String id = open("/counter");
        assertThat(send(json(to("/sui/s/" + id + "/nothing/click"))).statusCode()).isEqualTo(400);
    }

    @Test
    void aFailingHandlerReportsAnErrorToastAndKeepsTheState() throws Exception {
        String id = open("/counter");
        HttpResponse<String> r = send(json(to("/sui/s/" + id + "/boom/click")));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json(r).at("/toasts/0/level").asText()).isEqualTo("ERROR");
        assertThat(json(r).at("/toasts/0/message").asText()).isEqualTo("kaboom");
        HttpResponse<String> page = getJson("/counter?_v=" + id);
        assertThat(json(page).at("/node/children/0/text").asText()).isEqualTo("Clicked 0 times");
    }
}
