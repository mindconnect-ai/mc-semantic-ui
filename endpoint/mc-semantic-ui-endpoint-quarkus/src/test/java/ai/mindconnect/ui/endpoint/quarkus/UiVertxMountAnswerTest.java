package ai.mindconnect.ui.endpoint.quarkus;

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

/** The answers beyond pages and patches, and what travels beside an answer, over a Vert.x server. */
class UiVertxMountAnswerTest {

    private VertxServer server;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws Exception {
        var node = new UiText();
        node.setText("prices");
        var router = new UiRouter()
                .handle(UiRoute.delete("/streams/{id}"), r -> UiResponse.done())
                .handle(UiRoute.get("/streams"), r -> UiResponse.json(List.of(Map.of("channelId", "c1"))))
                .handle(UiRoute.get("/prices"), r -> UiResponse.json(node))
                .handle(UiRoute.post("/shown/{id}"), r -> {
                    r.session().put("shown", "-".equals(r.path("id")) ? null : r.path("id"));
                    return UiResponse.text(r.session().get("shown", () -> "none"));
                })
                .handle(UiRoute.get("/shown"), r -> UiResponse.text(String.valueOf(r.session().<String>get("shown"))))
                .handle(UiRoute.get("/who"), r -> UiResponse.unauthorized("<a>Sign in</a>", "text/html"))
                .handle(UiRoute.get("/tag"), r -> UiResponse.text(r.header("if-none-match") + " " + r.header("X-Missing")))
                .handle(UiRoute.get("/file"), r -> UiResponse.file("a.png", "image/png", 2,
                        () -> new ByteArrayInputStream(new byte[] {1, 2})).inline().cacheFor(Duration.ofHours(1)))
                .handle(UiRoute.get("/icons"), r -> UiResponse.json(List.of("add"))
                        .cacheFor(Duration.ofHours(1)).withHeader("cache-control", "max-age=86400"))
                .handle(UiRoute.get("/text"), r -> UiResponse.text("a,b").withHeader("Content-Type", "text/csv")
                        .withHeader("X-Frame-Options", "SAMEORIGIN").withHeader("X-Frame-Options", "DENY"))
                .handle(UiRoute.get("/gone"), r -> UiResponse.notFound("No such file").withHeader("X-Reason", "gone"))
                .handle(UiRoute.get("/done"), r -> UiResponse.done().withHeader("X-Reason", "done"))
                .handle(UiRoute.get("/brand"), r -> UiResponse.text(r.host() + " " + r.cookie("relogin")))
                .handle(UiRoute.get("/no-access"), r -> UiResponse.forbidden("<h1>No access</h1>", "text/html")
                        .withCookie(UiResponse.Cookie.of("relogin", "1").withMaxAge(Duration.ofMinutes(10))))
                .handle(UiRoute.get("/style"), r -> UiResponse.text("p{}", "text/css").cacheForEveryone(Duration.ofDays(1)))
                .handle(UiRoute.get("/agents"), r -> UiResponse.page(ai.mindconnect.ui.model.UiPage.show(node)))
                .shell((r, page) -> UiResponse.html("<html>shell of " + r.host() + "</html>"));
        server = VertxServer.start(router);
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
    void answersDoneWithoutABody() throws Exception {
        var answer = send(to("/streams/c1").DELETE());
        assertEquals(204, answer.statusCode());
        assertEquals("", answer.body());
    }

    @Test
    void readsFromTheSessionWithoutStartingOne() throws Exception {
        var answer = send(to("/shown"));
        assertEquals("null", answer.body());
        assertTrue(answer.headers().firstValue("Set-Cookie").isEmpty());
    }

    @Test
    void refusesTheUnknownCallerWithADocumentOfItsOwn() throws Exception {
        var answer = send(to("/who"));
        assertEquals(401, answer.statusCode());
        assertTrue(answer.headers().firstValue("Content-Type").orElseThrow().startsWith("text/html"));
        assertEquals("<a>Sign in</a>", answer.body());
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
    void answersAPathWithAndWithoutATrailingSlash() throws Exception {
        assertEquals("[{\"channelId\":\"c1\"}]", send(to("/streams/")).body());
        assertEquals(204, send(to("/streams/c1/").DELETE()).statusCode());
        assertEquals(404, send(to("/streams//")).statusCode());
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
        try (var limited = VertxServer.start(router, mount -> mount.maxBodySize(10))) {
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

    @Test
    void readsTheHostTheCallerAddressedAndItsCookies() throws Exception {
        assertEquals("127.0.0.1 1", send(to("/brand").header("Cookie", "relogin=1")).body());
    }

    @Test
    void refusesWithADocumentOfItsOwnAndSetsACookie() throws Exception {
        var refused = send(to("/no-access"));
        assertEquals(403, refused.statusCode());
        assertEquals("text/html; charset=utf-8", refused.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("<h1>No access</h1>", refused.body());
        assertEquals("relogin=1; Path=/; Max-Age=600; HttpOnly; SameSite=Lax",
                refused.headers().firstValue("Set-Cookie").orElseThrow());
    }

    @Test
    void letsASharedCacheKeepWhatIsTheSameForEveryone() throws Exception {
        assertEquals("public, max-age=86400", send(to("/style")).headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void answersABrowserWithTheShellAndTheAppWithThePage() throws Exception {
        var shell = send(to("/agents").header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8"));
        assertEquals("<html>shell of 127.0.0.1</html>", shell.body());
        assertEquals("text/html; charset=utf-8", shell.headers().firstValue("Content-Type").orElseThrow());
        var page = send(to("/agents").header("Accept", "application/json"));
        assertEquals("application/json", page.headers().firstValue("Content-Type").orElseThrow());
    }
}
