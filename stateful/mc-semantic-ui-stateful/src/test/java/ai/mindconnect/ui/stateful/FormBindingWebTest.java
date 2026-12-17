package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.stateful.FormBindingViewTest.FormsView;
import ai.mindconnect.ui.stateful.FormBindingViewTest.Note;
import ai.mindconnect.ui.stateful.FormBindingViewTest.Person;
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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link FormBindingViewTest}'s page over HTTP: a JSON submit from the SPA in both state locations, a no-script form post. */
class FormBindingWebTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Person> people = new CopyOnWriteArrayList<>();
    private final List<Note> notes = new CopyOnWriteArrayList<>();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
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
                        .register(() -> new FormsView(people, notes)))).start();
        page = mapper.readTree(send(to("/forms").header("Accept", "application/json")).body());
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

    private JsonNode click(String nodeId, String jsonBody) throws Exception {
        String url = find(page.get("node"), nodeId).at("/onClick/url").asText();
        HttpResponse<String> r = send(to(url).header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody)));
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

    private static JsonNode merged(JsonNode response, String targetId) {
        for (JsonNode op : response.get("patches")) {
            if (op.path("op").asText().equals("MERGE") && op.path("targetId").asText().equals(targetId)) {
                return op.get("attributes");
            }
        }
        throw new AssertionError("no MERGE of " + targetId + " in " + response);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void fieldErrorsTravelAsPatches_aValidSubmitClearsThem(StateLocation location) throws Exception {
        open(location);

        JsonNode invalid = click("first.save-action", "{\"first.name\":\"\",\"first.age\":\"abc\"}");
        assertThat(merged(invalid, "first.age").path("validationError").asText()).isEqualTo("Enter a whole number.");
        // "abc" is on the screen already: the answer leaves the value alone.
        assertThat(merged(invalid, "first.age").has("value")).isFalse();
        assertThat(merged(invalid, "first.name").path("validationError").asText()).isEqualTo("Required.");

        JsonNode valid = click("first.save-action", "{\"first.name\":\"Eve\",\"first.age\":\"22\"}");
        assertThat(people).containsExactly(new Person("Eve", 22));
        assertThat(merged(valid, "first.age").has("validationError")).isTrue();
        assertThat(merged(valid, "first.age").get("validationError").isNull()).isTrue();
        assertThat(merged(valid, "first.name").get("validationError").isNull()).isTrue();
    }

    @Test
    void aNoScriptFormPostShowsTheErrorsOnTheReloadedPage() throws Exception {
        open(StateLocation.SERVER);
        String url = find(page.get("node"), "save-person-action").at("/onClick/url").asText();
        HttpResponse<String> r = send(to(url).header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "text/html").POST(HttpRequest.BodyPublishers.ofString("name=Ann&age=abc")));
        assertThat(r.statusCode()).isEqualTo(303);
        String address = r.headers().firstValue("Location").orElseThrow();

        JsonNode reloaded = mapper.readTree(send(to(address).header("Accept", "application/json")).body());
        assertThat(find(reloaded.get("node"), "age").path("value").asText()).isEqualTo("abc");
        assertThat(find(reloaded.get("node"), "age").path("validationError").asText()).isEqualTo("Enter a whole number.");
        assertThat(find(reloaded.get("node"), "name").has("validationError")).isFalse();
        assertThat(people).isEmpty();
    }
}
