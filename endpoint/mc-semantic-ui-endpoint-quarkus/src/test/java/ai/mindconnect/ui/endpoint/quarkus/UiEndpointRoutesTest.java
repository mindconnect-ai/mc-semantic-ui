package ai.mindconnect.ui.endpoint.quarkus;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A Quarkus application with this jar on its classpath and beans of its own: the endpoints answer with nothing mounted by hand. */
@QuarkusTest
class UiEndpointRoutesTest {

    @TestHTTPResource("/")
    URL base;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base.toString().replaceAll("/$", "") + path));
        if (headers.length > 0) request.headers(headers);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void answersTheRoutesOfAnEndpointsBeanWithWhatTheHostAddsOnAWorkerThread() throws Exception {
        var answer = get("/who", "X-Caller", "ada", "X-Tenant", "acme");
        assertEquals(200, answer.statusCode());
        assertEquals("ada in acme on a worker", answer.body());
    }

    @Test
    void bindsABeanOfAnEndpointClassThroughItsBinding() throws Exception {
        assertEquals("hello ada", get("/greeting/ada").body());
    }

    @Test
    void servesTheAssetRegistryAndLeavesTheStylesheetsToQuarkus() throws Exception {
        var module = get("/sui/assets.js");
        assertEquals(200, module.statusCode());
        assertTrue(module.headers().firstValue("Content-Type").orElseThrow().startsWith("text/javascript"));
        assertEquals(304, get("/sui/assets.js", "If-None-Match", module.headers().firstValue("ETag").orElseThrow())
                .statusCode());
        assertEquals(200, get("/sui/assets").statusCode());
        var css = get("/sui/sui.css");
        assertEquals(200, css.statusCode());
        assertTrue(css.headers().firstValue("Content-Type").orElseThrow().startsWith("text/css"));
    }

    @Test
    void leavesACallItHasNoRouteForToQuarkus() throws Exception {
        assertEquals(404, get("/no/such/route").statusCode());
    }
}
