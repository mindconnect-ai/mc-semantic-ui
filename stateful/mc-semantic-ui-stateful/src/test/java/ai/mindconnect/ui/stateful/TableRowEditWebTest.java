package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.TableRowEditViewTest.EditView;
import ai.mindconnect.ui.stateful.TableRowEditViewTest.Item;
import ai.mindconnect.ui.stateful.TableRowEditViewTest.Saved;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link TableRowEditViewTest}'s page over HTTP, as the SPA drives it, in both state locations. */
class TableRowEditWebTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private final Map<String, Item> items = TableRowEditViewTest.items();
    private final List<Saved> saved = new CopyOnWriteArrayList<>();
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
                        .register(() -> new EditView(items, new ConcurrentSkipListMap<>(), saved)))).start();
        HttpResponse<String> r = send(to("/edit").header("Accept", "application/json"));
        page = mapper.readTree(r.body());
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

    private JsonNode post(String url, String json) throws Exception {
        HttpResponse<String> r = send(to(url).header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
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

    private static JsonNode onlyOp(JsonNode response, String targetId) {
        assertThat(response.get("patches")).hasSize(1);
        JsonNode op = response.at("/patches/0");
        assertThat(op.path("op").asText()).isEqualTo("MERGE");
        assertThat(op.path("targetId").asText()).isEqualTo(targetId);
        return op.get("attributes");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void editSaveWithErrorsSaveAndCancelOverJson(StateLocation location) throws Exception {
        open(location);
        JsonNode editColumn = find(page.get("node"), "items-edit-column");
        // The Edit button is the column's cell template; the client fills {id} per row.
        String editUrl = editColumn.at("/cellTemplate/onClick/url").asText().replace("{id}", "i03");

        JsonNode editing = onlyOp(post(editUrl, "{}"), "i03");
        assertThat(editing.at("/cells/name/value").asText()).isEqualTo("Item 3");
        JsonNode save = editing.at("/cells/.edit/children/0");
        assertThat(save.at("/onClick/payload").asText()).isEqualTo("items");
        String saveUrl = save.at("/onClick/url").asText();

        JsonNode invalid = onlyOp(post(saveUrl, "{\"items.name\":\"\",\"items.price\":\"-4\",\"items.active\":true}"), "i03");
        assertThat(invalid.at("/cells/name/validationError").asText()).isEqualTo("Required.");
        assertThat(invalid.at("/cells/price/validationError").asText()).isEqualTo("Must be at least 0.");
        assertThat(invalid.at("/cells/price/value").asText()).isEqualTo("-4");

        JsonNode valid = onlyOp(post(saveUrl, "{\"items.name\":\"New\",\"items.price\":\"12\",\"items.active\":true}"), "i03");
        assertThat(saved).containsExactly(new Saved("i03", "New", 12, true));
        assertThat(valid.get("cells").isNull()).isTrue();
        assertThat(valid.at("/data/name").asText()).isEqualTo("New");

        String cancelUrl = onlyOp(post(editUrl, "{}"), "i03").at("/cells/.edit/children/1/onClick/url").asText();
        JsonNode cancelled = onlyOp(post(cancelUrl, "{}"), "i03");
        assertThat(cancelled.get("cells").isNull()).isTrue();
        assertThat(saved).hasSize(1);
    }
}
