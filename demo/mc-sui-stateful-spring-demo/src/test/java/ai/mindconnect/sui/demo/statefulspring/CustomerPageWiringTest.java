package ai.mindconnect.sui.demo.statefulspring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole wiring over real HTTP: page, click, validation, save, and the push
 * to a second browser. Shuts down at once: an open push stream would hold a
 * graceful shutdown for its whole timeout.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.shutdown=immediate")
class CustomerPageWiringTest {

    @LocalServerPort
    int port;

    final ObjectMapper mapper = new ObjectMapper();

    @Test
    void aClickOpensTheDialog_theAnnotationsCheckTheSave_andASecondBrowserHearsThePush() throws Exception {
        var alice = new Browser();
        var bob = new Browser();
        JsonNode bobsPage = bob.open("/customers");
        BlockingQueue<String> bobsStream = bob.listen(bobsPage.at("/activeStreams/0/resumeUrl").asText());

        JsonNode page = alice.open("/customers");
        String edit = find(page, "customers").at("/rowActions/0/onClick/url").asText();
        JsonNode opened = alice.post(edit.replace("{id}", "c2"), "{}");
        assertThat(opened.toString()).contains("Edit customer").contains("Grace Hopper");

        String save = find(opened, "customer-edit.save-action").at("/onClick/url").asText();
        JsonNode invalid = alice.post(save, "{\"customer-edit.name\":\"Grace\",\"customer-edit.email\":\"not-an-address\"}");
        assertThat(invalid.toString()).contains("must be a well-formed email address");

        JsonNode saved = alice.post(save, "{\"customer-edit.name\":\"Grace B. Hopper\",\"customer-edit.email\":\"grace@navy.example\"}");
        assertThat(saved.toString()).contains("Grace B. Hopper").contains("Customer saved.");

        String refresh = nextTrigger(bobsStream);
        assertThat(bob.post(refresh, "{}").toString()).contains("Grace B. Hopper");
    }

    @Test
    void theStartPageAtTheRootLinksToBothPages_andLeavesTheAssetsAlone() throws Exception {
        var browser = new Browser();
        JsonNode home = browser.open("/");
        assertThat(home.get("title").asText()).isEqualTo("Stateful Spring demo");
        assertThat(home.findValuesAsText("href")).contains("/customers", "/chat");
        assertThat(browser.open("/customers").findValuesAsText("href")).contains("/", "/chat");

        var html = browser.http.send(browser.to("/").header("Accept", "text/html").build(), HttpResponse.BodyHandlers.ofString());
        assertThat(html.statusCode()).isEqualTo(303);
        String address = html.headers().firstValue("Location").orElseThrow();
        assertThat(URI.create(address).getPath()).isEqualTo("/");
        assertThat(URI.create(address).getQuery()).startsWith("_v=");
        var shown = browser.http.send(browser.to("/?" + URI.create(address).getRawQuery()).header("Accept", "text/html").build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(shown.statusCode()).isEqualTo(200);
        assertThat(shown.body()).contains("href=\"/chat\"");
        assertThat(browser.http.send(browser.to("/sui/sui.css").build(), HttpResponse.BodyHandlers.ofString()).statusCode())
                .isEqualTo(200);
    }

    private String nextTrigger(BlockingQueue<String> stream) throws Exception {
        for (String event; (event = stream.poll(5, TimeUnit.SECONDS)) != null; ) {
            if (event.startsWith("trigger ")) return mapper.readTree(event.substring(8)).get("url").asText();
        }
        throw new AssertionError("no push trigger arrived");
    }

    private static JsonNode find(JsonNode node, String id) {
        if (node.isObject() && id.equals(node.path("id").asText(null))) return node;
        for (JsonNode child : node) {
            JsonNode found = find(child, id);
            if (found != null) return found;
        }
        return null;
    }

    /** One browser: its own cookie jar, so its own session and owner. */
    private final class Browser {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        JsonNode open(String path) throws Exception {
            var response = http.send(to(path).header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return mapper.readTree(response.body());
        }

        JsonNode post(String path, String json) throws Exception {
            var response = http.send(to(path).header("Accept", "application/json").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return mapper.readTree(response.body());
        }

        BlockingQueue<String> listen(String path) throws Exception {
            var response = http.send(to(path).header("Accept", "text/event-stream").build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            BlockingQueue<String> events = new LinkedBlockingQueue<>();
            Thread.ofVirtual().start(() -> {
                try (var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String event = null;
                    for (String line; (line = reader.readLine()) != null; ) {
                        if (line.startsWith("event:")) event = line.substring(6).trim();
                        else if (line.startsWith("data:") && event != null) events.add(event + " " + line.substring(5).trim());
                        else if (line.isEmpty()) event = null;
                    }
                } catch (Exception closed) {
                    // the context shut down
                }
            });
            return events;
        }

        private HttpRequest.Builder to(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        }
    }
}
