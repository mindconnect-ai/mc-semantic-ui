package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiAction;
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

/** Closing a dialog is an event: the view hears it and the state stays what the screen shows. */
class DialogCloseTest {

    @SuiRoute("/dialogs")
    public static class DialogsView extends SuiView<DialogsView.Model> {
        public static class Model {
            public boolean editing = true;
            public boolean notice = true;
            public int closes;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            on(dialog("Edit", model.editing ? UiText.of("editing") : null)).close(e -> {
                model.editing = false;
                model.closes++;
            });
            // No close listener: the user cannot close this one on their own.
            dialog("Notice", model.notice ? UiText.of("read me") : null);
            return UiStack.of(
                    UiText.of("closes", "closed " + model.closes),
                    on(UiAction.secondary("Edit")).click(e -> model.editing = true),
                    on(UiAction.secondary("Dismiss")).click(e -> model.notice = false));
        }
    }

    private static Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(DialogsView::new);
        var tab = new Tab(engine, "alice");
        tab.open("/dialogs");
        return tab;
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, String event) {
        var r = tab.event(node, event, null, Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void everyDeclaredDialogCarriesACloseTrigger(StateLocation location) {
        UiPage page = opened(location).open("/dialogs").page();
        assertThat(page.getDialogs()).extracting(UiDialog::getId).containsExactly("edit-dialog", "notice-dialog");
        assertThat(page.getDialogs()).allSatisfy(d -> {
            assertThat(d.getOnClose().getUrl()).endsWith("/" + d.getId() + "/close");
            assertThat(d.getCloseHref()).isNull();
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void closingADialogReachesTheView_itCanBeOpenedAgain(StateLocation location) {
        var tab = opened(location);

        var closed = event(tab, "edit-dialog", "close");
        assertThat(closed).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("edit-dialog");
        });
        assertThat(closed).anySatisfy(op -> assertThat(op.getAttributes()).containsEntry("text", "closed 1"));

        var reopened = event(tab, "edit-action", "click");
        assertThat(reopened).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getNode().getId()).isEqualTo("edit-dialog");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogWithoutCloseListenerStaysOpenWhenTheUserClosesIt(StateLocation location) {
        var tab = opened(location);

        assertThat(event(tab, "notice-dialog", "close")).isEmpty();
        assertThat(tab.reload().page().getDialogs()).extracting(UiDialog::getId).contains("notice-dialog");
        assertThat(event(tab, "dismiss-action", "click")).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("notice-dialog");
        });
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
            String close = page.at("/dialogs/0/onClose/url").asText();

            HttpResponse<String> posted = http.send(HttpRequest.newBuilder(URI.create(base + close))
                    .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "text/html")
                    .POST(HttpRequest.BodyPublishers.ofString("")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(posted.statusCode()).isEqualTo(303);

            JsonNode reloaded = mapper.readTree(http.send(HttpRequest.newBuilder(URI.create(base
                            + posted.headers().firstValue("Location").orElseThrow())).header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofString()).body());
            // A closed dialog leaves no trace in the tree either.
            assertThat(reloaded.at("/node").findValuesAsText("id")).doesNotContain("edit-dialog", "notice-dialog");
            assertThat(reloaded.get("dialogs").findValuesAsText("id")).doesNotContain("edit-dialog").contains("notice-dialog");
        }
    }
}
