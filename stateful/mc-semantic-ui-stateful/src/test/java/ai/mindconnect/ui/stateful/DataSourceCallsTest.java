package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.TableRowEditViewTest.Item;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How often the data source is asked, per event, for the two ways a page can
 * hold its rows — stored in the model and loaded again by the listeners that
 * change them, or transient and read in {@code beforeRender} — in both state
 * locations. Also: what is stored.
 */
class DataSourceCallsTest {

    static final Topic ITEMS = Topic.of("items");

    static final TableBinding<Item> TABLE = TableRowEditViewTest.ITEM_TABLE;

    /** A data source that counts its calls. */
    static final class CountingSource implements TableDataSource<Item> {
        final AtomicInteger calls = new AtomicInteger();
        final TableDataSource<Item> source;

        CountingSource(Map<String, Item> items) {
            this.source = TableRowEditViewTest.sourceOver(items);
        }

        @Override
        public TablePage<Item> load(int offset, int limit, TableSort sort) {
            calls.incrementAndGet();
            return source.load(offset, limit, sort);
        }
    }

    /** Rows in the model: loaded when the model is made, by the listeners that change page or sort, and by refresh. */
    @SuiRoute("/stored")
    public static class StoredRowsView extends SuiView<StoredRowsView.Model> {
        public static class Model {
            int clicks;
            TableState table = new TableState();
            TablePage<Item> rows;
        }

        private final CountingSource source;

        StoredRowsView(CountingSource source) {
            this.source = source;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            load(model);
            return model;
        }

        private void load(Model model) {
            model.rows = TABLE.load(model.table, source);
        }

        @Override
        protected UiNode render(Model model) {
            on(ITEMS, () -> load(model));
            return UiStack.of(
                    UiText.of("clicks", "Clicks " + model.clicks),
                    on(UiAction.secondary("+1")).click(e -> model.clicks++),
                    table(TABLE, model.table, model.rows, () -> load(model), (row, values) -> { }));
        }
    }

    /** Rows in a transient field, read before every render: nothing to load in listeners or refresh. */
    @SuiRoute("/transient")
    public static class TransientRowsView extends SuiView<TransientRowsView.Model> {
        public static class Model {
            int clicks;
            TableState table = new TableState();
            transient TablePage<Item> rows;
        }

        private final CountingSource source;

        TransientRowsView(CountingSource source) {
            this.source = source;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected void beforeRender(Model model) {
            model.rows = TABLE.load(model.table, source);
        }

        @Override
        protected UiNode render(Model model) {
            // Nothing to load here: beforeRender reads the rows for every render.
            on(ITEMS);
            return UiStack.of(
                    UiText.of("clicks", "Clicks " + model.clicks),
                    on(UiAction.secondary("+1")).click(e -> model.clicks++),
                    table(TABLE, model.table, model.rows, null, (row, values) -> { }));
        }
    }

    enum Style { STORED, TRANSIENT }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void storedRowsAreLoadedOnlyByWhatChangesThem(StateLocation location) {
        Map<String, Integer> calls = measure(Style.STORED, location);
        assertThat(calls).containsExactly(
                Map.entry("open", 1), Map.entry("click +1", 0), Map.entry("sort", 1), Map.entry("push", 1));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void transientRowsAreReadBeforeEveryRender_twoPerEvent(StateLocation location) {
        Map<String, Integer> calls = measure(Style.TRANSIENT, location);
        // An event renders twice: once to find its listener (and, for the client, the page it shows),
        // once to answer. Each render reads the rows.
        assertThat(calls).containsExactly(
                Map.entry("open", 1), Map.entry("click +1", 2), Map.entry("sort", 2), Map.entry("push", 2));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void openingAPageWithATopicLoadsOnce_withAndWithoutScript_aReloadOnceMore(StateLocation location) throws Exception {
        var source = new CountingSource(TableRowEditViewTest.items());
        var views = new SuiViewEndpoint(SuiViewWebTest.settings(location), new InMemoryViewStateStore(),
                new ObjectMapper().findAndRegisterModules()).register(() -> new StoredRowsView(source));
        try (var server = UiHttpServer.on(new UiRouter().add(views)).start()) {
            String base = "http://127.0.0.1:" + server.port();
            for (String accept : new String[] {"application/json", "text/html"}) {
                // Without script the open is a redirect to the instance's address, whose first show is no reload.
                var http = HttpClient.newBuilder().cookieHandler(new CookieManager())
                        .followRedirects(HttpClient.Redirect.NORMAL).build();
                int before = source.calls.get();
                HttpResponse<String> opened = get(http, base + "/stored", accept);
                assertThat(opened.statusCode()).isEqualTo(200);
                assertThat(source.calls.get() - before).as("open, " + accept).isEqualTo(1);

                // A reload: the address the browser shows now.
                get(http, opened.uri().toString(), accept);
                assertThat(source.calls.get() - before).as("open and reload, " + accept).isEqualTo(2);
            }
        }
    }

    private static HttpResponse<String> get(HttpClient http, String url, String accept) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Accept", accept).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Integer> measure(Style style, StateLocation location) {
        var store = new InMemoryViewStateStore();
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), store, SuiViewEngineTest.settings(location));
        var source = new CountingSource(TableRowEditViewTest.items());
        engine.register(style == Style.STORED ? () -> new StoredRowsView(source) : () -> new TransientRowsView(source));
        String route = style == Style.STORED ? "/stored" : "/transient";
        var tab = new Tab(engine, "alice");

        Map<String, Integer> calls = new LinkedHashMap<>();
        calls.put("open", count(source, () -> tab.open(route)));
        calls.put("click +1", count(source, () -> tab.click("plus-1-action")));
        calls.put("sort", count(source, () -> tab.event("table", "sort", null,
                Map.of("sortColumn", "price", "sortDirection", "asc"), SuiViewEngine.ToastDelivery.INLINE)));
        calls.put("push", count(source, () -> tab.event(SuiViewEngine.TOPIC_NODE, ITEMS.name(), null,
                Map.of(), SuiViewEngine.ToastDelivery.INLINE)));

        String stored = location == StateLocation.SERVER ? store.load(tab.reference).orElseThrow().getStateJson() : null;
        int size = location == StateLocation.SERVER ? stored.length() : tab.reference.length();
        System.out.printf("data source calls, rows %s, state on the %s: %s; stored state %d %s%n",
                style == Style.STORED ? "stored in the model" : "transient, read in beforeRender",
                location.name().toLowerCase(), calls, size, location == StateLocation.SERVER ? "chars of JSON" : "chars of packet");
        if (stored != null) {
            assertThat(stored).contains("\"clicks\":1");
            if (style == Style.TRANSIENT) assertThat(stored).doesNotContain("\"rows\"").doesNotContain("Item 1");
            else assertThat(stored).contains("\"rows\"");
        }
        return calls;
    }

    private static int count(CountingSource source, Supplier<?> action) {
        int before = source.calls.get();
        action.get();
        return source.calls.get() - before;
    }
}
