package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.stateful.PushViewTest.StockView;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.TableRowEditViewTest.Item;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Push end to end over HTTP on the JDK's server, in both state locations: a
 * page names its stream, the stream is opened, a publish arrives on it as a
 * trigger, and the trigger's refresh event answers with the change. Each
 * client is a cookie jar, so a second one is somebody else.
 */
class PushWebTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Item> items = TableRowEditViewTest.items();
    private final InMemoryViewStateStore store = new InMemoryViewStateStore();
    private final List<InputStream> streams = new ArrayList<>();
    private UiHttpServer server;
    private SuiViewEndpoint views;

    private void start(StateLocation location) throws Exception {
        views = new SuiViewEndpoint(SuiViewWebTest.settings(location), store, new ObjectMapper().findAndRegisterModules())
                .register(() -> new StockView(items));
        server = UiHttpServer.on(new UiRouter().add(views)).start();
    }

    @AfterEach
    void stop() throws Exception {
        for (InputStream stream : streams) stream.close();
        if (server != null) server.close();
    }

    /** One browser tab: the browser's cookie jar and, in client mode, the packet the last answer left. */
    private final class Browser {
        final HttpClient http;
        String packet;

        Browser() {
            this(HttpClient.newBuilder().cookieHandler(new CookieManager()).build());
        }

        /** Another tab of the browser that holds {@code http}'s cookies. */
        Browser(HttpClient http) {
            this.http = http;
        }

        JsonNode open(String route) throws Exception {
            var response = http.send(request(route).header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode page = mapper.readTree(response.body());
            if (page.has("requestHeaders")) packet = page.get("requestHeaders").get(SuiViewEndpoint.STATE_HEADER).asText();
            return page;
        }

        JsonNode post(String url) throws Exception {
            var request = request(url).header("Accept", "application/json").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"));
            if (packet != null) request.header(SuiViewEndpoint.STATE_HEADER, packet);
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            response.headers().firstValue(SuiViewEndpoint.STATE_HEADER).ifPresent(p -> packet = p);
            return mapper.readTree(response.body());
        }

        /** Opens the stream at {@code url}; its events arrive in the queue, one {@code event: …} line plus data each. */
        Events listen(String url) throws Exception {
            var response = http.send(request(url).header("Accept", "text/event-stream").build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            var events = new Events(response.statusCode(), new LinkedBlockingQueue<>(), response.body());
            if (response.statusCode() != 200) return events;
            streams.add(response.body());
            Thread.ofVirtual().start(() -> {
                try (var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String event = null;
                    for (String line; (line = reader.readLine()) != null; ) {
                        if (line.startsWith("event: ")) event = line.substring(7);
                        else if (line.startsWith("data: ") && event != null) events.queue.add(event + " " + line.substring(6));
                        else if (line.isEmpty()) event = null;
                    }
                } catch (Exception closed) {
                    // the test closed the stream
                }
            });
            return events;
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        }
    }

    record Events(int status, BlockingQueue<String> queue, InputStream body) {

        /** Closes the stream, as a browser does when it leaves the page. */
        void close() throws Exception {
            body.close();
        }

        /** The next trigger's URL, skipping the "done" after it. */
        String nextTrigger(ObjectMapper mapper) throws Exception {
            for (String event; (event = queue.poll(5, TimeUnit.SECONDS)) != null; ) {
                if (event.startsWith("trigger ")) return mapper.readTree(event.substring(8)).get("url").asText();
            }
            throw new AssertionError("no trigger arrived");
        }

        boolean quietFor(long millis) throws Exception {
            for (String event; (event = queue.poll(millis, TimeUnit.MILLISECONDS)) != null; ) {
                if (event.startsWith("trigger ")) return false;
            }
            return true;
        }
    }

    private static String resumeUrl(JsonNode page) {
        return page.get("activeStreams").get(0).get("resumeUrl").asText();
    }

    /** Waits until this node holds {@code count} push streams: one is registered once its headers are out. */
    private void awaitConnections(int count) throws Exception {
        for (int i = 0; i < 250 && views.engine().pushConnections() != count; i++) Thread.sleep(20);
        assertThat(views.engine().pushConnections()).isEqualTo(count);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPublishReachesTheListeningPages_whoseTopicEventAnswersWithTheChange(StateLocation location) throws Exception {
        start(location);
        views.publish(PushViewTest.ITEMS);   // before any page is open: nobody to tell
        var alice = new Browser();
        Events stream = alice.listen(resumeUrl(alice.open("/stock")));
        assertThat(stream.status()).isEqualTo(200);
        var bob = new Browser();
        Events bobsStream = bob.listen(resumeUrl(bob.open("/stock")));
        awaitConnections(2);

        // Somebody changes the data — another session, a job — and says so.
        items.put("i03", new Item("i03", "Renamed", 97, true));
        views.publish(PushViewTest.ITEMS);

        // Both pages keep their rows in the model: the listener loads them again, and the old page can
        // still be rendered from the stored model, so in both locations only the changed row travels.
        for (var browser : List.of(alice, bob)) {
            String trigger = (browser == alice ? stream : bobsStream).nextTrigger(mapper);
            assertThat(trigger).endsWith("/sui-topic/items");
            JsonNode answer = browser.post(trigger);
            assertThat(answer.get("patches")).hasSize(1);
            assertThat(answer.get("patches").get(0).get("targetId").asText()).isEqualTo("i03");
            assertThat(answer.toString()).contains("Renamed");
        }

        // Nothing changed since: the next one is an empty patch.
        views.publish(PushViewTest.ITEMS);
        assertThat(alice.post(stream.nextTrigger(mapper)).get("patches")).isEmpty();
        if (location == StateLocation.CLIENT) assertThat(store.size()).isZero();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void onePersonsTwoTabs_oneLeavesForANewPage_bothPagesStillOpenAreSignalledEveryTime(StateLocation location) throws Exception {
        start(location);
        // One browser, one session: tab B and tab A share the cookie jar, each holds its own page.
        var tabB = new Browser();
        var tabA = new Browser(tabB.http);
        Events streamB = tabB.listen(resumeUrl(tabB.open("/stock")));
        Events streamA1 = tabA.listen(resumeUrl(tabA.open("/stock")));
        awaitConnections(2);

        views.publish(PushViewTest.ITEMS);
        tabB.post(streamB.nextTrigger(mapper));
        tabA.post(streamA1.nextTrigger(mapper));

        // Tab A goes to the page again: a new instance with its own stream, and the old page's stream closes
        // (the server notices at its next write to it).
        Events streamA2 = tabA.listen(resumeUrl(tabA.open("/stock")));
        awaitConnections(3);
        streamA1.close();

        for (int round = 0; round < 2; round++) {
            views.publish(PushViewTest.ITEMS);
            assertThat(tabB.post(streamB.nextTrigger(mapper)).has("patches")).as("B, round " + round).isTrue();
            assertThat(tabA.post(streamA2.nextTrigger(mapper)).has("patches")).as("A2, round " + round).isTrue();
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void twoTopicsPublishedTogetherAreTwoTriggers_eachRunsOnlyItsOwnListeners(StateLocation location) throws Exception {
        start(location);
        var alice = new Browser();
        Events stream = alice.listen(resumeUrl(alice.open("/stock")));
        awaitConnections(1);

        items.put("i03", new Item("i03", "Renamed", 97, true));
        views.publish(PushViewTest.ITEMS);
        views.publish(PushViewTest.PRICES);

        Map<String, JsonNode> answers = new java.util.HashMap<>();
        for (int i = 0; i < 2; i++) {
            String trigger = stream.nextTrigger(mapper);
            answers.put(trigger.substring(trigger.lastIndexOf('/') + 1), alice.post(trigger));
        }
        assertThat(answers.keySet()).containsExactlyInAnyOrder("items", "prices");
        assertThat(answers.get("items").toString()).contains("Renamed").doesNotContain("Prices heard");
        assertThat(answers.get("prices").toString()).contains("Prices heard 1").doesNotContain("Renamed");
        if (location == StateLocation.CLIENT) assertThat(store.size()).isZero();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentsTopicReachesThePagesThatMountIt(StateLocation location) throws Exception {
        start(location);
        var alice = new Browser();
        Events alicesStream = alice.listen(resumeUrl(alice.open("/stock")));
        var bob = new Browser();
        JsonNode bobsPage = bob.open("/stock");
        Events bobsStream = bob.listen(resumeUrl(bobsPage));
        awaitConnections(2);

        // Bob's page mounts the notes component: its open stream now hears "notes" too.
        bob.post(eventUrl(bobsPage, "notes-action"));
        views.publish(PushViewTest.NOTES);
        String trigger = bobsStream.nextTrigger(mapper);
        assertThat(trigger).endsWith("/sui-topic/notes");
        assertThat(bob.post(trigger).toString()).contains("Notes heard 1");
        assertThat(alicesStream.quietFor(300)).isTrue();
        if (location == StateLocation.CLIENT) assertThat(store.size()).isZero();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aStreamIsServedToThePagesOwnerOnly_andForNothingElse(StateLocation location) throws Exception {
        start(location);
        var alice = new Browser();
        String url = resumeUrl(alice.open("/stock"));

        assertThat(new Browser().listen(url).status()).as("somebody else").isEqualTo(404);
        String tampered = location == StateLocation.SERVER
                ? url.replace("/push", "x/push")
                : url.substring(0, url.length() - 3) + (url.endsWith("AAA") ? "BBB" : "AAA");
        assertThat(alice.listen(tampered).status()).as("an address the server did not hand out").isEqualTo(404);
        assertThat(alice.listen(url).status()).isEqualTo(200);
        if (location == StateLocation.CLIENT) assertThat(store.size()).isZero();
    }

    /** Where a click on {@code node} posts to: the instance id in the address, or "client". */
    private static String eventUrl(JsonNode page, String node) {
        String navigate = page.get("navigate").asText();
        String instance = navigate.contains("_v=") ? navigate.substring(navigate.indexOf("_v=") + 3) : "client";
        return "/sui/s/" + instance + "/" + node + "/click";
    }
}
