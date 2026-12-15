package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** A page at {@code /}: opened, clicked, reloaded and posted to without JavaScript, next to the assets and another page. */
class RootRouteWebTest {

    @SuiRoute("/")
    public static class HomeView extends SuiView<HomeView.Model> {
        public static class Model {
            int clicks;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(UiText.of("clicks", "Clicks " + model.clicks), on(UiAction.primary("+1")).click(e -> model.clicks++));
        }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    private UiHttpServer start(StateLocation location) throws Exception {
        var views = new SuiViewEndpoint(SuiViewWebTest.settings(location), new InMemoryViewStateStore(), mapper)
                .register(HomeView::new)
                .register(SuiViewEngineTest.CounterView::new);
        return UiHttpServer.on(new UiRouter().add(views)).start();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPageAtTheRootOpensAndAnswersItsClicks(StateLocation location) throws Exception {
        try (var server = start(location)) {
            String base = "http://127.0.0.1:" + server.port();
            HttpResponse<String> opened = get(base + "/", "application/json");
            assertThat(opened.statusCode()).isEqualTo(200);
            JsonNode page = mapper.readTree(opened.body());
            assertThat(page.get("navigate").asText()).isEqualTo(location == StateLocation.SERVER ? "/?_v=" + instanceOf(page) : "/");

            String click = page.findValues("onClick").get(0).get("url").asText();
            assertThat(click).startsWith("/sui/s/");
            var request = HttpRequest.newBuilder(URI.create(base + click)).header("Accept", "application/json")
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}"));
            String state = opened.headers().firstValue(SuiViewEndpoint.STATE_HEADER).orElse(null);
            if (state != null) request.header(SuiViewEndpoint.STATE_HEADER, state);
            HttpResponse<String> clicked = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(clicked.statusCode()).isEqualTo(200);
            assertThat(clicked.body()).contains("Clicks 1");

            if (location == StateLocation.SERVER) {
                assertThat(get(base + page.get("navigate").asText(), "application/json").body()).contains("Clicks 1");
            }
        }
    }

    @Test
    void withoutJavaScriptTheRootRedirectsToItsInstance_andAFormPostComesBackThere() throws Exception {
        try (var server = start(StateLocation.SERVER)) {
            String base = "http://127.0.0.1:" + server.port();
            HttpResponse<String> first = get(base + "/", "text/html");
            assertThat(first.statusCode()).isEqualTo(303);
            String address = first.headers().firstValue("Location").orElseThrow();
            assertThat(address).matches("(http://127\\.0\\.0\\.1:\\d+)?/\\?_v=[^&]+");

            HttpResponse<String> shown = get(base + path(address), "text/html");
            assertThat(shown.statusCode()).isEqualTo(200);
            String click = mapper.readTree(get(base + path(address), "application/json").body())
                    .findValues("onClick").get(0).get("url").asText();
            HttpResponse<String> posted = http.send(HttpRequest.newBuilder(URI.create(base + click))
                    .header("Accept", "text/html").header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(posted.statusCode()).isEqualTo(303);
            assertThat(path(posted.headers().firstValue("Location").orElseThrow())).isEqualTo(path(address));
            assertThat(get(base + path(address), "text/html").body()).contains("Clicks 1");
        }
    }

    @Test
    void theRootRouteSwallowsNeitherAssetsNorOtherPages() throws Exception {
        try (var server = start(StateLocation.SERVER)) {
            String base = "http://127.0.0.1:" + server.port();
            assertThat(get(base + "/sui/sui.css", "text/css").statusCode()).isEqualTo(200);
            assertThat(get(base + "/counter", "application/json").body()).contains("\"navigate\":\"/counter?_v=");
            assertThat(get(base + "/nothing-here", "application/json").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void orTheRootIsAPlainRedirectToAPage() throws Exception {
        var views = new SuiViewEndpoint(SuiViewWebTest.settings(StateLocation.SERVER), new InMemoryViewStateStore(), mapper)
                .register(SuiViewEngineTest.CounterView::new);
        var router = new UiRouter().add(views).handle(UiRoute.get("/"), request -> UiResponse.navigate("/counter"));
        try (var server = UiHttpServer.on(router).start()) {
            HttpResponse<String> root = get("http://127.0.0.1:" + server.port() + "/", "text/html");
            assertThat(root.statusCode()).isEqualTo(303);
            assertThat(root.headers().firstValue("Location").orElseThrow()).endsWith("/counter");
        }
    }

    private HttpResponse<String> get(String url, String accept) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Accept", accept).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String instanceOf(JsonNode page) {
        String url = page.findValues("onClick").get(0).get("url").asText();
        return url.split("/")[3];
    }

    private static String path(String location) {
        return URI.create(location).getRawPath() + "?" + URI.create(location).getRawQuery();
    }
}
