package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.TableRowEditViewTest.Item;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Subscriptions and the refresh event, through the engine in both state locations. */
class PushViewTest {

    /** A table of shared items that refreshes on "items", with a dialog and a row to edit. */
    @SuiRoute("/stock")
    public static class StockView extends SuiView<StockView.State> {
        public static class State {
            TableState items = new TableState();
            boolean dialogOpen;
            String topic = "items";
        }

        private final Map<String, Item> items;

        StockView(Map<String, Item> items) {
            this.items = items;
        }

        @Override
        protected State initialState(RouteParams params) {
            State s = new State();
            if (params.query("quiet", null) != null) s.topic = null;
            return s;
        }

        @Override
        protected UiNode render(State s) {
            if (s.topic != null) subscribe(s.topic);
            if (s.dialogOpen) {
                UiDialog d = UiDialog.of("Note", null, UiForm.of("note-form", null)
                        .field(UiField.text("note", "Note", "").asEditable()));
                d.setId("note-dialog");
                dialog(d);
            }
            return UiStack.of("page")
                    .child(table("items", TableRowEditViewTest.ITEM_TABLE, s.items,
                            TableRowEditViewTest.sourceOver(items)).onRowSave((rowId, v) -> { }).node())
                    .child(on(UiAction.secondary("open-dialog", "Note")).click(e -> s.dialogOpen = true))
                    .child(on(UiAction.secondary("watch-other", "Other")).click(e -> s.topic = "other"))
                    .child(on(UiAction.secondary("watch-items", "Items")).click(e -> s.topic = "items"));
        }
    }

    private final Map<String, Item> items = TableRowEditViewTest.items();
    private SuiViewEngine engine;

    private Tab tab(StateLocation location) {
        engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new StockView(items));
        return new Tab(engine, "alice");
    }

    private Tab opened(StateLocation location, String query) {
        var tab = tab(location);
        tab.open("/stock", QueryStrings.parse(query));
        return tab;
    }

    private static SuiViewEngine.Response refresh(Tab tab) {
        return tab.event(SuiViewEngine.PAGE_NODE, SuiViewEngine.REFRESH_EVENT, null, Map.of(),
                SuiViewEngine.ToastDelivery.INLINE);
    }

    private static List<String> targets(SuiViewEngine.Response response) {
        return ((SuiViewEngine.PatchResponse) response).patch().getPatches().stream()
                .map(UiPatch.Operation::getTargetId).toList();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPageThatSubscribesNamesItsPushStream(StateLocation location) {
        UiPage page = tab(location).open("/stock").page();

        assertThat(page.getActiveStreams()).singleElement().satisfies(stream -> {
            assertThat(stream.getChannelId()).startsWith(SuiViewEngine.PUSH_CHANNEL_PREFIX);
            assertThat(stream.getResumeUrl()).startsWith(location == StateLocation.SERVER
                    ? "/sui/s/" : "/sui/s/client/push?t=p1.");
            if (location == StateLocation.SERVER) assertThat(stream.getResumeUrl()).endsWith("/push");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPageThatSubscribesToNothingNamesNoStream(StateLocation location) {
        assertThat(tab(location).open("/stock", QueryStrings.parse("quiet=1")).page().getActiveStreams()).isNull();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aRefreshWithNothingChangedIsAnEmptyPatch(StateLocation location) {
        var tab = opened(location, null);

        assertThat(targets(refresh(tab))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aRefreshAfterTheDataChangedShowsIt(StateLocation location) {
        var tab = opened(location, null);
        items.put("i03", new Item("i03", "Renamed", 97, true));

        var response = refresh(tab);
        if (location == StateLocation.SERVER) {
            assertThat(targets(response)).containsExactly("i03");
            assertThat(((SuiViewEngine.PatchResponse) response).patch().getPatches().get(0).getAttributes().toString())
                    .contains("Renamed");
        } else {
            // The client holds only a hash of its page; with the data moved on
            // there is nothing to diff against, so it gets the page.
            assertThat(response).isInstanceOf(SuiViewEngine.PageResponse.class);
            assertThat(((SuiViewEngine.PageResponse) response).page().getNode().toString()).contains("Renamed");
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aRefreshLeavesAnOpenDialogAndARowInEditAlone(StateLocation location) {
        var tab = opened(location, null);
        tab.click("open-dialog");
        tab.event("items-edit", "click", "i02", Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        items.put("i04", new Item("i04", "Changed elsewhere", 96, true));

        var response = refresh(tab);
        if (location == StateLocation.SERVER) {
            // Only the row that changed: nothing about the dialog, the row in edit or its fields.
            assertThat(targets(response)).containsExactly("i04");
        } else {
            assertThat(response).isInstanceOf(SuiViewEngine.PageResponse.class);
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void subscribingForTheFirstTimeAnswersWithThePage_soTheClientOpensTheStream(StateLocation location) {
        var tab = opened(location, "quiet=1");

        var response = tab.click("watch-items");
        assertThat(response).isInstanceOf(SuiViewEngine.PageResponse.class);
        assertThat(((SuiViewEngine.PageResponse) response).page().getActiveStreams()).hasSize(1);

        // Changing to another topic needs no new stream: the open one follows.
        assertThat(tab.click("watch-other")).isInstanceOf(SuiViewEngine.PatchResponse.class);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPushStreamServesTheTopicsTheRenderDeclaresToTheOwnerOnly(StateLocation location) {
        String resumeUrl = tab(location).open("/stock").page().getActiveStreams().get(0).getResumeUrl();

        var page = engine.pushPage(pushRequest(resumeUrl, location), "alice");
        assertThat(page.topics()).containsExactly("items");
        assertThat(page.channelId()).startsWith(SuiViewEngine.PUSH_CHANNEL_PREFIX);
        assertThat(page.refresh().getUrl()).endsWith("/sui-page/refresh");

        String url = resumeUrl;
        assertThatThrownBy(() -> engine.pushPage(pushRequest(url, location), "mallory"))
                .isInstanceOf(StatefulException.UnknownInstance.class);
        if (location == StateLocation.CLIENT) {
            String tampered = url.substring(0, url.length() - 3) + (url.endsWith("AAA") ? "BBB" : "AAA");
            assertThatThrownBy(() -> engine.pushPage(pushRequest(tampered, location), "alice"))
                    .isInstanceOf(StatefulException.UnknownInstance.class);
        }
    }

    /** The GET the client sends to a resume URL, as the router hands it over. */
    private UiRequest pushRequest(String url, StateLocation location) {
        String path = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
        String instance = path.split("/")[3];
        var builder = UiRequest.of(engine.settings().pushRoute()).path("instance", instance);
        if (url.contains("?t=")) builder.query("t", url.substring(url.indexOf("?t=") + 3));
        return builder.build();
    }
}
