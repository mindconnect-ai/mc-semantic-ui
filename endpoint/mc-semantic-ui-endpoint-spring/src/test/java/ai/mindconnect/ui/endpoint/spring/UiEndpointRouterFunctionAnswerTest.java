package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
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
                // What the processor writes for @UiGet({"", "/api"}) on @UiEndpoint("/registry").
                .handle(UiRoute.get("/registry"), r -> UiResponse.text("registries"))
                .handle(UiRoute.get("/registry/api"), r -> UiResponse.text("registries"))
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
                        .withHeader("X-Accel-Buffering", "no"));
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
    void answersOneHandlerAtEachOfItsPaths() throws Exception {
        for (String path : List.of("/registry", "/registry/api")) {
            mvc.perform(get(path)).andExpect(content().string("registries"));
        }
    }

    @Test
    void replacesAValueInTheSession() throws Exception {
        var session = new org.springframework.mock.web.MockHttpSession();
        mvc.perform(post("/shown/a").session(session)).andExpect(content().string("a"));
        mvc.perform(post("/shown/b").session(session)).andExpect(content().string("b"));
        mvc.perform(post("/shown/-").session(session)).andExpect(content().string("none"));
    }
}
