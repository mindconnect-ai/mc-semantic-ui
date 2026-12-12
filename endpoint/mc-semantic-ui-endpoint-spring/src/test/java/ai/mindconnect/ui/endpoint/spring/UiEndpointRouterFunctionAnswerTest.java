package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiText;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The answers beyond pages and patches, and what travels beside an answer, over Spring MVC. */
class UiEndpointRouterFunctionAnswerTest {

    private MockMvc mvc;

    @BeforeEach
    void mount() {
        var node = new UiText();
        node.setText("prices");
        var router = new UiRouter()
                .handle(UiRoute.delete("/streams/{id}"), r -> UiResponse.noContent())
                .handle(UiRoute.get("/streams"), r -> UiResponse.json(List.of(Map.of("channelId", "c1"))))
                .handle(UiRoute.get("/prices"), r -> UiResponse.json(node))
                .handle(UiRoute.get("/nothing"), r -> UiResponse.json(null))
                .handle(UiRoute.post("/shown/{id}"), r -> {
                    r.session().put("shown", "-".equals(r.path("id")) ? null : r.path("id"));
                    return UiResponse.text(r.session().get("shown", () -> "none"));
                })
                .handle(UiRoute.get("/tag"), r -> UiResponse.text(r.header("if-none-match") + " " + r.header("X-Missing")))
                .handle(UiRoute.get("/file"), r -> UiResponse.file("a.png", "image/png", 2,
                        () -> new ByteArrayInputStream(new byte[] {1, 2})).inline().cacheFor(Duration.ofHours(1)))
                .handle(UiRoute.get("/icons"), r -> UiResponse.json(List.of("add"))
                        .cacheFor(Duration.ofHours(1)).withHeader("cache-control", "max-age=86400"))
                .handle(UiRoute.get("/text"), r -> UiResponse.text("a,b").withHeader("Content-Type", "text/csv")
                        .withHeader("X-Frame-Options", "SAMEORIGIN").withHeader("X-Frame-Options", "DENY"))
                .handle(UiRoute.get("/gone"), r -> UiResponse.notFound("No such file").withHeader("X-Reason", "gone"))
                .handle(UiRoute.post("/watch").streaming(), r -> UiResponse.stream("c1", null, null, sink -> { })
                        .withHeader("X-Accel-Buffering", "no"))
                .handle(UiRoute.get("/brand"), r -> UiResponse.text(r.host() + " " + r.cookie("relogin")))
                .handle(UiRoute.get("/no-access"), r -> UiResponse.forbidden("<h1>No access</h1>", "text/html")
                        .withCookie(UiResponse.Cookie.of("relogin", "1").withMaxAge(Duration.ofMinutes(10))))
                .handle(UiRoute.get("/style"), r -> UiResponse.text("p{}", "text/css").cacheForEveryone(Duration.ofDays(1)))
                .handle(UiRoute.get("/agents"), r -> UiResponse.page(UiPage.show(node)))
                .shell((r, page) -> UiResponse.html("<html>shell of " + r.host() + "</html>"));
        var mapper = new ObjectMapper().findAndRegisterModules();
        mvc = MockMvcBuilders.routerFunctions(UiEndpointRouterFunction.of(router))
                .setMessageConverters(new StringHttpMessageConverter(), new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void answersNoContentWithoutABody() throws Exception {
        mvc.perform(delete("/streams/c1")).andExpect(status().isNoContent())
                .andExpect(content().string(""));
    }

    @Test
    void writesBareJsonAndANodeAsItsOwnJson() throws Exception {
        mvc.perform(get("/streams")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[0].channelId").value("c1"));
        mvc.perform(get("/prices")).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("text"))
                .andExpect(jsonPath("$.text").value("prices"));
        mvc.perform(get("/nothing")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/json"))
                .andExpect(content().string("null"));
    }

    @Test
    void sendsTheEndpointsHeadersWithAnyAnswer() throws Exception {
        mvc.perform(get("/file")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, max-age=3600"))
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline;")));
        mvc.perform(get("/icons")).andExpect(status().isOk())
                .andExpect(header().stringValues("Cache-Control", "max-age=86400"))
                .andExpect(jsonPath("$[0]").value("add"));
        mvc.perform(get("/text")).andExpect(status().isOk())
                .andExpect(header().stringValues("Content-Type", "text/csv"))
                .andExpect(header().stringValues("X-Frame-Options", "DENY"))
                .andExpect(content().string("a,b"));
        mvc.perform(get("/gone")).andExpect(status().isNotFound())
                .andExpect(header().string("X-Reason", "gone"))
                .andExpect(content().string("No such file"));
        mvc.perform(post("/watch"))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(header().string("Sui-Stream-Channel", "c1"));
    }

    @Test
    void readsAHeaderByANameInAnyCase() throws Exception {
        mvc.perform(get("/tag").header("If-None-Match", "\"7\"")).andExpect(content().string("\"7\" null"));
    }

    @Test
    void replacesAValueInTheSession() throws Exception {
        var session = new org.springframework.mock.web.MockHttpSession();
        mvc.perform(post("/shown/a").session(session)).andExpect(content().string("a"));
        mvc.perform(post("/shown/b").session(session)).andExpect(content().string("b"));
        mvc.perform(post("/shown/-").session(session)).andExpect(content().string("none"));
    }

    @Test
    void readsTheHostTheCallerAddressedAndItsCookies() throws Exception {
        mvc.perform(get("/brand").with(request -> {
                    request.setServerName("brand.example");
                    return request;
                }).cookie(new jakarta.servlet.http.Cookie("relogin", "1")))
                .andExpect(content().string("brand.example 1"));
    }

    @Test
    void refusesWithADocumentOfItsOwnAndSetsACookie() throws Exception {
        mvc.perform(get("/no-access")).andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string("<h1>No access</h1>"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.startsWith("relogin=1; Path=/; Max-Age=600;"),
                        org.hamcrest.Matchers.containsString("HttpOnly"),
                        org.hamcrest.Matchers.containsString("SameSite=Lax"),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Secure")))));
        mvc.perform(get("https://localhost/no-access").secure(true))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Secure")));
    }

    @Test
    void letsASharedCacheKeepWhatIsTheSameForEveryone() throws Exception {
        mvc.perform(get("/style")).andExpect(header().string("Cache-Control", "public, max-age=86400"))
                .andExpect(content().string("p{}"));
    }

    @Test
    void answersABrowserWithTheShellAndTheAppWithThePage() throws Exception {
        mvc.perform(get("/agents").accept(MediaType.TEXT_HTML, MediaType.APPLICATION_XHTML_XML).with(request -> {
                    request.setServerName("brand.example");
                    return request;
                }))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string("<html>shell of brand.example</html>"));
        mvc.perform(get("/agents").accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }
}
