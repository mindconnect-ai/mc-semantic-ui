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

import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
                .handle(UiRoute.get("/nothing"), r -> UiResponse.json(null));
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
}
