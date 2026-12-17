package ai.mindconnect.ui.stateful.validation;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.SuiViewEndpoint;
import ai.mindconnect.ui.stateful.SuiViewSettings;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** A bean in the view's state, bound two-way and checked by its annotations, over HTTP in both state locations. */
class BeanValidationWebTest {

    public static class Supplier {
        @NotBlank
        private String name;
        @Email
        private String email;
        @Min(1)
        @Max(30)
        private Integer leadDays;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public Integer getLeadDays() { return leadDays; }
        public void setLeadDays(Integer leadDays) { this.leadDays = leadDays; }
    }

    static final FormField<Supplier, String> NAME = FormField.text("name", "Name", Supplier::getName, Supplier::setName);
    static final FormField<Supplier, String> EMAIL = FormField.text("email", "Email", Supplier::getEmail, Supplier::setEmail);
    static final FormField<Supplier, Integer> LEAD_DAYS = FormField.integer("leadDays", "Lead time (days)",
            Supplier::getLeadDays, Supplier::setLeadDays);
    static final FormBinding<Supplier> SUPPLIER_FORM = BeanValidation.of(BeanValidationTest.VALIDATOR)
            .bind(Supplier.class, FormBinding.of(NAME, EMAIL, LEAD_DAYS).validateOnChange());

    @SuiRoute("/supplier")
    public static class SupplierView extends SuiView<SupplierView.Model> {
        public static class Model {
            public Supplier supplier = new Supplier();
        }

        private final List<String> saved;

        SupplierView(List<String> saved) {
            this.saved = saved;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.supplier.setName("Acme");
            model.supplier.setLeadDays(5);
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("heading", model.supplier.getName() + " delivers in " + model.supplier.getLeadDays() + " days"),
                    form(SUPPLIER_FORM, model.supplier)
                            .action(on(UiAction.primary("Save")).click(e -> {
                                if (SUPPLIER_FORM.writeBeanIfValid(e, model.supplier)) saved.add(model.supplier.getName());
                            })));
        }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> saved = new CopyOnWriteArrayList<>();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private UiHttpServer server;
    private JsonNode page;
    private String packet;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    private void open(StateLocation location) throws Exception {
        var settings = SuiViewSettings.defaults().withStateLocation(location);
        if (location == StateLocation.CLIENT) {
            settings = settings.withClientStateKey("a key for the tests, 32 bytes at least".getBytes(StandardCharsets.UTF_8));
        }
        server = UiHttpServer.on(new UiRouter().add(new SuiViewEndpoint(settings, new InMemoryViewStateStore(), new ObjectMapper())
                .register(() -> new SupplierView(saved)))).start();
        page = mapper.readTree(send(to("/supplier").header("Accept", "application/json")).body());
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        if (packet != null) request.header(SuiViewEndpoint.STATE_HEADER, packet);
        HttpResponse<String> r = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        r.headers().firstValue(SuiViewEndpoint.STATE_HEADER).ifPresent(next -> packet = next);
        return r;
    }

    private JsonNode post(String url, String jsonBody) throws Exception {
        HttpResponse<String> r = send(to(url).header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody)));
        assertThat(r.statusCode()).isEqualTo(200);
        return mapper.readTree(r.body());
    }

    private static JsonNode find(JsonNode node, String id) {
        if (node.isObject() && id.equals(node.path("id").asText(null))) return node;
        for (JsonNode child : node) {
            JsonNode found = find(child, id);
            if (found != null) return found;
        }
        return null;
    }

    private static JsonNode merged(JsonNode response, String targetId) {
        for (JsonNode op : response.get("patches")) {
            if (op.path("op").asText().equals("MERGE") && op.path("targetId").asText().equals(targetId)) return op.get("attributes");
        }
        throw new AssertionError("no MERGE of " + targetId + " in " + response);
    }

    private static List<String> targets(JsonNode response) {
        return response.get("patches").findValuesAsText("targetId");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void annotationsCheckTheSubmit_aValidOneWritesTheBeanInTheState(StateLocation location) throws Exception {
        open(location);
        assertThat(find(page.get("node"), "name").path("required").asBoolean()).isTrue();
        assertThat(find(page.get("node"), "leadDays").path("max").asText()).isEqualTo("30");
        String save = find(page.get("node"), "save-action").at("/onClick/url").asText();

        JsonNode invalid = post(save, "{\"name\":\" \",\"email\":\"nope\",\"leadDays\":\"40\"}");
        assertThat(merged(invalid, "name").path("validationError").asText()).isEqualTo("must not be blank");
        assertThat(merged(invalid, "email").path("validationError").asText()).isEqualTo("must be a well-formed email address");
        assertThat(merged(invalid, "leadDays").path("validationError").asText()).isEqualTo("must be less than or equal to 30");
        assertThat(targets(invalid)).doesNotContain("heading");
        assertThat(saved).isEmpty();

        JsonNode valid = post(save, "{\"name\":\"Bolt & Co\",\"email\":\"sales@bolt.example\",\"leadDays\":\"12\"}");
        assertThat(saved).containsExactly("Bolt & Co");
        assertThat(merged(valid, "heading").path("text").asText()).isEqualTo("Bolt & Co delivers in 12 days");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void leavingAFieldChecksItsAnnotations_andWritesAValidValueThrough(StateLocation location) throws Exception {
        open(location);
        JsonNode field = find(page.get("node"), "leadDays");
        String change = field.at("/onChange/url").asText();
        assertThat(field.at("/onChange/payload").asText()).isEqualTo("leadDays");

        JsonNode bad = post(change, "{\"leadDays\":\"0\"}");
        assertThat(targets(bad)).containsExactly("leadDays");
        assertThat(merged(bad, "leadDays").path("validationError").asText()).isEqualTo("must be greater than or equal to 1");

        JsonNode good = post(change, "{\"leadDays\":\"3\"}");
        assertThat(targets(good)).containsExactlyInAnyOrder("leadDays", "heading");
        assertThat(merged(good, "heading").path("text").asText()).isEqualTo("Acme delivers in 3 days");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void inputTheBeanRefusedIsCheckedAgainBySave(StateLocation location) throws Exception {
        open(location);
        String change = find(page.get("node"), "leadDays").at("/onChange/url").asText();
        String save = find(page.get("node"), "save-action").at("/onClick/url").asText();
        post(change, "{\"leadDays\":\"x\"}");

        // The bean never saw "x"; the save reads it again and refuses it. The field already shows "x" and
        // its message, as the change left it: nothing to patch.
        JsonNode saveAttempt = post(save, "{\"name\":\"Acme\",\"email\":\"\",\"leadDays\":\"x\"}");
        assertThat(saved).isEmpty();
        assertThat(saveAttempt.get("patches")).isEmpty();
    }
}
