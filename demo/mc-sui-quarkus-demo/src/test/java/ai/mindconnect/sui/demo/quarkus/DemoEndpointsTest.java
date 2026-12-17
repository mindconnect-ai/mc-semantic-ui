package ai.mindconnect.sui.demo.quarkus;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.net.CookieManager;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The demo as a browser and as the event bus call it. */
@QuarkusTest
class DemoEndpointsTest {

    @TestHTTPResource("/")
    URL base;

    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create(base.toString().replaceAll("/$", "") + path));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aBrowserGetsTheRenderedPageWithTheBootstrapAndTheBusGetsJson() throws Exception {
        var html = send(to("/").header("Accept", "text/html"));
        assertEquals(200, html.statusCode());
        assertTrue(html.body().contains("Semantic UI on Quarkus"), html.body());
        assertTrue(html.body().contains("/spa/bootstrap.js"), html.body());
        assertEquals(200, send(to("/spa/bootstrap.js")).statusCode());

        var json = send(to("/").header("Accept", "application/json"));
        assertTrue(json.body().contains("\"type\":\"page\""), json.body());
    }

    @Test
    void countsInTheSession() throws Exception {
        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("Clicked 1 time"));
        assertTrue(send(to("/count").POST(HttpRequest.BodyPublishers.noBody())).body().contains("Clicked 2 time"));
    }

    @Test
    void readsTheOptionsSentBesideTheFile() throws Exception {
        String body = "--XX\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\nhello\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"shout\"\r\n\r\ntrue\r\n"
                + "--XX\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\nq3 report\r\n--XX--\r\n";
        var answer = send(to("/attach").header("Content-Type", "multipart/form-data; boundary=XX")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
        assertTrue(answer.body().contains("A.TXT, 5 BYTES — Q3 REPORT"), answer.body());
    }
}
