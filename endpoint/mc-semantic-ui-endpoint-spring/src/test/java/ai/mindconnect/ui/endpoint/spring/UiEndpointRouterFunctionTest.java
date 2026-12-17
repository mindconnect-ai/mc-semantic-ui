package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.ssr.SuiServerRenderer;
import ai.mindconnect.ui.ssr.UiPageHtmlMessageConverter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UiEndpointRouterFunctionTest {

    static final UiRoute DETAIL = UiRoute.get("/agents/{name}");
    static final UiRoute SAVE = UiRoute.post("/agents");
    static final UiRoute DELETE = UiRoute.delete("/agents/{name}");
    static final UiRoute EXPORT = UiRoute.get("/agents/export").download();
    static final UiRoute IMPORT = UiRoute.post("/agents/import").upload();
    static final UiRoute ATTACH = UiRoute.post("/agents/attach").upload();
    static final UiRoute WATCH = UiRoute.post("/agents/watch").streaming();
    static final UiRoute COUNT = UiRoute.post("/count");
    static final UiRoute SECRET = UiRoute.get("/secret");
    static final UiRoute ANSWER = UiRoute.get("/answer/{kind}");

    record AgentForm(String name, int retries) {
    }

    record AttachOptions(boolean index, boolean silent, String note, String folder) {
    }

    private MockMvc mvc;
    private final AtomicReference<UiEventSink> sink = new AtomicReference<>();

    @BeforeEach
    void mount() {
        var router = new UiRouter()
                .handle(DETAIL, r -> "billing".equals(r.path("name"))
                        ? UiResponse.page(page(r.path("name") + " in " + r.value("namespace", String.class)))
                        : UiResponse.notFound())
                .handle(SAVE, r -> {
                    var form = r.body(AgentForm.class);
                    return UiResponse.patch(UiPatch.of().toast(UiToast.success(form.name() + ":" + form.retries())));
                })
                .handle(DELETE, r -> UiResponse.navigate("/agents/billing"))
                .handle(EXPORT, r -> UiResponse.file("agents ä.csv", "text/csv", 3,
                        () -> new ByteArrayInputStream("a,b".getBytes(StandardCharsets.UTF_8))))
                .handle(IMPORT, r -> {
                    var file = r.uploads().get(0);
                    try (var in = file.content().open()) {
                        return UiResponse.patch(UiPatch.of().toast(UiToast.success(
                                file.name() + "=" + new String(in.readAllBytes(), StandardCharsets.UTF_8)
                                        + " note=" + r.form().get("note"))));
                    }
                })
                .handle(ATTACH, r -> {
                    var options = r.body(AttachOptions.class);
                    return UiResponse.patch(UiPatch.of().toast(UiToast.success(r.uploads().get(0).name()
                            + " index=" + options.index() + " silent=" + options.silent()
                            + " note=" + options.note() + " folder=" + options.folder())));
                })
                .handle(ANSWER, r -> switch (r.path("kind")) {
                    case "text" -> UiResponse.text("# Hällo", "text/markdown");
                    case "plain" -> UiResponse.text("hi");
                    case "busy" -> UiResponse.unavailable("Traces are not enabled");
                    case "failed" -> UiResponse.failed("Compression failed");
                    case "large" -> UiResponse.tooLarge("Archive exceeds 200 MB");
                    case "gone" -> UiResponse.notFound("No such skill");
                    case "zip" -> UiResponse.file("all.zip", "application/zip", out -> out.write(new byte[] {80, 75, 3}));
                    case "inline" -> UiResponse.file("a.txt", "not a type", 2,
                            () -> new ByteArrayInputStream(new byte[] {104, 105})).inline();
                    default -> UiResponse.notFound();
                })
                .handle(WATCH, r -> UiResponse.stream("stock", "Stock", "/agents", sink::set))
                .handle(COUNT, r -> {
                    int[] counter = r.session().get("counter", () -> new int[1]);
                    return UiResponse.patch(UiPatch.of().toast(UiToast.success("n=" + ++counter[0])));
                })
                .handle(SECRET, r -> "why".equals(r.query("ask")) ? UiResponse.forbidden("Admins only")
                        : "who".equals(r.query("ask")) ? UiResponse.unauthorized()
                        : "bad".equals(r.query("ask")) ? UiResponse.invalid(null) : UiResponse.forbidden());

        var mapper = new ObjectMapper().findAndRegisterModules();
        mvc = MockMvcBuilders
                .routerFunctions(UiEndpointRouterFunction.of(router,
                        List.of((http, request) -> request.value("namespace", "acme"))))
                .setMessageConverters(new UiPageHtmlMessageConverter(new SuiServerRenderer(mapper)),
                        new StringHttpMessageConverter(), new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    private static UiPage page(String text) {
        var node = new UiText();
        node.setText(text);
        return UiPage.show(node);
    }

    @Test
    void servesAPageAsJsonOrHtmlDependingOnWhatTheClientAccepts() throws Exception {
        mvc.perform(get("/agents/billing").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("page"))
                .andExpect(jsonPath("$.node.text").value("billing in acme"));

        mvc.perform(get("/agents/billing").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<div id=\"sui-root\">")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("billing in acme")));
    }

    @Test
    void answersNotFoundForbiddenAndUnknownRoutes() throws Exception {
        mvc.perform(get("/agents/nobody").accept(MediaType.APPLICATION_JSON)).andExpect(status().isNotFound());
        mvc.perform(get("/secret")).andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Content-Type"));
        mvc.perform(get("/secret?ask=why")).andExpect(status().isForbidden())
                .andExpect(content().string("Admins only"));
        mvc.perform(get("/secret?ask=who")).andExpect(status().isUnauthorized());
        mvc.perform(get("/secret?ask=bad")).andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("Content-Type"));
        mvc.perform(get("/no/such/route")).andExpect(status().isNotFound());
    }

    @Test
    void readsTheBodyFromJsonAndFromAForm() throws Exception {
        mvc.perform(post("/agents").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"a\",\"retries\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toasts[0].message").value("a:2"));

        mvc.perform(post("/agents").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("name", "b").param("retries", "5"))
                .andExpect(jsonPath("$.toasts[0].message").value("b:5"));
    }

    @Test
    void answersABodyThatCannotBeReadWithBadRequest() throws Exception {
        mvc.perform(post("/agents").contentType(MediaType.APPLICATION_JSON).content("{\"retries\":\"many\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("The request body is not a AgentForm"));
    }

    @Test
    void navigatesWithSeeOther() throws Exception {
        mvc.perform(delete("/agents/billing"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/agents/billing"));
    }

    @Test
    void sendsTextWithItsContentType() throws Exception {
        mvc.perform(get("/answer/text")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/markdown;charset=UTF-8"))
                .andExpect(content().bytes("# Hällo".getBytes(StandardCharsets.UTF_8)));
        mvc.perform(get("/answer/plain")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/plain;charset=UTF-8"))
                .andExpect(content().string("hi"));
    }

    @Test
    void answersARefusalWithItsStatusAndTheReasonAsText() throws Exception {
        mvc.perform(get("/answer/busy")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string("Traces are not enabled"));
        mvc.perform(get("/answer/failed")).andExpect(status().isInternalServerError())
                .andExpect(content().string("Compression failed"));
        mvc.perform(get("/answer/large")).andExpect(status().isPayloadTooLarge())
                .andExpect(content().string("Archive exceeds 200 MB"));
        mvc.perform(get("/answer/gone")).andExpect(status().isNotFound())
                .andExpect(content().string("No such skill"));
    }

    @Test
    void sendsAWrittenFileWithoutALengthAndAnInlineOneForTheBrowserToShow() throws Exception {
        mvc.perform(get("/answer/zip")).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Content-Length"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")))
                .andExpect(content().bytes(new byte[] {80, 75, 3}));
        // A content type that cannot be read is sent as plain bytes instead of failing the call.
        mvc.perform(get("/answer/inline")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/octet-stream"))
                .andExpect(header().string("Content-Length", "2"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline;")))
                .andExpect(content().string("hi"));
    }

    @Test
    void sendsAFileAsAnAttachment() throws Exception {
        var result = mvc.perform(get("/agents/export"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(content().string("a,b"))
                .andReturn();
        String disposition = result.getResponse().getHeader("Content-Disposition");
        assertTrue(disposition.startsWith("attachment;"), disposition);
        assertTrue(disposition.contains("agents"), disposition);
    }

    @Test
    void handsUploadsToTheHandler() throws Exception {
        mvc.perform(multipart("/agents/import")
                        .file(new MockMultipartFile("files", "agents.csv", "text/csv", "x,y".getBytes()))
                        .param("note", "hello"))
                .andExpect(jsonPath("$.toasts[0].message").value("agents.csv=x,y note=hello"));
    }

    /** What the UPLOAD behaviour sends for a trigger with a payload: the files, then the node's values as text. */
    @Test
    void readsTheValuesSentBesideAFileIntoTheBody() throws Exception {
        mvc.perform(multipart("/agents/attach")
                        .file(new MockMultipartFile("files", "agents.csv", "text/csv", "x,y".getBytes()))
                        .param("index", "true").param("silent", "false").param("note", "Q3 report"))
                .andExpect(jsonPath("$.toasts[0].message")
                        .value("agents.csv index=true silent=false note=Q3 report folder=null"));
    }

    @Test
    void keepsSessionStateBetweenCalls() throws Exception {
        var session = new org.springframework.mock.web.MockHttpSession();
        mvc.perform(post("/count").session(session)).andExpect(jsonPath("$.toasts[0].message").value("n=1"));
        mvc.perform(post("/count").session(session)).andExpect(jsonPath("$.toasts[0].message").value("n=2"));
    }

    @Test
    void streamsEventsWithTheChannelHeaders() throws Exception {
        var started = mvc.perform(post("/agents/watch"))
                .andExpect(request().asyncStarted())
                .andExpect(header().string("Sui-Stream-Channel", "stock"))
                .andExpect(header().string("Sui-Stream-Label", "Stock"))
                .andExpect(header().string("Sui-Stream-Return-Href", "/agents"))
                .andReturn();

        var closed = new boolean[1];
        sink.get().onClose(() -> closed[0] = true);
        sink.get().send("delta", 1, java.util.Map.of("text", "hi"));
        sink.get().heartbeat();
        sink.get().send("done", "bye");
        sink.get().close();

        var body = mvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("event:delta"), body);
        assertTrue(body.contains("id:1"), body);
        assertTrue(body.contains("data:{\"text\":\"hi\"}"), body);
        assertTrue(body.contains(":heartbeat"), body);
        assertTrue(body.contains("event:done"), body);
        assertTrue(closed[0]);
        assertEquals("text/event-stream", started.getResponse().getContentType().split(";")[0]);
    }
}
