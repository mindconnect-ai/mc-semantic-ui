package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiRow;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;

import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Bound tables on a page — paged, loading more, in a component used twice — driven through the engine in both state locations. */
class TableBindingViewTest {

    record Item(String id, String name, int price) { }

    /** 25 items, i01 … i25; price falls as the number rises. */
    static final List<Item> ITEMS = IntStream.rangeClosed(1, 25)
            .mapToObj(i -> new Item(String.format("i%02d", i), "Item " + i, 100 - i)).toList();

    static final TableColumn<Item, String> NAME = TableColumn.of("name", "Name", Item::name).sortable();
    static final TableColumn<Item, Integer> PRICE = TableColumn.of("price", "Price", Item::price).sortable()
            .format(p -> p + " €");
    static final TableBinding<Item> PAGED = TableBinding.of(Item::id, NAME, PRICE).pageSize(10);
    static final TableBinding<Item> GROWING = TableBinding.of(Item::id, NAME).pageSize(10).loadMore();

    /** A source over {@link #ITEMS} that writes down every call. */
    static final class RecordingSource implements TableDataSource<Item> {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final String name;

        RecordingSource(String name) {
            this.name = name;
        }

        @Override
        public TablePage<Item> load(int offset, int limit, TableSort sort) {
            calls.add(name + " " + offset + "+" + limit + (sort == null ? "" : " " + sort.column() + " " + sort.direction()));
            Comparator<Item> order = sort != null && sort.column().equals("price") ? Comparator.comparingInt(Item::price)
                    : Comparator.comparing(Item::id);
            if (sort != null && sort.descending()) order = order.reversed();
            return new TablePage<>(ITEMS.stream().sorted(order).skip(offset).limit(limit).toList(), ITEMS.size());
        }
    }

    /** A component with a table of its own; it loads its rows on its first render and keeps them in its model. */
    public static class ItemList extends SuiComponent<ItemList.Model> {
        public static class Model {
            TableState table = new TableState();
            TablePage<Item> rows;
        }

        private final RecordingSource source;

        ItemList(RecordingSource source) {
            this.source = source;
        }

        @Override
        protected void beforeRender(Model model) {
            if (model.rows == null) model.rows = PAGED.load(model.table, source);
        }

        @Override
        protected UiNode render(Model model) {
            return table(PAGED, model.table, model.rows, () -> model.rows = PAGED.load(model.table, source));
        }
    }

    @SuiRoute("/items")
    public static class ItemsView extends SuiView<ItemsView.Model> {
        public static class Model {
            TableState paged = new TableState();
            TablePage<Item> pagedRows;
            TableState growing = new TableState();
            TablePage<Item> growingRows;
            ItemList.Model first = new ItemList.Model();
            ItemList.Model second = new ItemList.Model();
        }

        final RecordingSource pagedSource = new RecordingSource("paged");
        final RecordingSource growingSource = new RecordingSource("growing");
        final RecordingSource componentSource = new RecordingSource("component");
        final List<String> deleted;
        private final ItemList list = new ItemList(componentSource);

        ItemsView(List<String> deleted) {
            this.deleted = deleted;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.pagedRows = PAGED.load(model.paged, pagedSource);
            model.growingRows = GROWING.load(model.growing, growingSource);
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    table(PAGED, model.paged, model.pagedRows, () -> model.pagedRows = PAGED.load(model.paged, pagedSource))
                            .title("Items (" + model.pagedRows.total() + ")")
                            .rowAction(onRow(UiAction.danger("Delete")).click(e -> deleted.add(e.rowId()))),
                    table(GROWING, model.growing, model.growingRows,
                            () -> model.growingRows = GROWING.load(model.growing, growingSource)),
                    list.of(model.first),
                    list.of(model.second));
        }
    }

    private final List<String> deleted = new ArrayList<>();
    private ItemsView lastView;

    private Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> lastView = new ItemsView(deleted));
        var tab = new Tab(engine, "alice");
        tab.open("/items");
        return tab;
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, String event, Map<String, Object> payload) {
        var r = tab.event(node, event, null, payload, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private static UiTable replacedTable(List<UiPatch.Operation> ops, String id) {
        return ops.stream().filter(op -> op.getOp() == UiPatch.Op.REPLACE && id.equals(op.getTargetId()))
                .map(op -> (UiTable) op.getNode()).findFirst()
                .orElseThrow(() -> new AssertionError("no REPLACE of " + id + " in " + ops));
    }

    private static List<String> rowIds(UiTable table) {
        return table.getRows().stream().map(UiNode::getId).toList();
    }

    private static List<String> targets(List<UiPatch.Operation> ops) {
        return ops.stream().map(UiPatch.Operation::getTargetId).distinct().toList();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theFirstRenderAsksForOnePageAndShowsTotalPaginationAndSortControls(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> lastView = new ItemsView(deleted));
        var page = engine.open("/items", RouteParams.empty(), "alice", null).page();

        assertThat(lastView.pagedSource.calls).containsExactly("paged 0+10");
        assertThat(lastView.growingSource.calls).containsExactly("growing 0+10");
        assertThat(lastView.componentSource.calls).containsExactly("component 0+10", "component 0+10");
        UiTable table = (UiTable) ((UiStack) page.getNode()).getChildren().get(0);
        assertThat(table.getId()).isEqualTo("paged");
        assertThat(table.getTitle()).isEqualTo("Items (25)");
        assertThat(rowIds(table)).hasSize(10).startsWith("i01").endsWith("i10");
        assertThat(table.getRows().get(0).getData()).containsEntry("name", "Item 1").containsEntry("price", "99 €");
        assertThat(table.getColumns()).extracting(c -> c.getId()).containsExactly("paged-col-name", "paged-col-price");
        assertThat(table.getPagination().getPage()).isEqualTo(1);
        assertThat(table.getPagination().getTotal()).isEqualTo(25);
        assertThat(table.getPagination().getPageTrigger().getUrl()).endsWith("/paged/page?page={page}");
        assertThat(table.getSortTrigger().getUrl()).endsWith("/paged/sort?sortColumn={column}&sortDirection={direction}");
        assertThat(table.getSortColumn()).isNull();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void pagingAsksTheSourceForThatPage_sortingGoesBackToTheFirstPageInTheNewOrder(StateLocation location) {
        var tab = opened(location);

        UiTable second = replacedTable(event(tab, "paged", "page", Map.of("page", "2")), "paged");
        // The rows are in the model: only the listener that changes the page asks the source.
        assertThat(lastView.pagedSource.calls).containsExactly("paged 10+10");
        assertThat(rowIds(second)).startsWith("i11").endsWith("i20");
        assertThat(second.getPagination().getPage()).isEqualTo(2);

        UiTable sorted = replacedTable(event(tab, "paged", "sort", Map.of("sortColumn", "price", "sortDirection", "asc")), "paged");
        assertThat(lastView.pagedSource.calls).containsExactly("paged 0+10 price ASC");
        assertThat(sorted.getPagination().getPage()).isEqualTo(1);
        assertThat(sorted.getSortColumn()).isEqualTo("price");
        assertThat(sorted.getSortDirection()).isEqualTo(UiTable.SortDirection.ASC);
        assertThat(rowIds(sorted)).startsWith("i25", "i24");

        // The header now asks for DESC; the client sends what it asks for.
        event(tab, "paged", "page", Map.of("page", "3"));
        assertThat(lastView.pagedSource.calls).containsExactly("paged 20+10 price ASC");
        UiTable descending = replacedTable(event(tab, "paged", "sort", Map.of("sortColumn", "price", "sortDirection", "desc")), "paged");
        assertThat(lastView.pagedSource.calls).containsExactly("paged 0+10 price DESC");
        assertThat(rowIds(descending)).startsWith("i01", "i02");
        assertThat(descending.getPagination().getPage()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aColumnThatIsNotSortableIsNotSortedBy(StateLocation location) {
        var tab = opened(location);
        var ops = event(tab, "paged", "sort", Map.of("sortColumn", "nope", "sortDirection", "desc"));
        assertThat(ops).isEmpty();
        // The listener still reloads — unsorted, as before.
        assertThat(lastView.pagedSource.calls).containsExactly("paged 0+10");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void loadMoreAppendsTheNextRows_andTheButtonGoesWhenEverythingIsLoaded(StateLocation location) {
        var tab = opened(location);

        var more = event(tab, "growing-more", "click", Map.of());
        assertThat(lastView.growingSource.calls).containsExactly("growing 0+20");
        assertThat(more).allSatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getTargetId()).isEqualTo("growing");
        });
        assertThat(more).extracting(op -> op.getNode().getId()).containsExactlyElementsOf(
                IntStream.rangeClosed(11, 20).mapToObj(i -> String.format("i%02d", i)).toList());
        assertThat(more.get(0).getNode()).isInstanceOf(UiRow.class);

        var rest = event(tab, "growing-more", "click", Map.of());
        assertThat(lastView.growingSource.calls).containsExactly("growing 0+30");
        assertThat(rest.stream().filter(op -> op.getOp() == UiPatch.Op.APPEND)).hasSize(5);
        assertThat(rest).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("growing-more");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void twoTablesOnOnePageAndAComponentUsedTwiceKeepTheirOwnPageAndSort(StateLocation location) {
        var tab = opened(location);

        var paged = event(tab, "paged", "page", Map.of("page", "3"));
        assertThat(targets(paged)).containsExactly("paged");

        // A component's table is named after the component's place in the model and its own TableState.
        var first = event(tab, "first.table", "page", Map.of("page", "2"));
        assertThat(targets(first)).containsExactly("first.table");
        assertThat(lastView.componentSource.calls).containsExactly("component 10+10");
        assertThat(rowIds(replacedTable(first, "first.table"))).startsWith("i11");

        var second = event(tab, "second.table", "sort", Map.of("sortColumn", "name", "sortDirection", "desc"));
        assertThat(targets(second)).containsExactly("second.table");
        assertThat(lastView.componentSource.calls).containsExactly("component 0+10 name DESC");
        assertThat(lastView.pagedSource.calls).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void rowActionsAddedToABoundTableGetTheirRowId(StateLocation location) {
        var tab = opened(location);
        event(tab, "paged", "page", Map.of("page", "2"));
        tab.event("delete-action", "click", "i14", Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        assertThat(deleted).containsExactly("i14");
    }

    @Test
    void theStateIsSmallJson() throws Exception {
        var mapper = new ObjectMapper();
        assertThat(mapper.writeValueAsString(new TableState())).isEqualTo("{}");
        TableState state = new TableState().sortedBy("price", UiTable.SortDirection.DESC).page(3);
        String json = mapper.writeValueAsString(state);
        assertThat(json).isEqualTo("{\"page\":3,\"sortColumn\":\"price\",\"sortDirection\":\"DESC\"}");
        TableState read = mapper.readValue(json, TableState.class);
        assertThat(read.page()).isEqualTo(3);
        assertThat(read.sort()).isEqualTo(new TableSort("price", UiTable.SortDirection.DESC));
    }
}
