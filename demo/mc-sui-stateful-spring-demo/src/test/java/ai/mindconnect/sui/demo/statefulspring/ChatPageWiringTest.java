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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The chat over real HTTP, two browsers: a message sent in one reaches the
 * other by push as one appended list item, the other's fields are left alone,
 * and a message the server posts by itself reaches both. The state on the
 * server here; {@link ChatPageClientStateWiringTest} runs the same with the
 * state in the client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.shutdown=immediate")
class ChatPageWiringTest {

    static final String SERVER_POST = "Posted by a background thread";

    @LocalServerPort
    int port;

    final ObjectMapper mapper = new ObjectMapper();

    @Test
    void aMessageFromOneBrowserIsAppendedInTheOther_withoutTouchingItsFields() throws Exception {
        var alice = new Browser();
        var bob = new Browser();
        bob.open("/chat");
        BlockingQueue<String> bobsStream = bob.listen();
        alice.open("/chat");

        JsonNode sent = alice.click("send-action", "{\"author\":\"Alice\",\"text\":\"Hello Bob\"}");
        assertThat(sent.toString()).contains("Alice: Hello Bob").contains("by your own click");
        assertThat(op(sent, "MERGE", "text").at("/attributes/value").asText()).isEmpty();   // the text field is cleared

        JsonNode pushed = bob.post(nextTrigger(bobsStream), "{}");
        List<JsonNode> ops = ops(pushed);
        assertThat(ops).extracting(o -> o.get("op").asText() + " " + o.get("targetId").asText())
                .containsExactly("MERGE status", "APPEND messages");
        JsonNode appended = op(pushed, "APPEND", "messages").at("/node/items");
        assertThat(appended).hasSize(1);
        assertThat(appended.get(0).get("id").asText()).startsWith("message-");
        assertThat(appended.get(0).get("label").asText()).isEqualTo("Alice: Hello Bob");
        assertThat(op(pushed, "MERGE", "status").toString()).contains("by push").contains("pushes received: 1");
        // What Bob typed and has not sent is in his browser only: no operation reaches his fields.
        assertThat(ops).noneMatch(o -> o.get("targetId").asText().matches("text|author|draft"));
    }

    @Test
    void aFreshlyOpenedPageHasReceivedNoPush_withOrWithoutScript() throws Exception {
        var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).followRedirects(HttpClient.Redirect.NORMAL).build();
        for (String accept : new String[] {"text/html", "application/json"}) {
            var opened = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/chat"))
                    .header("Accept", accept).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(opened.statusCode()).isEqualTo(200);
            assertThat(opened.body()).as(accept).contains("pushes received: 0");
        }
    }

    @Test
    void anEmptyMessageIsRefusedAtTheField() throws Exception {
        var alice = new Browser();
        alice.open("/chat");

        JsonNode refused = alice.click("send-action", "{\"author\":\"Alice\",\"text\":\"\"}");
        assertThat(op(refused, "MERGE", "text").at("/attributes/validationError").asText()).isEqualTo("Type a message first.");
        assertThat(refused.toString()).doesNotContain("APPEND");
    }

    @Test
    void aMessageTheServerPostsByItselfReachesEveryBrowser() throws Exception {
        var alice = new Browser();
        var bob = new Browser();
        alice.open("/chat");
        BlockingQueue<String> alicesStream = alice.listen();
        bob.open("/chat");
        BlockingQueue<String> bobsStream = bob.listen();

        alice.click("post-from-the-server-in-3-seconds-action", "{}");

        assertThat(alice.post(nextTrigger(alicesStream), "{}").toString()).contains(SERVER_POST).contains("APPEND");
        assertThat(bob.post(nextTrigger(bobsStream), "{}").toString()).contains(SERVER_POST).contains("APPEND");
    }

    private String nextTrigger(BlockingQueue<String> stream) throws Exception {
        for (String event; (event = stream.poll(10, TimeUnit.SECONDS)) != null; ) {
            if (event.startsWith("trigger ")) return mapper.readTree(event.substring(8)).get("url").asText();
        }
        throw new AssertionError("no push trigger arrived");
    }

    private static List<JsonNode> ops(JsonNode patch) {
        assertThat(patch.has("patches")).as("a patch, not a whole page: %s", patch).isTrue();
        List<JsonNode> ops = new ArrayList<>();
        patch.get("patches").forEach(ops::add);
        return ops;
    }

    private static JsonNode op(JsonNode patch, String op, String target) {
        return ops(patch).stream().filter(o -> op.equals(o.get("op").asText()) && target.equals(o.get("targetId").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("no " + op + " on " + target + " in " + patch));
    }

    private static JsonNode find(JsonNode node, String id) {
        if (node.isObject() && id.equals(node.path("id").asText(null))) return node;
        for (JsonNode child : node) {
            JsonNode found = find(child, id);
            if (found != null) return found;
        }
        return null;
    }

    /** One browser tab: its own cookie jar, and the state packet it is handed when the client keeps the state. */
    private final class Browser {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        JsonNode page;
        String state;

        void open(String path) throws Exception {
            page = mapper.readTree(send(to(path).header("Accept", "application/json")));
        }

        JsonNode click(String nodeId, String json) throws Exception {
            return post(find(page, nodeId).at("/onClick/url").asText(), json);
        }

        JsonNode post(String path, String json) throws Exception {
            return mapper.readTree(send(to(path).header("Accept", "application/json").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))));
        }

        private String send(HttpRequest.Builder request) throws Exception {
            if (state != null) request.header("Sui-View-State", state);
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            response.headers().firstValue("Sui-View-State").ifPresent(packet -> state = packet);
            return response.body();
        }

        BlockingQueue<String> listen() throws Exception {
            var response = http.send(to(page.at("/activeStreams/0/resumeUrl").asText()).header("Accept", "text/event-stream").build(),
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
