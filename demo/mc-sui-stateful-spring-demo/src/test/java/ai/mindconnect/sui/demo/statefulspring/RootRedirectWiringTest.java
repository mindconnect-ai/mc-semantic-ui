package ai.mindconnect.sui.demo.statefulspring;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The other way to a start page, as the README shows it: a plain Spring
 * redirect. Registered at {@code /start} and at {@code /}: the first forwards,
 * at the second the stateful start page wins — a redirect at {@code /} needs
 * {@code HomePage} unregistered.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.shutdown=immediate")
class RootRedirectWiringTest {

    @TestConfiguration
    static class Redirects implements WebMvcConfigurer {
        @Override
        public void addViewControllers(ViewControllerRegistry registry) {
            registry.addRedirectViewController("/start", "/customers");
            registry.addRedirectViewController("/", "/customers");
        }
    }

    @LocalServerPort
    int port;

    @Test
    void aSpringRedirectForwards_butAPageAtTheRootComesFirst() throws Exception {
        var http = HttpClient.newHttpClient();
        var start = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/start")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(start.statusCode()).isEqualTo(302);
        assertThat(start.headers().firstValue("Location").orElseThrow()).endsWith("/customers");

        var root = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"))
                .header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofString());
        assertThat(root.statusCode()).isEqualTo(200);
        assertThat(root.body()).contains("Stateful Spring demo");
    }
}
