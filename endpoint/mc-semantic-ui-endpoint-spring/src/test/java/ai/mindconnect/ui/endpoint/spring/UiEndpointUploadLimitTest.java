package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiToast;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An upload above the multipart limit, behind a real Tomcat: refused before
 * any route is chosen (Spring Boot's default), while the route reads it
 * (resolved lazily) or by the container itself (no MultipartResolver), and
 * answered by the router each way, with the same request.
 */
@org.junit.jupiter.api.Timeout(30)
class UiEndpointUploadLimitTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @org.springframework.context.annotation.Import(ApiController.class)
    static class App {

        @Bean
        UiEndpoints upload() {
            return router -> router
                    .handle(UiRoute.post("/upload").upload(), r -> UiResponse.patch(UiPatch.of()
                            .toast(UiToast.success(r.uploads().size() + " files, q=" + r.query("q")))))
                    .handle(UiRoute.post("/note"), r -> UiResponse.text("no body read"));
        }

        @Bean
        UiRouterCustomizer uploadToast() {
            return router -> router.onError(UiRequest.TooLargeException.class,
                    e -> UiResponse.patch(UiPatch.of().toast(UiToast.error(e.getMessage()).title("Upload failed"))));
        }
    }

    @org.springframework.web.bind.annotation.RestController
    static class ApiController {
        @org.springframework.web.bind.annotation.PostMapping("/api/upload")
        String upload(@org.springframework.web.bind.annotation.RequestPart("files")
                      org.springframework.web.multipart.MultipartFile files) {
            return "api " + files.getSize();
        }
    }

    abstract static class Limit {

        @LocalServerPort
        int port;

        private final HttpClient client = HttpClient.newHttpClient();

        HttpResponse<String> upload(String path, int size) throws Exception {
            String boundary = "b0undary";
            String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.txt\"\r\n"
                    + "Content-Type: text/plain\r\n\r\n" + "x".repeat(size) + "\r\n--" + boundary + "--\r\n";
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }

        @Test
        void takesAnUploadWithinTheLimit() throws Exception {
            var answer = upload("/upload?q=x", 5);
            assertEquals(200, answer.statusCode());
            assertTrue(answer.body().contains("1 files, q=x"), answer.body());
        }

        @Test
        void answersAnUploadAboveTheLimitThroughTheRouter() throws Exception {
            var answer = upload("/upload?q=x", 100);
            assertEquals(200, answer.statusCode(), answer.body());
            assertTrue(answer.body().contains("\"title\":\"Upload failed\""), answer.body());
            assertTrue(answer.body().contains("The upload is larger than"), answer.body());
        }

        @Test
        void leavesAnEndpointThatDoesNotReadTheBodyAlone() throws Exception {
            assertEquals("no body read", upload("/note", 100).body());
        }
    }

    abstract static class SpringLimit extends Limit {

        @Test
        void leavesOtherAddressesToSpring() throws Exception {
            assertEquals(413, upload("/api/upload", 100).statusCode());
        }
    }

    /** The servlet container's own limit, with no MultipartResolver in between. */
    @org.springframework.context.annotation.Configuration
    static class ContainerLimit {
        @Bean
        jakarta.servlet.MultipartConfigElement multipartConfig() {
            return new jakarta.servlet.MultipartConfigElement("", 10, -1, 0);
        }
    }

    @Nested
    @SpringBootTest(classes = App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "spring.servlet.multipart.max-file-size=10B")
    class ReadBeforeTheRoute extends SpringLimit {
    }

    @Nested
    @SpringBootTest(classes = App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"spring.servlet.multipart.max-file-size=10B", "spring.servlet.multipart.resolve-lazily=true"})
    class ReadByTheRoute extends SpringLimit {
    }

    @Nested
    @SpringBootTest(classes = {App.class, ContainerLimit.class}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "spring.servlet.multipart.enabled=false")
    class ReadWithoutAResolver extends Limit {
    }
}
