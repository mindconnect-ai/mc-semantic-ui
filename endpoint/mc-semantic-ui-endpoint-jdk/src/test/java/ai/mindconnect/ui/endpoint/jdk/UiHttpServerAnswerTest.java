package ai.mindconnect.ui.endpoint.jdk;

import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiText;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The answers beyond pages and patches, and what travels beside an answer, over the JDK's server. */
class UiHttpServerAnswerTest {

    private UiHttpServer server;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws Exception {
        var node = new UiText();
        node.setText("prices");
        var router = new UiRouter()
                .handle(UiRoute.delete("/streams/{id}"), r -> UiResponse.noContent())
                .handle(UiRoute.get("/streams"), r -> UiResponse.json(List.of(Map.of("channelId", "c1"))))
                .handle(UiRoute.get("/prices"), r -> UiResponse.json(node))
                // What the processor writes for @UiGet({"", "/api"}) on @UiEndpoint("/registry").
                .handle(UiRoute.get("/registry"), r -> UiResponse.text("registries"))
                .handle(UiRoute.get("/registry/api"), r -> UiResponse.text("registries"))
                .handle(UiRoute.post("/shown/{id}"), r -> {
                    r.session().put("shown", "-".equals(r.path("id")) ? null : r.path("id"));
                    return UiResponse.text(r.session().get("shown", () -> "none"));
                })
                .handle(UiRoute.get("/tag"), r -> UiResponse.text(r.header("if-none-match") + " " + r.header("X-Missing")))
                .handle(UiRoute.get("/file"), r -> UiResponse.file("a.png", "image/png", 2,
                        () -> new ByteArrayInputStream(new byte[] {1, 2})).inline().cacheFor(Duration.ofHours(1)))
                .handle(UiRoute.get("/icons"), r -> UiResponse.json(List.of("add"))
                        .cacheFor(Duration.ofHours(1)).withHeader("cache-control", "max-age=86400"))
                .handle(UiRoute.get("/text"), r -> UiResponse.text("a,b").withHeader("Content-Type", "text/csv")
                        .withHeader("X-Frame-Options", "SAMEORIGIN").withHeader("X-Frame-Options", "DENY"))
                .handle(UiRoute.get("/gone"), r -> UiResponse.notFound("No such file").withHeader("X-Reason", "gone"))
                .handle(UiRoute.get("/done"), r -> UiResponse.noContent().withHeader("X-Reason", "done"));
        server = UiHttpServer.on(router).start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    }

    @Test
    void answersNoContentWithoutABody() throws Exception {
        var answer = send(to("/streams/c1").DELETE());
        assertEquals(204, answer.statusCode());
        assertEquals("", answer.body());
    }

    @Test
    void writesBareJsonAndANodeAsItsOwnJson() throws Exception {
        var list = send(to("/streams"));
        assertEquals(200, list.statusCode());
        assertEquals("application/json", list.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("[{\"channelId\":\"c1\"}]", list.body());
        var node = send(to("/prices"));
        assertTrue(node.body().contains("\"type\":\"text\""), node.body());
        assertTrue(node.body().contains("\"text\":\"prices\""), node.body());
    }

    @Test
    void sendsTheEndpointsHeadersWithAnyAnswer() throws Exception {
        var file = send(to("/file"));
        assertEquals("private, max-age=3600", file.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("image/png", file.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(List.of("max-age=86400"), send(to("/icons")).headers().allValues("Cache-Control"));
        var text = send(to("/text"));
        assertEquals(List.of("text/csv"), text.headers().allValues("Content-Type"));
        assertEquals(List.of("DENY"), text.headers().allValues("X-Frame-Options"));
        assertEquals("a,b", text.body());
        var gone = send(to("/gone"));
        assertEquals(404, gone.statusCode());
        assertEquals("gone", gone.headers().firstValue("X-Reason").orElseThrow());
        var done = send(to("/done"));
        assertEquals(204, done.statusCode());
        assertEquals("done", done.headers().firstValue("X-Reason").orElseThrow());
    }

    @Test
    void readsAHeaderByANameInAnyCase() throws Exception {
        assertEquals("\"7\" null", send(to("/tag").header("If-None-Match", "\"7\"")).body());
    }

    @Test
    void answersOneHandlerAtEachOfItsPaths() throws Exception {
        for (String path : List.of("/registry", "/registry/api")) {
            assertEquals("registries", send(to(path)).body());
        }
    }

    @Test
    void replacesAValueInTheSession() throws Exception {
        var withCookies = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build();
        for (String[] call : new String[][] {{"a", "a"}, {"b", "b"}, {"-", "none"}}) {
            var answer = withCookies.send(to("/shown/" + call[0]).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(call[1], answer.body());
        }
        assertEquals(1, server.sessions());
    }

    @Test
    void refusesABodyAboveTheLimitWithoutReadingIt() throws Exception {
        var router = new UiRouter()
                .handle(UiRoute.post("/upload").upload(), r -> UiResponse.text(r.uploads().size() + " files"))
                .handle(UiRoute.post("/note"), r -> UiResponse.text("no body read"));
        try (var limited = UiHttpServer.on(router).maxBodySize(10).start()) {
            String boundary = "b0undary";
            String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.txt\"\r\n\r\n"
                    + "x".repeat(100) + "\r\n--" + boundary + "--\r\n";
            java.util.function.Function<String, HttpRequest> post = path -> HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + limited.port() + path))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var refused = client.send(post.apply("/upload"), HttpResponse.BodyHandlers.ofString());
            assertEquals(413, refused.statusCode());
            assertEquals("The request is larger than the 10 bytes the server takes", refused.body());
            assertEquals("no body read", client.send(post.apply("/note"), HttpResponse.BodyHandlers.ofString()).body());
            var small = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + limited.port() + "/note"))
                    .POST(HttpRequest.BodyPublishers.ofString("tiny")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals("no body read", small.body());
        }
    }
}
