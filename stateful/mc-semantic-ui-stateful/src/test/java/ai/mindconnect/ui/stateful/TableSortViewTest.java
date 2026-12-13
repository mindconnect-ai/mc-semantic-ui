package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A hand-built table sorted by {@code on(table).sort(...)}, through the engine in both state locations. */
class TableSortViewTest {

    record Fruit(String id, String name, int price) { }

    static final List<Fruit> FRUITS = List.of(new Fruit("a", "Apple", 3), new Fruit("b", "Banana", 1), new Fruit("c", "Cherry", 2));

    @SuiRoute("/fruits")
    public static class FruitsView extends SuiView<FruitsView.State> {
        public static class State {
            String column;
            UiTable.SortDirection direction;
        }

        @Override
        protected State initialState(RouteParams params) {
            return new State();
        }

        @Override
        protected UiNode render(State s) {
            UiTable table = UiTable.of("fruits", "Fruits")
                    .column(UiColumn.of("name", "Name").asSortable())
                    .column(UiColumn.of("price", "Price").asSortable());
            on(table).sort(e -> {
                s.column = e.sortColumn();
                s.direction = e.sortDirection();
            });
            Comparator<Fruit> order = "price".equals(s.column) ? Comparator.comparingInt(Fruit::price)
                    : Comparator.comparing(Fruit::name);
            if (s.direction == UiTable.SortDirection.DESC) order = order.reversed();
            if (s.column != null) table.sortedBy(s.column, s.direction);
            FRUITS.stream().sorted(order).forEach(f -> table.row(Map.of("id", f.id(), "name", f.name(), "price", f.price())));
            return table;
        }
    }

    private static Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(FruitsView::new);
        var tab = new Tab(engine, "alice");
        tab.open("/fruits");
        return tab;
    }

    private static List<UiPatch.Operation> sort(Tab tab, String column, String direction) {
        var r = tab.event("fruits", "sort", null, Map.of("sortColumn", column, "sortDirection", direction),
                SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    /** The table as the patch replaces it: a reorder of the rows is a new row list, so the table is swapped. */
    private static UiTable replacedTable(List<UiPatch.Operation> ops) {
        assertThat(ops).hasSize(1);
        assertThat(ops.get(0).getOp()).isEqualTo(UiPatch.Op.REPLACE);
        assertThat(ops.get(0).getTargetId()).isEqualTo("fruits");
        return (UiTable) ops.get(0).getNode();
    }

    private static List<String> rowIds(UiTable table) {
        return table.getRows().stream().map(UiNode::getId).toList();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theHandlerGetsColumnAndDirection_theTableIsMarkedAndReordered(StateLocation location) {
        var tab = opened(location);

        UiTable ascending = replacedTable(sort(tab, "price", "asc"));
        assertThat(ascending.getSortColumn()).isEqualTo("price");
        assertThat(ascending.getSortDirection()).isEqualTo(UiTable.SortDirection.ASC);
        assertThat(rowIds(ascending)).containsExactly("b", "c", "a");

        // The header of the sorted column now asks for the other direction (core's sortTh/sortControl).
        UiTable descending = replacedTable(sort(tab, "price", "desc"));
        assertThat(descending.getSortDirection()).isEqualTo(UiTable.SortDirection.DESC);
        assertThat(rowIds(descending)).containsExactly("a", "c", "b");
        assertThat(descending.getSortTrigger().getUrl()).endsWith("/fruits/sort?sortColumn={column}&sortDirection={direction}");
    }
}
