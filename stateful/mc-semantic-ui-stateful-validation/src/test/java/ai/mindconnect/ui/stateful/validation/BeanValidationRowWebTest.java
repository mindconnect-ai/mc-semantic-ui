package ai.mindconnect.ui.stateful.validation;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.SuiViewEndpoint;
import ai.mindconnect.ui.stateful.SuiViewSettings;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.TableBinding;
import ai.mindconnect.ui.stateful.TableColumn;
import ai.mindconnect.ui.stateful.TablePage;
import ai.mindconnect.ui.stateful.TableState;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Bean Validation in an edited table row — per field and class-level —, over HTTP in both state locations. */
class BeanValidationRowWebTest {

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = InOrder.Check.class)
    public @interface InOrder {
        String message() default "Ends before it starts.";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};

        class Check implements ConstraintValidator<InOrder, Shift> {
            @Override
            public boolean isValid(Shift shift, ConstraintValidatorContext context) {
                return shift.getFrom() == null || shift.getTo() == null || shift.getTo() >= shift.getFrom();
            }
        }
    }

    @InOrder
    public static class Shift {
        private String id;
        @NotNull @Min(0) @Max(24)
        private Integer from;
        @NotNull @Min(0) @Max(24)
        private Integer to;

        Shift(String id, Integer from, Integer to) {
            this.id = id;
            this.from = from;
            this.to = to;
        }

        public String getId() { return id; }
        public Integer getFrom() { return from; }
        public void setFrom(Integer from) { this.from = from; }
        public Integer getTo() { return to; }
        public void setTo(Integer to) { this.to = to; }
    }

    static final FormField<Shift, Integer> FROM = FormField.integer("from", "From", Shift::getFrom, Shift::setFrom);
    static final FormField<Shift, Integer> TO = FormField.integer("to", "To", Shift::getTo, Shift::setTo);
    static final FormBinding<Shift> SHIFT_FORM = BeanValidation.of(BeanValidationTest.VALIDATOR)
            .bind(Shift.class, FormBinding.of(FROM, TO));
    static final TableBinding<Shift> SHIFT_TABLE = TableBinding.of(Shift::getId,
            TableColumn.editable(FROM), TableColumn.editable(TO)).editWith(SHIFT_FORM);

    @SuiRoute("/shifts")
    public static class ShiftsView extends SuiView<ShiftsView.Model> {
        public static class Model {
            TableState shifts = new TableState();
            /** Read before every render: a Shift is no bean Jackson could make again. */
            transient TablePage<Shift> rows;
        }

        private final Map<String, Shift> shifts;

        ShiftsView(Map<String, Shift> shifts) {
            this.shifts = shifts;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected void beforeRender(Model model) {
            model.rows = new TablePage<>(List.copyOf(shifts.values()), shifts.size());
        }

        @Override
        protected UiNode render(Model model) {
            return table(SHIFT_TABLE, model.shifts, model.rows, null,
                    (row, values) -> SHIFT_FORM.writeBeanIfValid(values, row, shifts.get(row.id())));
        }
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Shift> shifts = new ConcurrentSkipListMap<>(Map.of("a", new Shift("a", 8, 16)));
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private UiHttpServer server;
    private String packet;

    @AfterEach
    void stop() {
        if (server != null) server.close();
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        if (packet != null) request.header(SuiViewEndpoint.STATE_HEADER, packet);
        HttpResponse<String> r = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        r.headers().firstValue(SuiViewEndpoint.STATE_HEADER).ifPresent(next -> packet = next);
        return r;
    }

    private JsonNode post(String path, String body) throws Exception {
        return mapper.readTree(send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))).body());
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aRowIsCheckedByItsPropertiesAndByTheClassLevelConstraint(StateLocation location) throws Exception {
        var settings = SuiViewSettings.defaults().withStateLocation(location);
        if (location == StateLocation.CLIENT) {
            settings = settings.withClientStateKey("a key for the tests, 32 bytes at least".getBytes(StandardCharsets.UTF_8));
        }
        server = UiHttpServer.on(new UiRouter().add(new SuiViewEndpoint(settings, new InMemoryViewStateStore(), new ObjectMapper())
                .register(() -> new ShiftsView(shifts)))).start();
        JsonNode page = mapper.readTree(send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/shifts"))
                .header("Accept", "application/json")).body());
        String edit = page.findValues("cellTemplate").get(0).at("/onClick/url").asText().replace("{id}", "a");
        JsonNode editing = post(edit, "{}");
        String save = editing.findValues("onClick").stream().map(n -> n.path("url").asText())
                .filter(u -> u.endsWith("/shifts-save/click")).findFirst().orElseThrow();

        JsonNode outOfRange = post(save, "{\"shifts.from\":\"8\",\"shifts.to\":\"25\"}");
        assertThat(outOfRange.findValues("validationError").toString()).contains("must be less than or equal to 24");

        JsonNode backwards = post(save, "{\"shifts.from\":\"18\",\"shifts.to\":\"10\"}");
        assertThat(backwards.findValues("validationError").toString()).contains("Ends before it starts.");
        assertThat(shifts.get("a").getFrom()).isEqualTo(8);

        post(save, "{\"shifts.from\":\"10\",\"shifts.to\":\"18\"}");
        assertThat(shifts.get("a").getFrom()).isEqualTo(10);
        assertThat(shifts.get("a").getTo()).isEqualTo(18);
    }
}
