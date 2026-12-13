package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.TableBindingViewTest.ItemsView;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link TableBindingViewTest}'s page over HTTP: the URLs the table carries, filled in as the client fills them, in both state locations. */
class TableBindingWebTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private final List<String> deleted = new CopyOnWriteArrayList<>();
    private UiHttpServer server;
    private JsonNode page;
    private String packet;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    private void open(StateLocation location) throws Exception {
        server = UiHttpServer.on(new UiRouter().add(
                new SuiViewEndpoint(SuiViewWebTest.settings(location), new InMemoryViewStateStore(), new ObjectMapper())
                        .register(() -> new ItemsView(deleted)))).start();
        page = mapper.readTree(send(to("/items").header("Accept", "application/json")).body());
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        if (packet != null) request.header(SuiViewEndpoint.STATE_HEADER, packet);
        HttpResponse<String> r = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        r.headers().firstValue(SuiViewEndpoint.STATE_HEADER).ifPresent(next -> packet = next);
        return r;
    }

    private JsonNode post(String url) throws Exception {
        HttpResponse<String> r = send(to(url).header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")));
        assertThat(r.statusCode()).isEqualTo(200);
        return mapper.readTree(r.body());
    }

    private static JsonNode find(JsonNode node, String id) {
        if (node.isObject() && id.equals(node.path("id").asText(null))) return node;
        for (JsonNode child : node) {
            JsonNode found = find(child, id);
            if (found != null) return found;
        }
        return null;
    }

    private String sortUrl(String column, String direction) {
        return find(page.get("node"), "paged").at("/sortTrigger/url").asText()
                .replace("{column}", column).replace("{direction}", direction);
    }

    private static List<String> rowIds(JsonNode table) {
        List<String> ids = new ArrayList<>();
        table.get("rows").forEach(row -> ids.add(row.get("id").asText()));
        return ids;
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void sortPageAndLoadMoreOverJson(StateLocation location) throws Exception {
        open(location);

        JsonNode sorted = post(sortUrl("price", "asc"));
        JsonNode op = sorted.at("/patches/0");
        assertThat(op.path("op").asText()).isEqualTo("REPLACE");
        assertThat(op.path("targetId").asText()).isEqualTo("paged");
        assertThat(op.at("/node/sortColumn").asText()).isEqualTo("price");
        assertThat(rowIds(op.get("node"))).startsWith("i25");

        String next = op.at("/node/pagination/pageTrigger/url").asText().replace("{page}", "2");
        JsonNode second = post(next).at("/patches/0/node");
        assertThat(second.at("/pagination/page").asInt()).isEqualTo(2);
        assertThat(rowIds(second)).startsWith("i15");

        JsonNode more = post(find(page.get("node"), "growing-more").at("/onClick/url").asText());
        assertThat(more.get("patches")).hasSize(10).allSatisfy(append -> {
            assertThat(append.path("op").asText()).isEqualTo("APPEND");
            assertThat(append.path("targetId").asText()).isEqualTo("growing");
            assertThat(append.at("/node/type").asText()).isEqualTo("row");
        });
    }

    @Test
    void withoutJavaScriptASortIsAFormPostAndTheReloadedPageIsSorted() throws Exception {
        open(StateLocation.SERVER);
        HttpResponse<String> r = send(to(sortUrl("price", "desc")).header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "text/html").POST(HttpRequest.BodyPublishers.ofString("")));
        assertThat(r.statusCode()).isEqualTo(303);

        JsonNode reloaded = mapper.readTree(send(to(r.headers().firstValue("Location").orElseThrow())
                .header("Accept", "application/json")).body());
        JsonNode table = find(reloaded.get("node"), "paged");
        assertThat(table.path("sortColumn").asText()).isEqualTo("price");
        assertThat(table.path("sortDirection").asText()).isEqualTo("DESC");
        assertThat(rowIds(table)).startsWith("i01");
    }
}
