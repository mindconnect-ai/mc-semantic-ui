package ai.mindconnect.ui.endpoint.jdk;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.ssr.SuiHtmlDocument;
import ai.mindconnect.ui.ssr.SuiServerRenderer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiHttpServerTest {

    static final UiRoute DETAIL = UiRoute.get("/agents/{name}");
    static final UiRoute NEW = UiRoute.get("/agents/new");
    static final UiRoute SAVE = UiRoute.post("/agents");
    static final UiRoute DELETE = UiRoute.delete("/agents/{name}");
    static final UiRoute EXPORT = UiRoute.get("/export").download();
    static final UiRoute IMPORT = UiRoute.post("/import").upload();
    static final UiRoute ATTACH = UiRoute.post("/attach").upload();
    static final UiRoute WATCH = UiRoute.post("/watch").streaming();
    static final UiRoute COUNT = UiRoute.post("/count");
    static final UiRoute BROKEN = UiRoute.get("/broken");

    record AgentForm(String name, int retries) {
    }

    record AttachOptions(boolean index, boolean silent, String note, String folder) {
    }

    private UiHttpServer server;
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private final CompletableFuture<UiEventSink> sink = new CompletableFuture<>();

    @BeforeEach
    void start() throws Exception {
        var router = new UiRouter()
                .handle(DETAIL, r -> "billing bot".equals(r.path("name"))
                        ? UiResponse.page(page(r.path("name") + " q=" + r.query("q") + " ns=" + r.value("namespace", String.class)))
                        : UiResponse.notFound())
                .handle(NEW, r -> UiResponse.page(page("new agent")))
                .handle(SAVE, r -> {
                    var form = r.body(AgentForm.class);
                    return UiResponse.patch(UiPatch.of().toast(UiToast.success(form.name() + ":" + form.retries())));
                })
                .handle(DELETE, r -> UiResponse.navigate(NEW.url()))
                .handle(EXPORT, r -> UiResponse.file("agents ä.csv", "text/csv", -1,
                        () -> new ByteArrayInputStream("a,b".getBytes(StandardCharsets.UTF_8))))
                .handle(IMPORT, r -> {
                    var file = r.uploads().get(0);
                    try (var in = file.content().open()) {
                        return UiResponse.patch(UiPatch.of().toast(UiToast.success(file.field() + "/" + file.name() + "="
                                + new String(in.readAllBytes(), StandardCharsets.UTF_8) + " note=" + r.form().get("note"))));
                    }
                })
                .handle(ATTACH, r -> {
                    var options = r.body(AttachOptions.class);
                    return UiResponse.patch(UiPatch.of().toast(UiToast.success(r.uploads().get(0).name()
                            + " index=" + options.index() + " silent=" + options.silent()
                            + " note=" + options.note() + " folder=" + options.folder())));
                })
                .handle(UiRoute.get("/answer/{kind}"), r -> switch (r.path("kind")) {
                    case "text" -> UiResponse.text("# Hällo", "text/markdown");
                    case "plain" -> UiResponse.text("hi");
                    case "busy" -> UiResponse.unavailable("Traces are not enabled");
                    case "failed" -> UiResponse.failed("Compression failed");
                    case "large" -> UiResponse.tooLarge("Archive exceeds 200 MB");
                    case "gone" -> UiResponse.notFound("No such skill");
                    case "zip" -> UiResponse.file("all.zip", "application/zip", out -> out.write(new byte[] {80, 75, 3}));
                    case "inline" -> UiResponse.file("a.txt", "not a type", 2,
                            () -> new ByteArrayInputStream(new byte[] {104, 105})).inline();
                    default -> UiResponse.notFound();
                })
                .handle(WATCH, r -> UiResponse.stream("stock", "Stock", "/agents", sink::complete))
                .handle(COUNT, r -> {
                    int[] counter = r.session().get("counter", () -> new int[1]);
                    return UiResponse.patch(UiPatch.of().toast(UiToast.success("n=" + ++counter[0])));
                })
                .handle(BROKEN, r -> {
                    throw new IllegalStateException("boom");
                });
        server = UiHttpServer.on(router)
                .html(new SuiHtmlDocument(new SuiServerRenderer())::render)
                .customize((exchange, request) -> request.value("namespace", "acme"))
                .start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private static UiPage page(String text) {
        var node = new UiText();
        node.setText(text);
        return UiPage.show(node);
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void servesAPageAsJsonOrHtml() throws Exception {
        var json = send(to("/agents/billing%20bot?q=x").header("Accept", "application/json"));
        assertEquals(200, json.statusCode());
        assertTrue(json.body().contains("\"type\":\"page\""), json.body());
        assertTrue(json.body().contains("billing bot q=x ns=acme"), json.body());

        var html = send(to("/agents/billing%20bot").header("Accept", "text/html,*/*"));
        assertTrue(html.headers().firstValue("Content-Type").orElseThrow().startsWith("text/html"));
        assertTrue(html.body().contains("<div id=\"sui-root\">"), html.body());
        assertTrue(html.body().contains("billing bot"), html.body());
    }

    @Test
    void prefersTheLiteralRouteAndAnswersNotFoundAndErrors() throws Exception {
        assertTrue(send(to("/agents/new")).body().contains("new agent"));
        assertEquals(404, send(to("/agents/nobody")).statusCode());
        assertEquals(404, send(to("/no/such/route")).statusCode());
        var broken = send(to("/broken"));
        assertEquals(500, broken.statusCode());
        assertTrue(broken.body().contains("boom"));
    }

    @Test
    void readsTheBodyFromJsonAndFromAForm() throws Exception {
        var json = send(to("/agents").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"a\",\"retries\":2}")));
        assertTrue(json.body().contains("a:2"), json.body());

        var form = send(to("/agents").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("name=b+c&retries=5")));
        assertTrue(form.body().contains("b c:5"), form.body());

        var broken = send(to("/agents").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"retries\":\"many\"}")));
        assertEquals(400, broken.statusCode());
        assertEquals("The request body is not a AgentForm", broken.body());
    }

    @Test
    void navigatesWithSeeOther() throws Exception {
        var response = send(to("/agents/x").DELETE());
        assertEquals(303, response.statusCode());
        assertEquals("/agents/new", response.headers().firstValue("Location").orElseThrow());
    }

    @Test
    void aFormWithoutJavaScriptReachesADeleteRouteThroughTheMethodField() throws Exception {
        var response = send(to("/agents/x").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("_method=delete")));
        assertEquals(303, response.statusCode());
        assertEquals(404, send(to("/agents/x").POST(HttpRequest.BodyPublishers.noBody())).statusCode());
    }

    @Test
    void sendsTextAndRefusalsWithTheirStatusAndReason() throws Exception {
        var text = send(to("/answer/text"));
        assertEquals("# Hällo", text.body());
        assertEquals("text/markdown; charset=utf-8", text.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("text/plain; charset=utf-8", send(to("/answer/plain")).headers().firstValue("Content-Type").orElseThrow());
        for (var expected : java.util.Map.of("busy", 503, "failed", 500, "large", 413, "gone", 404).entrySet()) {
            assertEquals(expected.getValue(), send(to("/answer/" + expected.getKey())).statusCode());
        }
        assertEquals("Traces are not enabled", send(to("/answer/busy")).body());
        assertEquals("No such skill", send(to("/answer/gone")).body());
    }

    @Test
    void sendsAWrittenFileWithoutALengthAndAnInlineOneForTheBrowserToShow() throws Exception {
        var zip = client.send(to("/answer/zip").build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(3, zip.body().length);
        assertTrue(zip.headers().firstValue("Content-Length").isEmpty());
        assertEquals("nosniff", zip.headers().firstValue("X-Content-Type-Options").orElseThrow());
        var inline = send(to("/answer/inline"));
        assertEquals("hi", inline.body());
        assertEquals("application/octet-stream", inline.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("inline; filename*=UTF-8''a.txt", inline.headers().firstValue("Content-Disposition").orElseThrow());
    }

    @Test
    void sendsAFileAsAnAttachment() throws Exception {
        var response = send(to("/export"));
        assertEquals("a,b", response.body());
        assertEquals("text/csv", response.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("attachment; filename*=UTF-8''agents%20%C3%A4.csv",
                response.headers().firstValue("Content-Disposition").orElseThrow());
    }

    @Test
    void handsUploadsToTheHandler() throws Exception {
        String body = "--XX\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\nhellö\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\nx,y\r\nz\r\n--XX--\r\n";
        var response = send(to("/import").header("Content-Type", "multipart/form-data; boundary=XX")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
        assertTrue(response.body().contains("files/a.csv=x,y\\r\\nz note=hellö"), response.body());
    }

    /** What the UPLOAD behaviour sends for a trigger with a payload: the files, then the node's values as text. */
    @Test
    void readsTheValuesSentBesideAFileIntoTheBody() throws Exception {
        String body = "--XX\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\nx,y\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"index\"\r\n\r\ntrue\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"silent\"\r\n\r\nfalse\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\nQ3 report\r\n--XX--\r\n";
        var response = send(to("/attach").header("Content-Type", "multipart/form-data; boundary=XX")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
        assertTrue(response.body().contains("a.csv index=true silent=false note=Q3 report folder=null"), response.body());
    }

    @Test
    void keepsSessionStateBetweenCalls() throws Exception {
        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("n=1"));
        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("n=2"));
    }

    @Test
    void aCallThatKeepsNoStateCostsNoSession() throws Exception {
        var response = send(to("/agents/new"));
        assertTrue(response.headers().firstValue("Set-Cookie").isEmpty());
        assertEquals(0, server.sessions());
    }

    @Test
    void forgetsASessionThatWasIdleForLongerThanTheTimeout() throws Exception {
        server.close();
        var router = new UiRouter().handle(COUNT, r -> {
            int[] counter = r.session().get("counter", () -> new int[1]);
            return UiResponse.patch(UiPatch.of().toast(UiToast.success("n=" + ++counter[0])));
        });
        server = UiHttpServer.on(router).sessionTimeout(java.time.Duration.ofMillis(300)).start();

        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("n=1"));
        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("n=2"));
        Thread.sleep(600);
        // Same cookie, but the session behind it is gone: counting starts again, and the old one is dropped.
        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("n=1"));
        assertEquals(1, server.sessions());
    }

    @Test
    void streamsEventsUntilTheSinkIsClosed() throws Exception {
        var response = client.sendAsync(to("/watch").POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());

        var events = sink.get(5, TimeUnit.SECONDS);
        var closed = new CompletableFuture<Boolean>();
        events.onClose(() -> closed.complete(true));
        events.send("delta", 1, java.util.Map.of("text", "hi"));
        events.heartbeat();
        events.send("done", "bye");
        events.close();

        var done = response.get(5, TimeUnit.SECONDS);
        assertEquals("text/event-stream", done.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("stock", done.headers().firstValue("Sui-Stream-Channel").orElseThrow());
        assertEquals("event: delta\nid: 1\ndata: {\"text\":\"hi\"}\n\n: heartbeat\n\nevent: done\ndata: bye\n\n", done.body());
        assertTrue(closed.get(5, TimeUnit.SECONDS));
    }

    @Test
    void servesTheApplicationsOwnStaticFilesButNeverInsteadOfARoute() throws Exception {
        var script = send(to("/spa/bootstrap.js"));
        assertEquals(200, script.statusCode());
        assertTrue(script.headers().firstValue("Content-Type").orElseThrow().startsWith("text/javascript"));
        assertTrue(script.body().contains("SuiEventBus"));
        assertEquals(404, send(to("/spa/../application.properties")).statusCode());
        assertEquals(404, send(to("/spa/missing.js")).statusCode());
    }

    @Test
    void servesTheStylesheetFromTheClasspath() throws Exception {
        var css = send(to("/sui/sui.css"));
        assertEquals(200, css.statusCode());
        assertTrue(css.headers().firstValue("Content-Type").orElseThrow().startsWith("text/css"));
    }
}
