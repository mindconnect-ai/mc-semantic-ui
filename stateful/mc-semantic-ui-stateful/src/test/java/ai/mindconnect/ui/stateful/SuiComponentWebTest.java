package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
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

import static org.assertj.core.api.Assertions.assertThat;

/** {@link SuiComponentTest}'s page over HTTP: namespaced ids in event URLs and form names, both state locations. */
class SuiComponentWebTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private UiHttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    /** One SPA tab: posts to the URLs the page's triggers name and sends back the packet it is handed. */
    private final class Tab {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        JsonNode page;
        String packet;

        Tab(StateLocation location) throws Exception {
            server = UiHttpServer.on(new UiRouter().add(
                    new SuiViewEndpoint(SuiViewWebTest.settings(location), new InMemoryViewStateStore(), new ObjectMapper())
                            .register(SuiComponentTest.ComponentsView::new))).start();
            page = mapper.readTree(send(to("/components").header("Accept", "application/json")).body());
        }

        HttpRequest.Builder to(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        }

        HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
            if (packet != null) request.header(SuiViewEndpoint.STATE_HEADER, packet);
            HttpResponse<String> r = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            r.headers().firstValue(SuiViewEndpoint.STATE_HEADER).ifPresent(next -> packet = next);
            return r;
        }

        /** The URL the page's trigger on {@code nodeId} posts to. */
        String clickUrl(String nodeId) {
            return find(page.get("node"), nodeId).at("/onClick/url").asText();
        }

        JsonNode click(String nodeId, String jsonBody) throws Exception {
            HttpResponse<String> r = send(to(clickUrl(nodeId)).header("Content-Type", "application/json")
                    .header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString(jsonBody)));
            assertThat(r.statusCode()).isEqualTo(200);
            return mapper.readTree(r.body());
        }
    }

    private static JsonNode find(JsonNode node, String id) {
        if (node.isObject() && id.equals(node.path("id").asText(null))) return node;
        for (JsonNode child : node) {
            JsonNode found = find(child, id);
            if (found != null) return found;
        }
        return null;
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theEventUrlCarriesTheNamespacedId_onlyThatInstanceChanges(StateLocation location) throws Exception {
        var tab = new Tab(location);
        assertThat(tab.clickUrl("b.plus-1-action")).startsWith("/sui/s/").endsWith("/b.plus-1-action/click");
        JsonNode patch = tab.click("b.plus-1-action", "{}");
        // b's count, and the view's count of changes, which b's event told it.
        assertThat(patch.get("patches").findValuesAsText("targetId")).containsExactlyInAnyOrder("b.count", "changes");
        assertThat(patch.toString()).contains("B 1");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void formValuesTravelUnderNamespacedNamesAndReachTheirOwnInstance(StateLocation location) throws Exception {
        var tab = new Tab(location);
        assertThat(find(tab.page.get("node"), "a.form").at("/fields/0/id").asText()).isEqualTo("a.note");
        JsonNode a = tab.click("a.save-action", "{\"a.note\":\"for a\"}");
        // Read and shown as typed: no patch (a.note would go back to "" had the value not arrived).
        assertThat(a.get("patches")).isEmpty();
        JsonNode b = tab.click("b.save-action", "{\"b.note\":\"for b\"}");
        assertThat(b.get("patches")).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentsDialogOpensAndClosesOverHttp(StateLocation location) throws Exception {
        var tab = new Tab(location);
        JsonNode opened = tab.click("details.details-action", "{}");
        assertThat(opened.at("/patches/0/op").asText()).isEqualTo("APPEND");
        assertThat(opened.at("/patches/0/node/id").asText()).isEqualTo("details.details-dialog");
        String hide = find(opened.at("/patches/0/node"), "details.close-action").at("/onClick/url").asText();
        HttpResponse<String> closed = tab.send(tab.to(hide).header("Content-Type", "application/json")
                .header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")));
        assertThat(mapper.readTree(closed.body()).at("/patches/0/op").asText()).isEqualTo("REMOVE");
    }

    @Test
    void aNoScriptFormPostReachesTheComponentByItsFieldNames() throws Exception {
        var tab = new Tab(StateLocation.SERVER);
        HttpResponse<String> r = tab.send(tab.to(tab.clickUrl("a.save-action"))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "text/html")
                .POST(HttpRequest.BodyPublishers.ofString("a.note=posted&b.note=other")));
        assertThat(r.statusCode()).isEqualTo(303);
        String address = r.headers().firstValue("Location").orElseThrow();
        JsonNode page = mapper.readTree(tab.send(tab.to(address).header("Accept", "application/json")).body());
        assertThat(find(page.get("node"), "a.note").path("value").asText()).isEqualTo("posted");
        assertThat(find(page.get("node"), "b.note").path("value").asText()).isEmpty();
    }
}
