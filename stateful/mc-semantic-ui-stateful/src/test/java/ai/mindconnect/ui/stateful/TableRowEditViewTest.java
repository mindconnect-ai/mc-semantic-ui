package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Editing a row in place, through the engine in both state locations. */
class TableRowEditViewTest {

    record Item(String id, String name, Integer price, Boolean active) { }

    static final FormField<Item, String> NAME = FormField.text("name", "Name", Item::name).required();
    static final FormField<Item, Integer> PRICE = FormField.integer("price", "Price", Item::price).required().min(0);
    static final FormField<Item, Boolean> ACTIVE = FormField.bool("active", "Active", Item::active);

    static final TableBinding<Item> ITEM_TABLE = TableBinding.of(Item::id,
            TableColumn.of("id", "Id", Item::id),
            TableColumn.editable(NAME),
            TableColumn.editable(PRICE).sortable(),
            TableColumn.editable(ACTIVE).format(active -> active ? "yes" : "no")).pageSize(5);

    /** Items i01 … i12; price falls as the number rises. */
    static Map<String, Item> items() {
        var items = new ConcurrentSkipListMap<String, Item>();
        IntStream.rangeClosed(1, 12).forEach(i -> {
            String id = String.format("i%02d", i);
            items.put(id, new Item(id, "Item " + i, 100 - i, true));
        });
        return items;
    }

    static TableDataSource<Item> sourceOver(Map<String, Item> items) {
        return (offset, limit, sort) -> {
            Comparator<Item> order = sort != null && sort.column().equals("price")
                    ? Comparator.comparing(Item::price) : Comparator.comparing(Item::id);
            if (sort != null && sort.descending()) order = order.reversed();
            return new TablePage<>(items.values().stream().sorted(order).skip(offset).limit(limit).toList(),
                    items.size());
        };
    }

    record Saved(String rowId, String name, Integer price, Boolean active) { }

    /** The editable table as a component, saving into the same store; it reads its rows before every render. */
    public static class EditableList extends SuiComponent<EditableList.Model> {
        public static class Model {
            TableState list = new TableState();
            transient TablePage<Item> rows;
        }

        private final Map<String, Item> items;
        private final List<Saved> saved;

        EditableList(Map<String, Item> items, List<Saved> saved) {
            this.items = items;
            this.saved = saved;
        }

        @Override
        protected void beforeRender(Model model) {
            model.rows = ITEM_TABLE.load(model.list, sourceOver(items));
        }

        @Override
        protected UiNode render(Model model) {
            return table(ITEM_TABLE, model.list, model.rows, null, (row, v) -> {
                saved.add(new Saved(row.id(), v.get(NAME), v.get(PRICE), v.get(ACTIVE)));
                items.put(row.id(), new Item(row.id(), v.get(NAME), v.get(PRICE), v.get(ACTIVE)));
            });
        }
    }

    /** Its own table keeps the loaded page in the model; the listeners that change it load again. */
    @SuiRoute("/edit")
    public static class EditView extends SuiView<EditView.Model> {
        public static class Model {
            TableState items = new TableState();
            TablePage<Item> rows;
            EditableList.Model box = new EditableList.Model();
        }

        private final Map<String, Item> items;
        private final List<Saved> saved;
        private final EditableList box;

        /** The component's table has items of its own: row ids are page-wide, two tables must not share them. */
        EditView(Map<String, Item> items, Map<String, Item> boxItems, List<Saved> saved) {
            this.items = items;
            this.saved = saved;
            this.box = new EditableList(boxItems, saved);
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.rows = ITEM_TABLE.load(model.items, sourceOver(items));
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    table(ITEM_TABLE, model.items, model.rows, () -> model.rows = ITEM_TABLE.load(model.items, sourceOver(items)),
                            (row, v) -> {
                                if (v.get(NAME).equals("taken")) {
                                    row.fieldError(NAME, "This name is taken.");
                                    return;
                                }
                                saved.add(new Saved(row.id(), v.get(NAME), v.get(PRICE), v.get(ACTIVE)));
                                items.put(row.id(), new Item(row.id(), v.get(NAME), v.get(PRICE), v.get(ACTIVE)));
                            }),
                    box.of(model.box));
        }
    }

    private final Map<String, Item> items = items();
    private final Map<String, Item> boxItems = new ConcurrentSkipListMap<>(Map.of("b01", new Item("b01", "Box", 1, true)));
    private final List<Saved> saved = new ArrayList<>();

    private Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new EditView(items, boxItems, saved));
        var tab = new Tab(engine, "alice");
        tab.open("/edit");
        return tab;
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, String event, String row, Map<String, Object> payload) {
        var r = tab.event(node, event, row, payload, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private static List<UiPatch.Operation> edit(Tab tab, String table, String row) {
        return event(tab, table + "-edit", "click", row, Map.of());
    }

    private static Map<String, Object> mergedRow(List<UiPatch.Operation> ops, String rowId) {
        return ops.stream().filter(op -> op.getOp() == UiPatch.Op.MERGE && rowId.equals(op.getTargetId()))
                .findFirst().orElseThrow(() -> new AssertionError("no MERGE of " + rowId + " in " + ops)).getAttributes();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cell(Map<String, Object> rowAttributes, String column) {
        return (Map<String, Object>) ((Map<String, Object>) rowAttributes.get("cells")).get(column);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void editTurnsOnlyThatRowsEditableCellsIntoFields(StateLocation location) {
        var tab = opened(location);

        var ops = edit(tab, "items", "i02");
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactly("i02");
        Map<String, Object> row = mergedRow(ops, "i02");
        assertThat(row).containsOnlyKeys("cells");
        assertThat(cell(row, "name")).containsEntry("type", "field").containsEntry("id", "items.name")
                .containsEntry("value", "Item 2").containsEntry("editable", true);
        assertThat(cell(row, "price")).containsEntry("value", "98").containsEntry("fieldType", "NUMBER");
        assertThat(cell(row, "active")).containsEntry("value", true);
        assertThat(cell(row, "id")).isNull();
        assertThat(cell(row, TableBinding.EDIT_COLUMN)).containsEntry("id", "items-editing");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anInvalidSaveShowsTheErrorsInTheCellsAndKeepsTheInput(StateLocation location) {
        var tab = opened(location);
        edit(tab, "items", "i02");

        var ops = event(tab, "items-save", "click", null,
                Map.of("items.name", " ", "items.price", "abc", "items.active", false, "items__selection", "x"));
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactly("i02");
        Map<String, Object> row = mergedRow(ops, "i02");
        assertThat(cell(row, "name")).containsEntry("validationError", "Required.").containsEntry("value", " ");
        assertThat(cell(row, "price")).containsEntry("validationError", "Enter a whole number.").containsEntry("value", "abc");
        assertThat(cell(row, "active")).containsEntry("value", false).doesNotContainKey("validationError");
        assertThat(saved).isEmpty();

        // A message the save handler puts on a field keeps the row in edit mode too.
        var taken = event(tab, "items-save", "click", null, Map.of("items.name", "taken", "items.price", "5", "items.active", true));
        assertThat(cell(mergedRow(taken, "i02"), "name")).containsEntry("validationError", "This name is taken.");
        assertThat(saved).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aValidSaveHandsTheTypedValuesAndRowIdOver_andTheRowLeavesEditMode(StateLocation location) {
        var tab = opened(location);
        edit(tab, "items", "i02");

        var ops = event(tab, "items-save", "click", null, Map.of("items.name", "Renamed", "items.price", "7", "items.active", false));
        assertThat(saved).containsExactly(new Saved("i02", "Renamed", 7, false));
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactly("i02");
        Map<String, Object> row = mergedRow(ops, "i02");
        assertThat(row).containsEntry("cells", null);
        assertThat(row.get("data")).isEqualTo(Map.of("id", "i02", "name", "Renamed", "price", "7", "active", "no"));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void cancelRestoresTheRow(StateLocation location) {
        var tab = opened(location);
        edit(tab, "items", "i02");
        event(tab, "items-save", "click", null, Map.of("items.name", "", "items.price", "1", "items.active", true));

        var ops = event(tab, "items-cancel", "click", null, Map.of());
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactly("i02");
        assertThat(mergedRow(ops, "i02")).containsOnlyKeys("cells").containsEntry("cells", null);
        assertThat(saved).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void editingAnotherRowDropsTheFirstRowsInput(StateLocation location) {
        var tab = opened(location);
        edit(tab, "items", "i02");
        event(tab, "items-save", "click", null, Map.of("items.name", "", "items.price", "1", "items.active", true));

        var ops = edit(tab, "items", "i03");
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactlyInAnyOrder("i02", "i03");
        assertThat(mergedRow(ops, "i02")).containsEntry("cells", null);
        assertThat(cell(mergedRow(ops, "i03"), "name")).containsEntry("value", "Item 3").doesNotContainKey("validationError");

        // Back to the first: its own values, not what was typed before.
        var again = edit(tab, "items", "i02");
        assertThat(cell(mergedRow(again, "i02"), "name")).containsEntry("value", "Item 2");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void editingASortedPagedTable_sortingOrPagingLeavesEditMode(StateLocation location) {
        var tab = opened(location);
        event(tab, "items", "sort", null, Map.of("sortColumn", "price", "sortDirection", "asc"));
        event(tab, "items", "page", null, Map.of("page", "2"));
        // Ascending by price, page 2 of 5 per page: i07 … i03.
        edit(tab, "items", "i05");

        event(tab, "items-save", "click", null, Map.of("items.name", "Cheap", "items.price", "1", "items.active", true));
        assertThat(saved).containsExactly(new Saved("i05", "Cheap", 1, true));

        edit(tab, "items", "i04");
        var sorted = event(tab, "items", "sort", null, Map.of("sortColumn", "price", "sortDirection", "desc"));
        UiTable table = (UiTable) sorted.stream().filter(op -> op.getOp() == UiPatch.Op.REPLACE).findFirst().orElseThrow().getNode();
        assertThat(table.getRows()).allSatisfy(row -> assertThat(row.getCells()).isNull());
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anEditableTableInAComponentReadsItsFieldsByLocalName(StateLocation location) {
        var tab = opened(location);

        var ops = edit(tab, "box.list", "b01");
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactly("b01");
        assertThat(cell(mergedRow(ops, "b01"), "name")).containsEntry("id", "box.list.name");

        event(tab, "box.list-save", "click", null,
                Map.of("box.list.name", "Boxed", "box.list.price", "3", "box.list.active", true));
        assertThat(saved).containsExactly(new Saved("b01", "Boxed", 3, true));
        assertThat(boxItems.get("b01").name()).isEqualTo("Boxed");
    }
}
