package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two-way binding through the engine in both state locations: the bean kept
 * in the view's JSON state, checks as a field is left, and a row edit written
 * into the row's bean.
 */
class FormBindingBeanViewTest {

    /** A plain mutable bean: Jackson keeps it in the state by its getters and setters. */
    public static class Customer {
        private String id;
        private String name;
        private Integer age;
        private String email;

        public Customer() {
        }

        Customer(String id, String name, Integer age, String email) {
            this.id = id;
            this.name = name;
            this.age = age;
            this.email = email;
        }

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getAge() { return age; }
        public void setAge(Integer age) { this.age = age; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }

        String describe() {
            return name + "/" + age + "/" + email;
        }
    }

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::getName, Customer::setName).required();
    static final FormField<Customer, Integer> AGE = FormField.integer("age", "Age", Customer::getAge, Customer::setAge).min(0);
    static final FormField<Customer, String> EMAIL = FormField.text("email", "Email", Customer::getEmail, Customer::setEmail);
    static final FormBinding<Customer> CUSTOMER_FORM = FormBinding.of(NAME, AGE, EMAIL);
    static final FormBinding<Customer> LIVE_FORM = FormBinding.of(NAME, AGE, EMAIL).validateOnChange();

    static final TableBinding<Customer> CUSTOMER_TABLE = TableBinding.of(Customer::getId,
            TableColumn.of("id", "Id", Customer::getId), TableColumn.editable(NAME), TableColumn.editable(AGE));

    /** A form checked as the user leaves each field, its bean in the component's own model. */
    public static class LiveEditor extends SuiComponent<LiveEditor.Model> {
        public static class Model {
            public Customer customer;
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("heading", "Live: " + model.customer.describe()),
                    form(LIVE_FORM, model.customer));
        }
    }

    @SuiRoute("/customer")
    public static class CustomerView extends SuiView<CustomerView.Model> {
        public static class Model {
            public Customer customer;
            public LiveEditor.Model live = new LiveEditor.Model();
            public TableState table = new TableState();
            /** Read again before every render: the rows are not stored. */
            transient TablePage<Customer> customers;
        }

        private final List<String> saved;
        private final Map<String, Customer> customers;
        private final LiveEditor liveEditor = new LiveEditor();

        CustomerView(List<String> saved, Map<String, Customer> customers) {
            this.saved = saved;
            this.customers = customers;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.customer = new Customer(null, "Ann", 30, "ann@example.com");
            model.live.customer = new Customer(null, "Lee", 20, "lee@example.com");
            return model;
        }

        @Override
        protected void beforeRender(Model model) {
            model.customers = new TablePage<>(List.copyOf(customers.values()), customers.size());
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("heading", "Editing " + model.customer.describe()),
                    form(CUSTOMER_FORM, model.customer)
                            .action(on(UiAction.primary("Save")).click(e -> {
                                if (CUSTOMER_FORM.writeBeanIfValid(e, model.customer)) saved.add(model.customer.describe());
                            }))
                            .action(on(UiAction.secondary("Shout")).click(e ->
                                    model.customer.setName(model.customer.getName().toUpperCase())))
                            .action(on(UiAction.secondary("Next")).click(e ->
                                    model.customer = new Customer(null, "Ned", 50, "ned@example.com"))),
                    liveEditor.of(model.live),
                    table(CUSTOMER_TABLE, model.table, model.customers, null, (row, values) -> {
                        Customer customer = customers.get(row.id());
                        if (CUSTOMER_FORM.writeBeanIfValid(values, row, customer)) saved.add(customer.describe());
                    }));
        }
    }

    private final List<String> saved = new ArrayList<>();
    private final Map<String, Customer> customers = new ConcurrentSkipListMap<>(Map.of(
            "c1", new Customer("c1", "Cy", 41, "cy@example.com"), "c2", new Customer("c2", "Di", 52, "di@example.com")));

    private Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new CustomerView(saved, customers));
        var tab = new Tab(engine, "alice");
        tab.open("/customer");
        return tab;
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, String event, String row, Map<String, Object> payload) {
        var r = tab.event(node, event, row, payload, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private static List<UiPatch.Operation> click(Tab tab, String node, Map<String, Object> payload) {
        return event(tab, node, "click", null, payload);
    }

    private static Map<String, Object> merged(List<UiPatch.Operation> ops, String targetId) {
        return ops.stream().filter(op -> op.getOp() == UiPatch.Op.MERGE && targetId.equals(op.getTargetId()))
                .findFirst().orElseThrow(() -> new AssertionError("no MERGE of " + targetId + " in " + ops))
                .getAttributes();
    }

    private static List<String> targets(List<UiPatch.Operation> ops) {
        return ops.stream().map(UiPatch.Operation::getTargetId).toList();
    }

    // ── the bean in the state ──────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void invalidInputNeverReachesTheBean_aValidSubmitWritesItAndTheFormShowsIt(StateLocation location) {
        var tab = opened(location);

        var invalid = click(tab, "save-action", Map.of("name", "Bee", "age", "-1", "email", "bea@example.com"));
        assertThat(merged(invalid, "age")).containsEntry("validationError", "Must be at least 0.").doesNotContainKey("value");
        assertThat(targets(invalid)).doesNotContain("heading");
        assertThat(saved).isEmpty();

        var valid = click(tab, "save-action", Map.of("name", " Bea ", "age", "31", "email", "bea@example.com"));
        assertThat(saved).containsExactly("Bea/31/bea@example.com");
        assertThat(merged(valid, "heading")).containsEntry("text", "Editing Bea/31/bea@example.com");
        // " Bea " was sent; the field now shows the bean, trimmed.
        assertThat(merged(valid, "name")).containsEntry("value", "Bea");
        assertThat(merged(valid, "age")).containsEntry("validationError", null).doesNotContainKey("value");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aChangeTheHandlerMakesToTheBeanShowsInTheForm(StateLocation location) {
        var tab = opened(location);

        var ops = click(tab, "shout-action", Map.of());
        assertThat(merged(ops, "name")).containsEntry("value", "ANN");
        assertThat(merged(ops, "heading")).containsEntry("text", "Editing ANN/30/ann@example.com");
    }

    @Test
    void theModelWithItsBeanIsPlainJson_theTransientRowsAreNotInIt() throws Exception {
        // As the engine maps a model: by its fields.
        var mapper = new ObjectMapper().setVisibility(com.fasterxml.jackson.annotation.PropertyAccessor.FIELD,
                com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY);
        var view = new CustomerView(saved, customers);
        CustomerView.Model model = view.initialModel(RouteParams.empty());
        view.beforeRender(model);

        JsonNode json = mapper.valueToTree(model);
        assertThat(json.at("/customer/name").asText()).isEqualTo("Ann");
        assertThat(json.has("customers")).isFalse();
        CustomerView.Model back = mapper.treeToValue(json, CustomerView.Model.class);
        assertThat(back.customer.describe()).isEqualTo("Ann/30/ann@example.com");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void inputThatDidNotReachTheBeanSurvivesAReload_withItsMessage(StateLocation location) {
        var tab = opened(location);
        click(tab, "save-action", Map.of("name", "Bee", "age", "abc", "email", "bea@example.com"));

        JsonNode page = new ObjectMapper().valueToTree(tab.reload().page());
        assertThat(findField(page.get("node"), "age").path("value").asText()).isEqualTo("abc");
        assertThat(findField(page.get("node"), "age").path("validationError").asText()).isEqualTo("Enter a whole number.");
        assertThat(findField(page.get("node"), "name").path("value").asText()).isEqualTo("Bee");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void keptInputIsDroppedWhenAListenerChangesTheBean(StateLocation location) {
        var tab = opened(location);
        click(tab, "save-action", Map.of("name", "Bee", "age", "abc", "email", "bea@example.com"));

        var ops = click(tab, "shout-action", Map.of());
        assertThat(merged(ops, "name")).containsEntry("value", "ANN");
        assertThat(merged(ops, "age")).containsEntry("value", "30").containsEntry("validationError", null);

        JsonNode page = new ObjectMapper().valueToTree(tab.reload().page());
        assertThat(findField(page.get("node"), "age").path("value").asText()).isEqualTo("30");
        assertThat(findField(page.get("node"), "age").has("validationError")).isFalse();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void keptInputIsDroppedWhenAListenerPutsAnotherBeanIntoTheModel(StateLocation location) {
        var tab = opened(location);
        click(tab, "save-action", Map.of("name", "Bee", "age", "abc", "email", "bea@example.com"));

        var ops = click(tab, "next-action", Map.of());
        assertThat(merged(ops, "name")).containsEntry("value", "Ned");
        assertThat(merged(ops, "age")).containsEntry("value", "50").containsEntry("validationError", null);

        JsonNode page = new ObjectMapper().valueToTree(tab.reload().page());
        assertThat(findField(page.get("node"), "age").path("value").asText()).isEqualTo("50");
    }

    // ── checked as the user leaves a field ─────────────────────────────────

    @Test
    void aFieldOfAFormCheckedOnChangeSendsOnlyItsOwnValue() {
        var tab = opened(StateLocation.SERVER);
        JsonNode page = new ObjectMapper().valueToTree(tab.engine.open("/customer", RouteParams.empty(), "alice", null).page());
        JsonNode trigger = findField(page.get("node"), "live.name").get("onChange");
        assertThat(trigger.get("url").asText()).endsWith("/live.name/change");
        assertThat(trigger.get("payload").asText()).isEqualTo("live.name");
        // The plain form has no change listeners.
        assertThat(findField(page.get("node"), "name").has("onChange")).isFalse();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void leavingAFieldWritesAValidValueIntoTheBean_andPatchesOnlyThatField(StateLocation location) {
        var tab = opened(location);

        var ops = event(tab, "live.name", "change", null, Map.of("live.name", " Zed "));
        assertThat(targets(ops)).containsExactlyInAnyOrder("live.name", "live.heading");
        assertThat(merged(ops, "live.name")).containsEntry("value", "Zed");
        assertThat(merged(ops, "live.heading")).containsEntry("text", "Live: Zed/20/lee@example.com");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void leavingAFieldWithBadInputShowsItsMessageOnly_andTheBeanKeepsItsValue(StateLocation location) {
        var tab = opened(location);
        event(tab, "live.name", "change", null, Map.of("live.name", "Zed"));

        var bad = event(tab, "live.age", "change", null, Map.of("live.age", "abc"));
        // The other fields are not touched: whatever the user typed there and has not sent stays.
        assertThat(targets(bad)).containsExactly("live.age");
        assertThat(merged(bad, "live.age")).containsEntry("validationError", "Enter a whole number.").doesNotContainKey("value");

        var fixed = event(tab, "live.age", "change", null, Map.of("live.age", "44"));
        assertThat(targets(fixed)).containsExactlyInAnyOrder("live.age", "live.heading");
        assertThat(merged(fixed, "live.age")).containsEntry("validationError", null).doesNotContainKey("value");
        assertThat(merged(fixed, "live.heading")).containsEntry("text", "Live: Zed/44/lee@example.com");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aRequiredFieldLeftEmptyGetsItsMessageAndTheBeanKeepsTheOldValue(StateLocation location) {
        var tab = opened(location);

        var ops = event(tab, "live.name", "change", null, Map.of("live.name", ""));
        assertThat(targets(ops)).containsExactly("live.name");
        assertThat(merged(ops, "live.name")).containsEntry("validationError", "Required.");
    }

    // ── a row written into its bean ────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aSavedRowIsWrittenIntoItsBean(StateLocation location) {
        var tab = opened(location);
        event(tab, "table-edit", "click", "c2", Map.of());

        var invalid = click(tab, "table-save", Map.of("table.name", "Dee", "table.age", "-3"));
        assertThat(targets(invalid)).containsExactly("c2");
        assertThat(customers.get("c2").describe()).isEqualTo("Di/52/di@example.com");

        var ops = click(tab, "table-save", Map.of("table.name", "Dee", "table.age", "53"));
        assertThat(customers.get("c2").describe()).isEqualTo("Dee/53/di@example.com");
        assertThat(saved).containsExactly("Dee/53/di@example.com");
        assertThat(merged(ops, "c2")).containsEntry("cells", null);
    }

    private static JsonNode findField(JsonNode node, String id) {
        if (node == null) return null;
        if (node.isObject() && "field".equals(node.path("type").asText()) && id.equals(node.path("id").asText())) return node;
        for (JsonNode child : node) {
            JsonNode found = findField(child, id);
            if (found != null) return found;
        }
        return null;
    }
}
