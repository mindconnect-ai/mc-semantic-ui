package ai.mindconnect.ui.endpoint.jdk;

import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiText;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
                .handle(UiRoute.get("/prices"), r -> UiResponse.json(node));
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
}
