package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiToast;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The adapter behind a real Tomcat, found by Spring Boot's auto-configuration
 * alone: what a mock servlet cannot show — events arriving while the stream
 * is still open, and the server noticing that the client has gone.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.forward-headers-strategy=framework")
@org.junit.jupiter.api.Timeout(30)
class UiEndpointTomcatTest {

    static final UiRoute WATCH = UiRoute.post("/watch").streaming();
    static final UiRoute SAVE = UiRoute.post("/save");

    static final BlockingQueue<UiEventSink> SINKS = new ArrayBlockingQueue<>(4);

    record Form(String name) {
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @org.springframework.context.annotation.Import(OldController.class)
    static class App {
        /** The application's mapper: the adapter must read bodies with it, not with its own. */
        @Bean
        com.fasterxml.jackson.databind.ObjectMapper applicationMapper() {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .configure(com.fasterxml.jackson.databind.MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES, true);
        }

        record Tagged(String name, java.util.List<String> tags) {
        }

        @Bean
        UiEndpoints tags() {
            return router -> router.handle(UiRoute.post("/tags"), r -> {
                Tagged tagged = r.body(Tagged.class);
                return UiResponse.patch(UiPatch.of().toast(UiToast.success(tagged.name() + " " + r.fields("tags"))));
            });
        }
        @Bean
        UiEndpoints endpoints() {
            return router -> router
                    .handle(WATCH, r -> UiResponse.stream("stock", "Stock", "/agents", SINKS::add))
                    .handle(SAVE, r -> UiResponse.patch(UiPatch.of().toast(UiToast.success(r.body(Form.class).name()))))
                    .handle(UiRoute.get("/items/{id}/"), r -> UiResponse.text("item " + r.path("id")))
                    .handle(UiRoute.get("/screen"), r -> UiResponse.page(ai.mindconnect.ui.model.UiPage.show(
                            new ai.mindconnect.ui.model.UiText())));
        }

        /** The application's shell, by the host the browser addressed. */
        @Bean
        ai.mindconnect.ui.endpoint.UiAppShell shell() {
            return (request, page) -> UiResponse.html("<html>" + request.host() + "</html>");
        }

        @Bean
        ai.mindconnect.ui.endpoint.spring.grouped.AdminEndpoints admin() {
            return new ai.mindconnect.ui.endpoint.spring.grouped.AdminEndpoints();
        }

        @Bean
        ShopEndpoints shop() {
            return new ShopEndpoints();
        }

        /** Around the admin package only: the shop's routes must never see it. */
        @Bean
        UiEndpointFilter adminOnly() {
            return UiEndpointFilter.inPackage("ai.mindconnect.ui.endpoint.spring.grouped", (request, next) -> {
                var response = next.handle(request);
                return response instanceof UiResponse.Text text ? UiResponse.text("[admin] " + text.text()) : response;
            });
        }

        @Bean
        UiRouterCustomizer errors() {
            return router -> router
                    .handle(UiRoute.get("/missing"), r -> { throw new java.util.NoSuchElementException(); })
                    .onError(java.util.NoSuchElementException.class, e -> UiResponse.notFound());
        }
    }

    /** A controller on the address of a UI endpoint, as during a migration, and one on an address of its own. */
    @org.springframework.web.bind.annotation.RestController
    static class OldController {
        @org.springframework.web.bind.annotation.PostMapping("/save")
        String save() {
            return "old";
        }

        @org.springframework.web.bind.annotation.GetMapping("/old")
        String old() {
            return "old";
        }

        @org.springframework.web.bind.annotation.GetMapping("/old-screen")
        ai.mindconnect.ui.model.UiPage oldScreen() {
            return ai.mindconnect.ui.model.UiPage.show(new ai.mindconnect.ui.model.UiText());
        }

        @org.springframework.web.bind.annotation.GetMapping("/shop/home/")
        String home() {
            return "old";
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    java.util.List<org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping> mappings;

    @Test
    void saysWhichControllerMethodAnEndpointHasTakenThePlaceOf() {
        assertEquals(java.util.Set.of("POST /save is answered by a UI endpoint and by OldController#save;"
                        + " the endpoint is asked first, the controller method is never called",
                        "GET /shop/home/ is answered by a UI endpoint and by OldController#home;"
                        + " the endpoint is asked first, the controller method is never called"),
                java.util.Set.copyOf(UiEndpointAutoConfiguration.shadowed(router, mappings)));
    }

    @Test
    void keepsEveryValueOfAFormFieldAndReadsWithTheApplicationsMapper() throws Exception {
        var form = client.send(to("/tags").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("tags=a&tags=b&NAME=billing")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertTrue(form.body().contains("billing [a, b]"), form.body());
    }

    @LocalServerPort
    int port;

    @Autowired
    ai.mindconnect.ui.endpoint.UiRouter router;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    @Test
    void aGroupFilterGoesAroundTheEndpointClassesItPicksAndNoOthers() throws Exception {
        assertEquals("[admin] /admin/home", client.send(to("/admin/home").build(), HttpResponse.BodyHandlers.ofString()).body());
        assertEquals("/shop/home", client.send(to("/shop/home").build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    @Test
    void theAutoConfigurationMountsTheEndpoints() throws Exception {
        assertEquals(8, router.routes().size());
        assertEquals(404, client.send(to("/missing").build(), HttpResponse.BodyHandlers.discarding()).statusCode());
        var response = client.send(to("/save").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"ada\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("ada"), response.body());
    }

    @Test
    void answersABrowserWithTheShellOfTheHostItAddressedAndTheAppWithThePage() throws Exception {
        var shell = client.send(to("/screen").header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8").build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals("<html>127.0.0.1</html>", shell.body());
        assertTrue(shell.headers().firstValue("Content-Type").orElseThrow().startsWith("text/html"));
        var proxied = client.send(to("/screen").header("Accept", "text/html").header("X-Forwarded-Host", "brand.example:443")
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals("<html>brand.example</html>", proxied.body());
        var page = client.send(to("/screen").header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(page.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"), page.body());
    }

    @Test
    void answersABrowserWithTheShellWhereAControllerServesThePage() throws Exception {
        var shell = client.send(to("/old-screen").header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8").build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, shell.statusCode());
        assertEquals("<html>127.0.0.1</html>", shell.body());
        assertTrue(shell.headers().firstValue("Content-Type").orElseThrow().startsWith("text/html"));
        var page = client.send(to("/old-screen").header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(page.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"), page.body());
        assertEquals("old", client.send(to("/old").header("Accept", "text/html,*/*;q=0.8").build(),
                HttpResponse.BodyHandlers.ofString()).body());
    }

    @Test
    void answersAPathWithAndWithoutATrailingSlash() throws Exception {
        for (String path : java.util.List.of("/items/7", "/items/7/")) {
            assertEquals("item 7", client.send(to(path).build(), HttpResponse.BodyHandlers.ofString()).body());
        }
        assertEquals("/shop/home", client.send(to("/shop/home/").build(), HttpResponse.BodyHandlers.ofString()).body());
        var saved = client.send(to("/save/").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"ada\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(saved.body().contains("ada"), saved.body());
    }

    @Test
    void eventsArriveWhileTheStreamIsOpenAndItEndsWhenTheSinkCloses() throws Exception {
        HttpResponse<InputStream> response = client.send(
                to("/watch").POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofInputStream());
        assertEquals("stock", response.headers().firstValue("Sui-Stream-Channel").orElseThrow());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("text/event-stream"));

        UiEventSink sink = SINKS.poll(5, TimeUnit.SECONDS);
        assertNotNull(sink);
        var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));

        // The headers above arrived before any event was sent: the adapter opens with a heartbeat.
        assertEquals(":heartbeat", reader.readLine());
        assertEquals("", reader.readLine());

        // One at a time: each must be readable before the next is sent, or it was buffered, not streamed.
        sink.send("delta", 1, java.util.Map.of("text", "hi"));
        assertEquals("event:delta", reader.readLine());
        assertEquals("id:1", reader.readLine());
        assertEquals("data:{\"text\":\"hi\"}", reader.readLine());
        assertEquals("", reader.readLine());

        sink.heartbeat();
        assertEquals(":heartbeat", reader.readLine());
        assertEquals("", reader.readLine());

        var closed = new CountDownLatch(1);
        sink.onClose(closed::countDown);
        sink.close();
        assertEquals(null, reader.readLine());
        assertTrue(closed.await(5, TimeUnit.SECONDS));
    }

    @Test
    void theSinkLearnsThatTheClientHasGone() throws Exception {
        HttpResponse<InputStream> response = client.send(
                to("/watch").POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofInputStream());
        UiEventSink sink = SINKS.poll(5, TimeUnit.SECONDS);
        assertNotNull(sink);
        var closed = new CountDownLatch(1);
        sink.onClose(closed::countDown);

        response.body().close();

        // The server only finds out when it next writes; a heartbeat is exactly that write.
        for (int i = 0; i < 50 && closed.getCount() > 0; i++) {
            sink.heartbeat();
            Thread.sleep(100);
        }
        assertTrue(closed.await(1, TimeUnit.SECONDS), "onClose did not run after the client left");
    }
}
