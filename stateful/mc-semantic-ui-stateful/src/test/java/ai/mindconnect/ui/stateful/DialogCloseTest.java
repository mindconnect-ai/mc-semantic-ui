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
    public static class DialogsView extends SuiView<DialogsView.State> {
        public static class State {
            public boolean editing = true;
            public boolean notice = true;
            public int closes;
        }

        @Override
        protected State initialState(RouteParams params) {
            return new State();
        }

        @Override
        protected UiNode render(State s) {
            if (s.editing) {
                dialog(on(UiDialog.withId("edit", "Edit", UiText.of("edit-body", "editing"))).close(e -> {
                    s.editing = false;
                    s.closes++;
                }));
            }
            // No close listener: the user cannot close this one on their own.
            if (s.notice) dialog(UiDialog.withId("notice", "Notice", UiText.of("notice-body", "read me")));
            return UiStack.of("page")
                    .child(UiText.of("closes", "closed " + s.closes))
                    .child(on(UiAction.secondary("open", "Edit")).click(e -> s.editing = true))
                    .child(on(UiAction.secondary("dismiss", "Dismiss")).click(e -> s.notice = false));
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
        assertThat(page.getDialogs()).extracting(UiDialog::getId).containsExactly("edit", "notice");
        assertThat(page.getDialogs()).allSatisfy(d -> {
            assertThat(d.getOnClose().getUrl()).endsWith("/" + d.getId() + "/close");
            assertThat(d.getCloseHref()).isNull();
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void closingADialogReachesTheView_itCanBeOpenedAgain(StateLocation location) {
        var tab = opened(location);

        var closed = event(tab, "edit", "close");
        assertThat(closed).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("edit");
        });
        assertThat(closed).anySatisfy(op -> assertThat(op.getAttributes()).containsEntry("text", "closed 1"));

        var reopened = event(tab, "open", "click");
        assertThat(reopened).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getNode().getId()).isEqualTo("edit");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogWithoutCloseListenerStaysOpenWhenTheUserClosesIt(StateLocation location) {
        var tab = opened(location);

        assertThat(event(tab, "notice", "close")).isEmpty();
        assertThat(tab.open("/dialogs").page().getDialogs()).extracting(UiDialog::getId).contains("notice");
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
            assertThat(reloaded.get("dialogs").findValuesAsText("id")).doesNotContain("edit").contains("notice");
        }
    }
}
