package ai.mindconnect.ui.endpoint.processor;

import ai.mindconnect.ui.endpoint.UiEndpointBinding;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiTrigger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ServiceLoader;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compiles annotated classes with the processor and runs what it wrote: the
 * routes are dispatched through a real {@link UiRouter}, the trigger methods
 * are called.
 */
class UiEndpointProcessorTest {

    private static final String AGENTS = """
            package demo;

            import ai.mindconnect.ui.endpoint.*;
            import ai.mindconnect.ui.model.*;
            import java.util.*;

            @UiEndpoint("/agents")
            public class AgentEndpoints {

                public enum Mode { FAST, CAREFUL }
                public record AgentForm(String name, int retries) { }

                private static UiPatch say(String text) {
                    return UiPatch.of().toast(UiToast.success(text));
                }

                @UiGet
                UiPatch list(@UiQuery String q, @UiQuery int page, @UiQuery("only") Boolean active) {
                    return say("list q=" + q + " page=" + page + " active=" + active);
                }

                @UiGet("/{name}")
                Optional<UiPage> detail(String name) {
                    return "billing".equals(name) ? Optional.of(UiPage.show(new UiText())) : Optional.empty();
                }

                @UiPost
                UiPatch save(AgentForm form) {
                    return say("save " + form.name() + " x" + form.retries());
                }

                @UiPut("/{id}/mode/{mode}")
                UiPatch mode(Mode mode, UUID id, AgentForm form, java.security.Principal user,
                             @UiValue("tenant") String tenant) {
                    return say("mode " + id + " " + mode + " " + form.name() + " by "
                            + (user == null ? null : user.getName()) + " in " + tenant);
                }

                public record Caller(String name) { }

                @UiPost("/{name}/tags")
                UiPatch tag(String name, Map<String, Object> body, @UiValue Caller caller) {
                    return say("tag " + name + " " + body.get("tags") + " by " + caller.name());
                }

                @UiGet("/open")
                UiPatch open(@UiValue Caller caller) {
                    return say("open");
                }

                @UiDelete("/{name}")
                UiResponse delete(String name, UiRequest request, UiSession session, Locale locale) {
                    return name.equals(request.path("name")) && session != null && locale != null
                            ? UiResponse.navigate("/agents") : UiResponse.forbidden();
                }

                @UiDelete("/{agent}/tools/{tool}")
                UiPatch removeTool(String agent, long tool) {
                    return say("remove " + tool + " from " + agent);
                }

                @UiPost("/import")
                UiPatch importCsv(List<UiUploadedFile> files, UiUploadedFile first, @UiQuery String into) {
                    return say("import " + files.size() + " first=" + first.name() + " into=" + into);
                }

                public record AttachOptions(boolean index, String note) { }

                @UiPost("/attach")
                UiPatch attach(UiUploadedFile file, AttachOptions options) {
                    return say("attach " + file.name() + " index=" + options.index() + " note=" + options.note());
                }

                @UiPost(value = "/{name}/run", stream = true)
                UiResponse run(String name, Map<String, String> fields) {
                    return UiResponse.stream(sink -> sink.send("line", name + fields));
                }

                @UiGet(value = "/export", download = true)
                UiResponse export() {
                    return UiResponse.notFound();
                }

                UiPatch notAnEndpoint() {
                    return null;
                }
            }
            """;

    @TempDir
    static Path output;
    private static ClassLoader compiled;
    private static Class<?> routes;
    private static UiRouter router;

    @BeforeAll
    static void compileTheExample() throws Exception {
        assertEquals(List.of(), compile(output, "demo.AgentEndpoints", AGENTS));
        compiled = new URLClassLoader(new java.net.URL[] {output.toUri().toURL()},
                UiEndpointProcessorTest.class.getClassLoader());
        routes = compiled.loadClass("demo.AgentRoutes");
        Class<?> endpoints = compiled.loadClass("demo.AgentEndpoints");
        Object target = endpoints.getConstructor().newInstance();
        router = new UiRouter().add((UiEndpoints) compiled.loadClass("demo.AgentBinding")
                .getMethod("bind", endpoints).invoke(null, target));
    }

    // ---- the routes ----

    @Test
    void declaresEveryRouteAsAConstant() throws Exception {
        assertEquals(UiRoute.get("/agents"), route("LIST"));
        assertEquals(UiRoute.put("/agents/{id}/mode/{mode}"), route("MODE"));
        assertEquals(UiRoute.delete("/agents/{agent}/tools/{tool}"), route("REMOVE_TOOL"));
        assertEquals(UiRoute.post("/agents/import").upload(), route("IMPORT_CSV"));
        assertEquals(UiRoute.post("/agents/{name}/run").streaming(), route("RUN"));
        assertEquals(UiRoute.get("/agents/export").download(), route("EXPORT"));
        assertEquals(UiRoute.post("/agents/attach").upload(), route("ATTACH"));
        assertEquals(12, router.routes().size());
    }

    @Test
    void readsQueryValuesByNameAndType() throws Exception {
        assertEquals("list q=bill page=2 active=true", toast(call("GET", "/agents",
                b -> b.query("q", "bill").query("page", "2").query("only", "true"))));
        assertEquals("list q=null page=0 active=null", toast(call("GET", "/agents", b -> b)));
    }

    @Test
    void turnsAnEmptyOptionalIntoNotFound() throws Exception {
        assertInstanceOf(UiResponse.Page.class, call("GET", "/agents/billing", b -> b));
        assertInstanceOf(UiResponse.NotFound.class, call("GET", "/agents/nobody", b -> b));
    }

    @Test
    void readsTheBodyPathValuesTheUserAndHostValues() throws Exception {
        assertEquals("save billing x3", toast(call("POST", "/agents", b -> b.json("{\"name\":\"billing\",\"retries\":3}"))));

        var id = UUID.randomUUID();
        assertEquals("mode " + id + " CAREFUL billing by ada in acme", toast(call("PUT", "/agents/" + id + "/mode/CAREFUL",
                b -> b.json("{\"name\":\"billing\"}").user(() -> "ada").value("tenant", "acme"))));
        assertEquals("remove 7 from a b", toast(call("DELETE", "/agents/a%20b/tools/7", b -> b)));
    }

    @Test
    void readsAHostValueByItsTypeAndOnlyWhenTheMethodAsksForIt() throws Exception {
        Class<?> callerType = compiled.loadClass("demo.AgentEndpoints$Caller");
        Object ada = callerType.getConstructor(String.class).newInstance("ada");
        var asked = new int[1];
        java.util.function.Supplier<Object> caller = () -> {
            asked[0]++;
            return ada;
        };
        assertEquals("tag billing [a, b] by ada", toast(call("POST", "/agents/billing/tags",
                b -> typed(b, callerType, caller).json("{\"tags\":[\"a\",\"b\"]}"))));
        assertEquals(1, asked[0]);

        // A route that never asks who is calling does not make the host find out.
        assertEquals("list q=null page=0 active=null", toast(call("GET", "/agents", b -> typed(b, callerType, caller))));
        assertEquals(1, asked[0]);

        // What resolving the caller refuses with reaches whoever dispatched.
        var refused = org.junit.jupiter.api.Assertions.assertThrows(SecurityException.class, () -> call("GET", "/agents/open",
                b -> typed(b, callerType, () -> { throw new SecurityException("signed out"); })));
        assertEquals("signed out", refused.getMessage());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static UiRequest.Builder typed(UiRequest.Builder builder, Class type, java.util.function.Supplier supplier) {
        return builder.value(type, supplier);
    }

    @Test
    void keepsTheRoutesFreeOfTheEndpointsClassAndPutsThemWhereAsked(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.web.OrderEndpoints", """
                package demo.web;
                import ai.mindconnect.ui.endpoint.*;
                import ai.mindconnect.ui.model.*;
                @UiEndpoint(value = "/orders", routes = "demo.route")
                public class OrderEndpoints {
                    public record OrderForm(String item) { }
                    @UiPost("/{id}") UiPatch update(long id, OrderForm form) { return UiPatch.of(); }
                }
                """));
        String routes = Files.readString(out.resolve("demo/route/OrderRoutes.java"));
        assertTrue(routes.startsWith("package demo.route;"), routes);
        assertTrue(routes.contains("public static UiTrigger update(UiNode payload, long id)"), routes);
        assertTrue(!routes.contains("demo.web") && !routes.contains("OrderForm"), routes);

        String binding = Files.readString(out.resolve("demo/web/OrderBinding.java"));
        assertTrue(binding.contains("import demo.route.OrderRoutes;"), binding);
        assertTrue(binding.contains("router.handle(OrderRoutes.UPDATE, r -> UiResponse.patch("
                + "target.update(r.path(\"id\", long.class), r.requireBody(OrderEndpoints.OrderForm.class))));"), binding);
        assertEquals("demo.web.OrderBinding\n", Files.readString(
                out.resolve("META-INF/services/ai.mindconnect.ui.endpoint.UiEndpointBinding")));
    }

    @Test
    void answersAPathValueOfTheWrongTypeAsInvalid() throws Exception {
        var notANumber = assertInstanceOf(UiResponse.Invalid.class, call("DELETE", "/agents/a/tools/seven", b -> b));
        assertEquals("Path value 'tool' is not a long: seven", notANumber.message());
        assertInstanceOf(UiResponse.Invalid.class, call("PUT", "/agents/" + UUID.randomUUID() + "/mode/SLOPPY", b -> b));
    }

    @Test
    void passesTheRequestTheSessionAndTheLocale() throws Exception {
        assertEquals("/agents", assertInstanceOf(UiResponse.Navigate.class, call("DELETE", "/agents/billing", b -> b)).url());
    }

    @Test
    void passesUploadsAndTheFormFields() throws Exception {
        var file = new UiUploadedFile("files", "a.csv", "text/csv", 1, () -> new ByteArrayInputStream(new byte[1]));
        assertEquals("import 1 first=a.csv into=team", toast(call("POST", "/agents/import",
                b -> b.uploads(List.of(file)).query("into", "team"))));
        assertInstanceOf(UiResponse.Stream.class, call("POST", "/agents/billing/run",
                b -> b.form(java.util.Map.of("prompt", "hi"))));
    }

    @Test
    void passesAnUploadAndTheValuesSentBesideIt() throws Exception {
        var file = new UiUploadedFile("files", "a.csv", "text/csv", 1, () -> new ByteArrayInputStream(new byte[1]));
        assertEquals("attach a.csv index=true note=Q3 report", toast(call("POST", "/agents/attach",
                b -> b.uploads(List.of(file)).form(java.util.Map.of("index", "true", "note", "Q3 report")))));

        UiTrigger attach = trigger("attach", new Class<?>[] {String.class}, "upload-options");
        assertEquals(UiTrigger.Behavior.UPLOAD, attach.getBehavior());
        assertEquals("/agents/attach", attach.getUrl());
        assertEquals("upload-options", attach.getPayload());
    }

    @Test
    void neverCallsTheMethodWithABodyThatWasTooLarge() throws Exception {
        assertEquals("Above 10 MB", assertInstanceOf(UiResponse.TooLarge.class, call("POST", "/agents/import",
                b -> b.tooLarge("Above 10 MB"))).message());
        assertEquals("/agents", assertInstanceOf(UiResponse.Navigate.class, call("DELETE", "/agents/billing",
                b -> b.tooLarge("Above 10 MB"))).url());
    }

    // ---- what a call must bring ----

    private static final String STRICT = """
            package demo.strict;

            import ai.mindconnect.ui.endpoint.*;
            import ai.mindconnect.ui.model.*;
            import java.util.*;

            @UiEndpoint(value = "/docs", name = "Doc")
            public class DocumentUiService {

                public record Draft(String title) { }

                private static UiPatch say(String text) {
                    return UiPatch.of().toast(UiToast.success(text));
                }

                @UiPost
                UiPatch create(Draft draft) {
                    return say("create " + draft.title());
                }

                @UiPost("/search")
                UiPatch search(@UiBody(required = false) Draft filter) {
                    return say("search " + (filter == null ? "everything" : filter.title()));
                }

                @UiGet("/{id}")
                UiPatch read(@UiPath("id") UUID documentId, @UiQuery(required = true) String path,
                             @UiQuery(fallback = "") String q, @UiQuery(fallback = "20") int size) {
                    return say("read " + documentId + " path=" + path + " q=[" + q + "] size=" + size);
                }

                @UiPost("/{id}/files")
                UiPatch attach(@UiPath("id") UUID documentId,
                               @UiUploaded("attachment") List<UiUploadedFile> attachments,
                               @UiUploaded(value = "cover", required = true) UiUploadedFile cover,
                               @UiUploaded("signature") UiUploadedFile signature) {
                    return say("attach " + attachments.size() + " cover=" + cover.name()
                            + " signature=" + (signature == null ? null : signature.name()));
                }
            }
            """;

    private interface Strict {
        UiResponse call(String method, String path, Fill fill) throws Exception;
    }

    private static Strict strict(Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.strict.DocumentUiService", STRICT));
        var loader = new URLClassLoader(new java.net.URL[] {out.toUri().toURL()},
                UiEndpointProcessorTest.class.getClassLoader());
        Class<?> endpoints = loader.loadClass("demo.strict.DocumentUiService");
        var strict = new UiRouter().add((UiEndpoints) loader.loadClass("demo.strict.DocBinding")
                .getMethod("bind", endpoints).invoke(null, endpoints.getConstructor().newInstance()));
        loader.loadClass("demo.strict.DocRoutes");
        return (method, path, fill) -> strict.dispatch(fill.fill(strict.find(method, path).orElseThrow()).build());
    }

    @Test
    void refusesACallWithoutTheBodyUnlessItMayBeMissing(@TempDir Path out) throws Exception {
        Strict docs = strict(out);
        assertEquals("The request has no body",
                assertInstanceOf(UiResponse.Invalid.class, docs.call("POST", "/docs", b -> b)).message());
        assertEquals("create plan", toast(docs.call("POST", "/docs", b -> b.json("{\"title\":\"plan\"}"))));
        assertEquals("search everything", toast(docs.call("POST", "/docs/search", b -> b)));
    }

    @Test
    void refusesACallWithoutARequiredQueryValueAndFillsInFallbacks(@TempDir Path out) throws Exception {
        Strict docs = strict(out);
        UUID id = UUID.randomUUID();
        assertEquals("Query value 'path' is missing",
                assertInstanceOf(UiResponse.Invalid.class, docs.call("GET", "/docs/" + id, b -> b)).message());
        assertInstanceOf(UiResponse.Invalid.class, docs.call("GET", "/docs/" + id, b -> b.query("path", " ")));
        assertEquals("read " + id + " path=/a q=[] size=20",
                toast(docs.call("GET", "/docs/" + id, b -> b.query("path", "/a"))));
        assertEquals("read " + id + " path=/a q=[x] size=5", toast(docs.call("GET", "/docs/" + id,
                b -> b.query("path", "/a").query("q", "x").query("size", "5"))));
    }

    @Test
    void picksUploadsByTheirFormFieldAndRefusesACallWithoutARequiredOne(@TempDir Path out) throws Exception {
        Strict docs = strict(out);
        String path = "/docs/" + UUID.randomUUID() + "/files";
        var one = new UiUploadedFile("attachment", "a.pdf", null, 1, () -> new ByteArrayInputStream(new byte[1]));
        var two = new UiUploadedFile("attachment", "b.pdf", null, 1, () -> new ByteArrayInputStream(new byte[1]));
        var cover = new UiUploadedFile("cover", "c.png", null, 1, () -> new ByteArrayInputStream(new byte[1]));
        assertEquals("attach 2 cover=c.png signature=null",
                toast(docs.call("POST", path, b -> b.uploads(List.of(one, cover, two)))));
        assertEquals("The request has no file in 'cover'", assertInstanceOf(UiResponse.Invalid.class,
                docs.call("POST", path, b -> b.uploads(List.of(one)))).message());
    }

    @Test
    void reportsWhatTheNewAnnotationsCannotMean(@TempDir Path out) throws Exception {
        assertEquals(List.of("A @UiQuery parameter is required or has a fallback, not both"), compile(out, "demo.A",
                endpoint("@UiGet UiPatch list(@UiQuery(required = true, fallback = \"x\") String q) { return null; }")));
        assertEquals(List.of("The fallback \"many\" is not a int"), compile(out, "demo.A",
                endpoint("@UiGet UiPatch list(@UiQuery(fallback = \"many\") int size) { return null; }")));
        assertEquals(List.of("The path /a/{id} has no {key}"), compile(out, "demo.A",
                endpoint("@UiGet(\"/{id}\") UiPatch one(@UiPath(\"key\") String id) { return null; }")));
        assertEquals(List.of("A @UiUploaded parameter is a UiUploadedFile or a List<UiUploadedFile>, not java.lang.String"),
                compile(out, "demo.A", endpoint("@UiPost UiPatch add(@UiUploaded String file) { return null; }")));
        assertEquals(List.of("'my-name' cannot be part of a class name"), compile(out, "demo.B",
                "package demo; import ai.mindconnect.ui.endpoint.*; @UiEndpoint(name = \"my-name\") public class B { }"));
    }

    // ---- the triggers ----

    @Test
    void buildsATriggerFromTypedArguments() throws Exception {
        UiTrigger delete = trigger("delete", new Class<?>[] {String.class}, "a b");
        assertEquals("DELETE", delete.getMethod());
        assertEquals("/agents/a%20b", delete.getUrl());
        assertNull(delete.getPayload());

        UiTrigger list = trigger("list", new Class<?>[] {String.class, Integer.class, Boolean.class}, "bill", null, true);
        assertEquals("/agents?q=bill&only=true", list.getUrl());

        UiTrigger remove = trigger("removeTool", new Class<?>[] {String.class, long.class}, "billing", 7L);
        assertEquals("/agents/billing/tools/7", remove.getUrl());

        assertEquals(UiTrigger.Behavior.DOWNLOAD, trigger("export", new Class<?>[0]).getBehavior());
        UiTrigger upload = trigger("importCsv", new Class<?>[] {String.class}, "team");
        assertEquals(UiTrigger.Behavior.UPLOAD, upload.getBehavior());
        assertEquals("/agents/import?into=team", upload.getUrl());
    }

    @Test
    void sendsANodesValuesAlongByIdOrByTheNodeItself() throws Exception {
        UiTrigger byId = trigger("save", new Class<?>[] {String.class}, "agent-form");
        assertEquals("POST", byId.getMethod());
        assertEquals("/agents", byId.getUrl());
        assertEquals("agent-form", byId.getPayload());

        UiTrigger byNode = trigger("save", new Class<?>[] {UiNode.class}, UiForm.of("agent-form", "New agent"));
        assertEquals("agent-form", byNode.getPayload());

        UiTrigger run = trigger("run", new Class<?>[] {UiNode.class, String.class}, UiForm.of("prompt", "Prompt"), "billing");
        assertEquals("/agents/billing/run", run.getUrl());
        assertEquals("prompt", run.getPayload());
        assertEquals(UiTrigger.Behavior.STREAM, run.getBehavior());
    }

    @Test
    void leavesTheLastPathValueToTheRowOfATable() throws Exception {
        assertEquals("/agents/{id}", trigger("deleteRow", new Class<?>[0]).getUrl());
        assertEquals("/agents/{id}", trigger("detailRow", new Class<?>[0]).getUrl());
        assertEquals("/agents/billing/tools/{id}",
                trigger("removeToolRow", new Class<?>[] {String.class}, "billing").getUrl());
        UiTrigger run = trigger("runRow", new Class<?>[] {String.class}, "prompt");
        assertEquals("/agents/{id}/run", run.getUrl());
        assertEquals("prompt", run.getPayload());
    }

    // ---- finding the class without scanning ----

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void listsABindingAServiceLoaderFinds() throws Exception {
        List<UiEndpointBinding> bindings = ServiceLoader.load(UiEndpointBinding.class, compiled).stream()
                .map(ServiceLoader.Provider::get).toList();
        assertEquals(1, bindings.size());
        UiEndpointBinding binding = bindings.get(0);
        assertEquals("demo.AgentEndpoints", binding.type().getName());
        var bound = new UiRouter().add(binding.endpoints(binding.type().getConstructor().newInstance()));
        assertEquals(12, bound.routes().size());
    }

    private static String one(String name) {
        return "package demo; import ai.mindconnect.ui.endpoint.*; import ai.mindconnect.ui.model.*;"
                + " @UiEndpoint(\"/" + name + "\") public class " + name + "Endpoints {"
                + " @UiGet UiPatch list() { return null; } }";
    }

    private static String services(Path out) throws Exception {
        return Files.readString(out.resolve("META-INF/services/ai.mindconnect.ui.endpoint.UiEndpointBinding"));
    }

    @Test
    void keepsTheBindingsOfClassesAnIncrementalBuildDidNotCompile(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.OneEndpoints", one("One")));
        assertEquals(List.of(), compile(out, "demo.TwoEndpoints", one("Two")));
        assertEquals("demo.OneBinding\ndemo.TwoBinding\n", services(out));
    }

    @Test
    void dropsTheBindingOfAClassThatIsGone(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.OneEndpoints", one("One")));
        assertEquals(List.of(), compile(out, "demo.TwoEndpoints", one("Two")));
        // What a build tool does with the class of a deleted source; it does not know the list.
        Files.delete(out.resolve("demo/TwoEndpoints.class"));
        assertEquals(List.of(), compile(out, "demo.OneEndpoints", one("One")));
        assertEquals("demo.OneBinding\n", services(out));
    }

    @Test
    void dropsTheBindingOfAClassThatIsNoLongerAnEndpoint(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.OneEndpoints", one("One")));
        assertEquals(List.of(), compile(out, "demo.TwoEndpoints", one("Two")));
        assertEquals(List.of(), compile(out, "demo.TwoEndpoints", "package demo; public class TwoEndpoints { }"));
        assertEquals("demo.OneBinding\n", services(out));
    }

    @Test
    void shrinksTheListAlsoWhenNoEndpointClassIsCompiled(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.OneEndpoints", one("One")));
        Files.delete(out.resolve("demo/OneEndpoints.class"));
        assertEquals(List.of(), compile(out, "demo.Plain", "package demo; public class Plain { }"));
        assertEquals("", services(out));
        // And a module that never had an endpoint gets no list at all.
        Path other = out.resolve("other");
        assertEquals(List.of(), compile(other, "demo.Plain", "package demo; public class Plain { }"));
        assertTrue(Files.notExists(other.resolve("META-INF")));
    }

    // ---- what the compiler reports ----

    @Test
    void reportsAPathValueWithoutAParameter(@TempDir Path out) throws Exception {
        assertEquals(List.of("The path /a/{name} has a value {name}, but the method has no parameter named 'name'"
                        + " and none annotated @UiPath(\"name\")"),
                compile(out, "demo.A", endpoint("@UiGet(\"/{name}\") UiPatch detail() { return null; }")));
    }

    @Test
    void reportsAParameterItCannotPlace(@TempDir Path out) throws Exception {
        assertEquals(List.of("Where does 'q' come from? The path /a has no {q}. Annotate it with @UiQuery, @UiValue or @UiPath"),
                compile(out, "demo.A", endpoint("@UiGet UiPatch list(String q) { return null; }")));
    }

    @Test
    void reportsTwoBodies(@TempDir Path out) throws Exception {
        var errors = compile(out, "demo.A", endpoint(
                "public record F(String n) { } @UiPost UiPatch save(F one, F two) { return null; }"));
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).startsWith("A call has one body, but more than one parameter would be read from it: [one, two]"),
                errors.get(0));
    }

    @Test
    void reportsAResultItCannotAnswerWith(@TempDir Path out) throws Exception {
        assertEquals(List.of("An endpoint method returns UiPage, Optional<UiPage>, UiPatch or UiResponse, not java.lang.String"),
                compile(out, "demo.A", endpoint("@UiGet String list() { return null; }")));
    }

    @Test
    void reportsARouteAnsweredTwice(@TempDir Path out) throws Exception {
        assertEquals(List.of("GET /a/{x} is answered by two methods"), compile(out, "demo.A", endpoint(
                "@UiGet(\"/{x}\") UiPatch one(String x) { return null; } @UiGet(\"{x}/\") UiPatch two(String x) { return null; }")));
    }

    @Test
    void takesAnEmptyPathAndASlashAsOneAddress(@TempDir Path out) throws Exception {
        assertEquals(List.of("GET /a is answered by two methods"), compile(out, "demo.A", endpoint(
                "@UiGet(\"\") UiPatch one() { return null; } @UiGet(\"/\") UiPatch two() { return null; }")));
        assertEquals(List.of(), compile(out, "demo.B", endpoint("@UiGet(\"/\") UiPatch list() { return UiPatch.of(); }")
                .replace("class A", "class B")));
        UiRouter bound = bind(out, "demo.B", "demo.BBinding");
        assertEquals(UiRoute.get("/a"), bound.find("GET", "/a/").orElseThrow().route());
    }

    @Test
    void joinsPathsAndNamesConstants() {
        assertEquals("/", UiEndpointProcessor.join("", ""));
        assertEquals("/files", UiEndpointProcessor.join("", "files"));
        assertEquals("/agents/{name}/run", UiEndpointProcessor.join("/agents/", "/{name}/run/"));
        assertEquals("IMPORT_CSV", UiEndpointProcessor.constant("importCsv"));
        assertEquals("LIST", UiEndpointProcessor.constant("list"));
        assertEquals("target.save(r.body(AgentEndpoints.Form.class), String x, demo.sub.Other y)", UiEndpointProcessor.shorten(
                "target.save(r.body(demo.AgentEndpoints.Form.class), java.lang.String x, demo.sub.Other y)", "demo"));
    }

    // ---- headers ----

    @Test
    void readsHeadersAsTextOrOptional(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.A", endpoint("""
                @UiGet UiPatch tag(@UiRequestHeader("If-None-Match") String tag, @UiRequestHeader("X-Trace") Optional<String> trace) {
                    return UiPatch.of().toast(UiToast.success(tag + " " + trace.orElse("none")));
                }""").replace("import ai.mindconnect.ui.model.*;", "import ai.mindconnect.ui.model.*; import java.util.*;")));
        UiRouter bound = bind(out, "demo.A", "demo.ABinding");
        assertEquals("\"7\" none", toast(bound.dispatch(bound.find("GET", "/a").orElseThrow()
                .header("if-none-match", "\"7\"").build())));
        assertEquals("null t1", toast(bound.dispatch(bound.find("GET", "/a").orElseThrow()
                .header("X-TRACE", "t1").build())));
        assertEquals(List.of("A @UiRequestHeader parameter is a String or an Optional<String>, not int"), compile(out, "demo.B",
                endpoint("@UiGet UiPatch tag(@UiRequestHeader(\"X-N\") int n) { return null; }").replace("class A", "class B")));
    }

    @Test
    void readsCookiesAsTextOrOptional(@TempDir Path out) throws Exception {
        assertEquals(List.of(), compile(out, "demo.A", endpoint("""
                @UiGet UiPatch relogin(@UiCookie("relogin") String relogin, @UiCookie("theme") Optional<String> theme) {
                    return UiPatch.of().toast(UiToast.success(relogin + " " + theme.orElse("none")));
                }""").replace("import ai.mindconnect.ui.model.*;", "import ai.mindconnect.ui.model.*; import java.util.*;")));
        UiRouter bound = bind(out, "demo.A", "demo.ABinding");
        assertEquals("1 none", toast(bound.dispatch(bound.find("GET", "/a").orElseThrow().cookie("relogin", "1").build())));
        assertEquals("null dark", toast(bound.dispatch(bound.find("GET", "/a").orElseThrow()
                .header("Cookie", "theme=dark").build())));
        assertEquals(List.of("A @UiCookie parameter is a String or an Optional<String>, not int"), compile(out, "demo.B",
                endpoint("@UiGet UiPatch tag(@UiCookie(\"n\") int n) { return null; }").replace("class A", "class B")));
    }

    private static UiRouter bind(Path out, String endpoints, String binding) throws Exception {
        var loader = new URLClassLoader(new java.net.URL[] {out.toUri().toURL()}, UiEndpointProcessorTest.class.getClassLoader());
        Class<?> type = loader.loadClass(endpoints);
        return new UiRouter().add((UiEndpoints) loader.loadClass(binding).getMethod("bind", type)
                .invoke(null, type.getConstructor().newInstance()));
    }

    // ---- helpers ----

    private static String endpoint(String members) {
        return "package demo; import ai.mindconnect.ui.endpoint.*; import ai.mindconnect.ui.model.*;"
                + " @UiEndpoint(\"/a\") public class A { " + members + " }";
    }

    /** Compiles one class with the processor; the errors it reported, empty when it compiled. */
    private static List<String> compile(Path output, String className, String source) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var file = new SimpleJavaFileObject(URI.create("string:///" + className.replace('.', '/') + ".java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return source;
            }
        };
        Files.createDirectories(output);
        // Surefire may start the tests from a jar that only names the class path; this is the real one.
        String classPath = System.getProperty("surefire.real.class.path", System.getProperty("java.class.path"));
        var task = compiler.getTask(null, null, diagnostics,
                // The output folder is on the class path, as a build tool has it: what an earlier
                // compilation left there can be seen.
                List.of("-d", output.toString(), "-classpath", classPath + java.io.File.pathSeparator + output,
                        "-parameters"), null, List.of(file));
        task.setProcessors(List.of(new UiEndpointProcessor()));
        task.call();
        return diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                .map(d -> d.getMessage(null)).toList();
    }

    private static UiRoute route(String constant) throws Exception {
        return (UiRoute) routes.getField(constant).get(null);
    }

    private static UiTrigger trigger(String method, Class<?>[] types, Object... arguments) throws Exception {
        return (UiTrigger) routes.getMethod(method, types).invoke(null, arguments);
    }

    private interface Fill {
        UiRequest.Builder fill(UiRequest.Builder builder);
    }

    private static UiResponse call(String method, String path, Fill fill) throws Exception {
        return router.dispatch(fill.fill(router.find(method, path).orElseThrow()).build());
    }

    private static String toast(UiResponse response) {
        return assertInstanceOf(UiResponse.Patch.class, response).patch().getToasts().get(0).getMessage();
    }
}
