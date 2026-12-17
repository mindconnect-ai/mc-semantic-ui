package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPage;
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

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Dialogs: declared in render, opened and closed by listeners, kept open with
 * their model by the framework — through the engine in both state locations
 * and without JavaScript.
 */
class DialogCloseTest {

    public static class Customer {
        public String name = "";

        public Customer() {
        }

        Customer(String name) {
            this.name = name;
        }
    }

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", (Customer c) -> c.name,
            (c, v) -> c.name = v).required();
    static final FormBinding<Customer> FORM = FormBinding.of(NAME);

    public static class CustomerEditComponent extends SuiComponent<Customer> {
        final Event<Customer> saved = event();

        @Override
        protected UiNode render(Customer customer) {
            return form(FORM, customer)
                    .action(on(UiAction.primary("Save")).click(e -> {
                        if (FORM.writeBeanIfValid(e, customer)) saved.fire(customer);
                    }))
                    .action(on(UiAction.secondary("Cancel")).click(e -> closeDialog()));
        }
    }

    @SuiRoute("/dialogs")
    public static class DialogsView extends SuiView<DialogsView.Model> {
        public static class Model {
            public int closes;
            public int opens;
            public String saved = "-";
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            var editor = new CustomerEditComponent();
            var other = new CustomerEditComponent();
            on(editor.saved, customer -> {
                model.saved = customer.name;
                closeDialog(editor);
            });
            UiDialog notice = dialog("Notice", UiText.of("read me"));
            return UiStack.of(
                    UiText.of("status", "closed " + model.closes + ", saved " + model.saved),
                    on(UiAction.primary("Edit")).click(e -> openDialog(editor, new Customer("Ada " + ++model.opens))),
                    on(UiAction.secondary("Edit other")).click(e -> openDialog(other, new Customer("Bob"))),
                    on(UiAction.secondary("Notice")).click(e -> openDialog(notice)),
                    on(UiAction.secondary("Stray")).click(e -> openDialog(new CustomerEditComponent(), new Customer())),
                    on(dialog("Edit customer", editor)).close(e -> model.closes++),
                    dialog("other", "Edit customer", other),
                    notice);
        }
    }

    private InMemoryViewStateStore store;

    private Tab opened(StateLocation location) {
        store = new InMemoryViewStateStore();
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), store, SuiViewEngineTest.settings(location));
        engine.register(DialogsView::new);
        var tab = new Tab(engine, "alice");
        tab.open("/dialogs");
        return tab;
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, String event, Map<String, Object> payload) {
        var r = tab.event(node, event, null, payload, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, String event) {
        return event(tab, node, event, Map.of());
    }

    private static List<String> dialogIds(Tab tab) {
        List<UiDialog> dialogs = tab.reload().page().getDialogs();
        return dialogs == null ? List.of() : dialogs.stream().map(UiDialog::getId).toList();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDeclaredDialogShowsNothingUntilAListenerOpensIt(StateLocation location) {
        var tab = opened(location);
        assertThat(tab.reload().page().getDialogs()).isNullOrEmpty();

        assertThat(event(tab, "edit-action", "click")).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getNode().getId()).isEqualTo("customer-edit-dialog");
            assertThat(op.getNode().toString()).contains("Ada 1").contains("customer-edit.save-action");
        });
        assertThat(((UiDialog) tab.reload().page().getDialogs().get(0)).getOnClose().getUrl())
                .endsWith("/customer-edit-dialog/close");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theXClosesItByItself_aCloseListenerHearsIt(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");

        var closed = event(tab, "customer-edit-dialog", "close");
        assertThat(closed).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("customer-edit-dialog");
        });
        assertThat(closed).anySatisfy(op -> assertThat(op.getAttributes()).containsEntry("text", "closed 1, saved -"));
        assertThat(dialogIds(tab)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogWithoutAComponentOpensAndClosesTheSameWay(StateLocation location) {
        var tab = opened(location);
        assertThat(event(tab, "notice-action", "click")).singleElement()
                .satisfies(op -> assertThat(op.getNode().getId()).isEqualTo("notice-dialog"));
        assertThat(event(tab, "notice-dialog", "close")).singleElement()
                .satisfies(op -> assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void closingTwice_orClosingADialogThatIsNotOpen_changesNothing(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");
        event(tab, "customer-edit-dialog", "close");

        assertThat(event(tab, "customer-edit-dialog", "close")).isEmpty();
        assertThat(event(tab, "notice-dialog", "close")).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aValidSaveReachesThePage_whichClosesTheDialog(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");

        var saved = event(tab, "customer-edit.save-action", "click", Map.of("customer-edit.name", "Grace"));
        assertThat(saved).anySatisfy(op -> assertThat(op.getTargetId()).isEqualTo("customer-edit-dialog"));
        assertThat(saved).anySatisfy(op -> assertThat(op.getAttributes()).containsEntry("text", "closed 0, saved Grace"));
        assertThat(dialogIds(tab)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void cancelClosesTheDialogItSitsIn(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");
        event(tab, "edit-other-action", "click");

        assertThat(event(tab, "customer-edit.cancel-action", "click")).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("customer-edit-dialog");
        });
        assertThat(dialogIds(tab)).containsExactly("other-dialog");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aReloadKeepsAnOpenDialog_withItsModelAndWhatWasTyped(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");
        var invalid = event(tab, "customer-edit.save-action", "click", Map.of("customer-edit.name", ""));
        assertThat(invalid.toString()).contains("validationError");

        String page = new ObjectMapper().valueToTree(tab.reload().page()).toString();
        assertThat(page).contains("customer-edit-dialog").contains("\"validationError\"").contains("\"value\":\"\"");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void twoDialogsShowingOneComponentClass_areTwoByName(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");
        event(tab, "edit-other-action", "click");

        assertThat(dialogIds(tab)).containsExactly("customer-edit-dialog", "other-dialog");
        assertThat(event(tab, "other-dialog", "close")).singleElement()
                .satisfies(op -> assertThat(op.getTargetId()).isEqualTo("other-dialog"));
        assertThat(dialogIds(tab)).containsExactly("customer-edit-dialog");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void openingAnOpenDialogAgainShowsTheNewModel_notWhatWasTypedBefore(StateLocation location) {
        var tab = opened(location);
        event(tab, "edit-action", "click");
        event(tab, "customer-edit.save-action", "click", Map.of("customer-edit.name", ""));

        assertThat(event(tab, "edit-action", "click").toString()).contains("Ada 2").contains("validationError=null");
        assertThat(dialogIds(tab)).containsExactly("customer-edit-dialog");

        // Opened again with an equal model: what was typed goes too.
        event(tab, "edit-other-action", "click");
        event(tab, "other.save-action", "click", Map.of("other.name", ""));
        assertThat(event(tab, "edit-other-action", "click").toString()).contains("Bob").contains("validationError=null");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void openingADialogTheRenderDidNotDeclareFailsAtOnce(StateLocation location) {
        var tab = opened(location);

        assertThatThrownBy(() -> tab.click("stray-action"))
                .isInstanceOf(StatefulException.HandlerFailed.class)
                .cause().hasMessageContaining("not declared");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theOpenDialogAndItsModelAreStoredNextToTheModel(StateLocation location) {
        var tab = opened(location);
        int closed = stored(tab, location).length();
        event(tab, "edit-action", "click");
        String open = stored(tab, location);

        System.out.printf("state on the %s: %d with no dialog open, %d with the edit dialog open%n",
                location.name().toLowerCase(), closed, open.length());
        assertThat(open.length()).isGreaterThan(closed);
        if (location == StateLocation.SERVER) {
            assertThat(open).contains("\"dialogs\":{\"customer-edit\":{\"name\":\"Ada 1\"}}");
            assertThat(open).doesNotContain("\"model\":{\"closes\":0,\"opens\":1,\"saved\":\"-\",");
        }
    }

    private String stored(Tab tab, StateLocation location) {
        return location == StateLocation.SERVER ? store.load(tab.reference).orElseThrow().getStateJson() : tab.reference;
    }

    @Test
    void withoutJavaScriptTheXPostsTheCloseAndTheReloadedPageHasNoDialog() throws Exception {
        var mapper = new ObjectMapper();
        var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        try (var server = UiHttpServer.on(new UiRouter().add(new SuiViewEndpoint(SuiViewWebTest.settings(StateLocation.SERVER),
                new InMemoryViewStateStore(), mapper).register(DialogsView::new))).start()) {
            String base = "http://127.0.0.1:" + server.port();
            JsonNode page = mapper.readTree(http.send(HttpRequest.newBuilder(URI.create(base + "/dialogs"))
                    .header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofString()).body());
            String open = page.findValues("onClick").stream().map(t -> t.get("url").asText())
                    .filter(u -> u.endsWith("/edit-action/click")).findFirst().orElseThrow();

            HttpResponse<String> opened = formPost(http, base + open);
            assertThat(opened.statusCode()).isEqualTo(303);
            JsonNode shown = get(http, mapper, base + opened.headers().firstValue("Location").orElseThrow());
            assertThat(shown.at("/dialogs/0/id").asText()).isEqualTo("customer-edit-dialog");
            assertThat(shown.get("dialogs")).hasSize(1);

            HttpResponse<String> closed = formPost(http, base + shown.at("/dialogs/0/onClose/url").asText());
            assertThat(closed.statusCode()).isEqualTo(303);
            JsonNode reloaded = get(http, mapper, base + closed.headers().firstValue("Location").orElseThrow());
            assertThat(reloaded.path("dialogs").findValuesAsText("id")).isEmpty();
            assertThat(reloaded.at("/node").findValuesAsText("id")).doesNotContain("customer-edit-dialog", "notice-dialog");
        }
    }

    private static HttpResponse<String> formPost(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "text/html")
                .POST(HttpRequest.BodyPublishers.ofString("")).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode get(HttpClient http, ObjectMapper mapper, String url) throws Exception {
        return mapper.readTree(http.send(HttpRequest.newBuilder(URI.create(url)).header("Accept", "application/json").build(),
                HttpResponse.BodyHandlers.ofString()).body());
    }
}
