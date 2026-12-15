package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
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

/** Topics: who listens, what runs when one is published, and the push stream, through the engine in both state locations. */
class PushViewTest {

    static final Topic ITEMS = Topic.of("items");
    static final Topic PRICES = Topic.of("prices");
    static final Topic NOTES = Topic.of("notes");

    /** A part of the model with a component that listens to {@link #NOTES} while it is mounted. */
    public static class Notes {
        int heard;
    }

    public static class NotesComponent extends SuiComponent<Notes> {
        @Override
        protected UiNode render(Notes notes) {
            on(NOTES, () -> notes.heard++);
            return UiText.of("Notes heard " + notes.heard);
        }
    }

    /**
     * A table of shared items that loads them again on {@link #ITEMS}, counts
     * {@link #PRICES}, has a dialog and a row to edit, and mounts the notes
     * component on demand.
     */
    @SuiRoute("/stock")
    public static class StockView extends SuiView<StockView.Model> {
        public static class Model {
            TableState items = new TableState();
            TablePage<Item> rows;
            int pricesHeard;
            Notes notes;
        }

        private final Map<String, Item> items;

        StockView(Map<String, Item> items) {
            this.items = items;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            load(model);
            return model;
        }

        private void load(Model model) {
            model.rows = TableRowEditViewTest.ITEM_TABLE.load(model.items, TableRowEditViewTest.sourceOver(items));
        }

        @Override
        protected UiNode render(Model model) {
            on(ITEMS, () -> load(model));
            on(PRICES, () -> model.pricesHeard++);
            var notes = new NotesComponent();
            UiDialog note = dialog("Note", UiForm.of("note-form", null).field(UiField.text("note", "Note", "").asEditable()));
            return UiStack.of(
                    table(TableRowEditViewTest.ITEM_TABLE, model.items, model.rows, () -> load(model), (row, v) -> { }),
                    UiText.of("prices", "Prices heard " + model.pricesHeard),
                    on(UiAction.secondary("Note")).click(e -> openDialog(note)),
                    on(UiAction.secondary("Notes")).click(e -> model.notes = model.notes == null ? new Notes() : null),
                    notes.of(model.notes));
        }
    }

    /** A page that listens to nothing itself; only the notes component, once mounted, does. */
    @SuiRoute("/quiet")
    public static class QuietView extends SuiView<QuietView.Model> {
        public static class Model {
            Notes notes;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            var notes = new NotesComponent();
            return UiStack.of(
                    UiText.of("Quiet"),
                    on(UiAction.secondary("Notes")).click(e -> model.notes = model.notes == null ? new Notes() : null),
                    notes.of(model.notes));
        }
    }

    /** Reads the items before every render and only subscribes: {@code on(ITEMS)}, no listener. */
    @SuiRoute("/shelf")
    public static class ShelfView extends SuiView<ShelfView.Model> {
        public static class Model {
            transient String names;
        }

        private final Map<String, Item> items;

        ShelfView(Map<String, Item> items) {
            this.items = items;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected void beforeRender(Model model) {
            model.names = String.join(",", items.values().stream().map(Item::name).sorted().toList());
        }

        @Override
        protected UiNode render(Model model) {
            on(ITEMS);
            return UiStack.of(UiText.of("names", model.names));
        }
    }

    private final Map<String, Item> items = TableRowEditViewTest.items();
    private SuiViewEngine engine;

    private Tab tab(StateLocation location) {
        engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new StockView(items));
        engine.register(QuietView::new);
        engine.register(() -> new ShelfView(items));
        return new Tab(engine, "alice");
    }

    private Tab opened(StateLocation location, String route) {
        var tab = tab(location);
        tab.open(route);
        return tab;
    }

    private static SuiViewEngine.Response fire(Tab tab, Topic topic) {
        return tab.event(SuiViewEngine.TOPIC_NODE, topic.name(), null, Map.of(), SuiViewEngine.ToastDelivery.INLINE);
    }

    private static List<String> targets(SuiViewEngine.Response response) {
        return ((SuiViewEngine.PatchResponse) response).patch().getPatches().stream()
                .map(UiPatch.Operation::getTargetId).toList();
    }

    private static String text(SuiViewEngine.Response response) {
        return ((SuiViewEngine.PatchResponse) response).patch().getPatches().toString();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPageThatListensToATopicNamesItsPushStream(StateLocation location) {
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
    void onTopicWithoutAListenerSubscribes_thePublishRendersAgain(StateLocation location) {
        var tab = tab(location);
        assertThat(tab.open("/shelf").page().getActiveStreams()).hasSize(1);
        items.put("i03", new Item("i03", "Renamed", 97, true));

        var response = fire(tab, ITEMS);
        String shown = response instanceof SuiViewEngine.PatchResponse patch ? patch.patch().getPatches().toString()
                : ((SuiViewEngine.PageResponse) response).page().toString();
        assertThat(shown).contains("Renamed");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aTopicWithNothingChangedIsAnEmptyPatch(StateLocation location) {
        var tab = opened(location, "/stock");

        assertThat(targets(fire(tab, ITEMS))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aTopicAfterTheDataChangedShowsIt(StateLocation location) {
        var tab = opened(location, "/stock");
        items.put("i03", new Item("i03", "Renamed", 97, true));

        // The rows the page showed are in the model, so the old page can be rendered again in both
        // locations: the listener loads the new rows, and only the changed one travels.
        var response = fire(tab, ITEMS);
        assertThat(targets(response)).containsExactly("i03");
        assertThat(text(response)).contains("Renamed");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void onlyTheListenersOfTheTopicThatFiredRun(StateLocation location) {
        var tab = opened(location, "/stock");
        items.put("i03", new Item("i03", "Renamed", 97, true));

        var prices = fire(tab, PRICES);
        assertThat(targets(prices)).containsExactly("prices");
        assertThat(text(prices)).contains("Prices heard 1").doesNotContain("Renamed");

        assertThat(targets(fire(tab, ITEMS))).containsExactly("i03");
        assertThat(targets(fire(tab, ITEMS))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aTopicLeavesAnOpenDialogAndARowInEditAlone(StateLocation location) {
        var tab = opened(location, "/stock");
        tab.click("note-action");
        tab.event("items-edit", "click", "i02", Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        items.put("i04", new Item("i04", "Changed elsewhere", 96, true));

        // Only the row that changed: nothing about the dialog, the row in edit or its fields.
        assertThat(targets(fire(tab, ITEMS))).containsExactly("i04");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentListensWithItsPartOfTheModel_whileItIsMounted(StateLocation location) {
        var tab = opened(location, "/stock");
        assertThat(targets(fire(tab, NOTES))).as("not mounted: nobody listens").isEmpty();

        tab.click("notes-action");
        assertThat(text(fire(tab, NOTES))).contains("Notes heard 1");
        assertThat(text(fire(tab, NOTES))).contains("Notes heard 2");

        tab.click("notes-action");
        assertThat(targets(fire(tab, NOTES))).as("unmounted again").isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPageListensToTheTopicsOfTheComponentsItsRenderMounted(StateLocation location) {
        var tab = tab(location);
        assertThat(tab.open("/quiet").page().getActiveStreams()).as("nothing listens yet").isNull();

        // The first listener answers with the page, so the client opens the stream.
        var response = tab.click("notes-action");
        assertThat(response).isInstanceOf(SuiViewEngine.PageResponse.class);
        String resumeUrl = ((SuiViewEngine.PageResponse) response).page().getActiveStreams().get(0).getResumeUrl();
        assertThat(engine.pushPage(pushRequest(resumeUrl, location), "alice").topics()).containsExactly("notes");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPageShownAgainRunsTheListenersOfItsTopics_itMayHaveMissedAPublish(StateLocation location) {
        var tab = opened(location, "/stock");
        items.put("i03", new Item("i03", "Renamed", 97, true));

        String page = new ObjectMapper().valueToTree(tab.reload().page()).toString();
        assertThat(page).contains("Renamed").contains("Prices heard 1");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aPushStreamServesTheTopicsTheRenderListensTo_toTheOwnerOnly(StateLocation location) {
        String resumeUrl = tab(location).open("/stock").page().getActiveStreams().get(0).getResumeUrl();

        var page = engine.pushPage(pushRequest(resumeUrl, location), "alice");
        assertThat(page.topics()).containsExactly("items", "prices");
        assertThat(page.channelId()).startsWith(SuiViewEngine.PUSH_CHANNEL_PREFIX);
        assertThat(page.triggerOf().apply("prices").getUrl()).endsWith("/sui-topic/prices");

        String url = resumeUrl;
        assertThatThrownBy(() -> engine.pushPage(pushRequest(url, location), "mallory"))
                .isInstanceOf(StatefulException.UnknownInstance.class);
        if (location == StateLocation.CLIENT) {
            String tampered = url.substring(0, url.length() - 3) + (url.endsWith("AAA") ? "BBB" : "AAA");
            assertThatThrownBy(() -> engine.pushPage(pushRequest(tampered, location), "alice"))
                    .isInstanceOf(StatefulException.UnknownInstance.class);
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void publishingBeforeAnyPageIsOpenDoesNothing(StateLocation location) {
        tab(location);
        engine.publish(ITEMS);
        assertThat(engine.pushConnections()).isZero();
    }

    @org.junit.jupiter.api.Test
    void aTopicNameIsWhatAnAddressCarries() {
        assertThat(Topic.of("order:42").name()).isEqualTo("order:42");
        assertThatThrownBy(() -> Topic.of("two words")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Topic.of("a/b")).isInstanceOf(IllegalArgumentException.class);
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
