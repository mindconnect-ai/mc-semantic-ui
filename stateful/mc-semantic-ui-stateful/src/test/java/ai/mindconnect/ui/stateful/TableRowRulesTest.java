package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A table edited with a form's rules: cross-field rules and the validator apply to a row. */
class TableRowRulesTest {

    record Slot(String id, String label, Integer from, Integer to) { }

    static final FormField<Slot, String> LABEL = FormField.text("label", "Label", Slot::label).required();
    static final FormField<Slot, Integer> FROM = FormField.integer("from", "From", Slot::from).required();
    static final FormField<Slot, Integer> TO = FormField.integer("to", "To", Slot::to).required();
    static final FormBinding<Slot> SLOT_FORM = FormBinding.ofRecord(Slot.class, LABEL, FROM, TO)
            .check(TO, v -> v.get(TO) >= v.get(FROM), "Ends before it starts.")
            .check(v -> v.get(TO) - v.get(FROM) <= 8, "At most eight hours.")
            // Reads the label, which the table does not edit: a row skips it.
            .check(v -> !v.get(LABEL).isBlank() || v.get(FROM) > 0, "never in a row")
            .check(LABEL, v -> !v.get(LABEL).equals("x"), "never in a row either");

    static final TableBinding<Slot> SLOT_TABLE = TableBinding.of(Slot::id, TableColumn.of("label", "Label", Slot::label),
            TableColumn.editable(FROM), TableColumn.editable(TO)).editWith(SLOT_FORM);

    @SuiRoute("/slots")
    public static class SlotsView extends SuiView<SlotsView.Model> {
        public static class Model {
            TableState table = new TableState();
            transient TablePage<Slot> slots;
        }

        private final Map<String, Slot> slots;

        SlotsView(Map<String, Slot> slots) {
            this.slots = slots;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected void beforeRender(Model model) {
            model.slots = new TablePage<>(List.copyOf(slots.values()), slots.size());
        }

        @Override
        protected UiNode render(Model model) {
            return table(SLOT_TABLE, model.table, model.slots, null,
                    (row, values) -> SLOT_FORM.writeRecordIfValid(values, row, slots.get(row.id()))
                            .ifPresent(slot -> slots.put(row.id(), slot)));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cell(List<UiPatch.Operation> ops, String column) {
        return (Map<String, Object>) ((Map<String, Object>) ops.get(0).getAttributes().get("cells")).get(column);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theFormsRulesCheckAnEditedRow(StateLocation location) {
        Map<String, Slot> slots = new ConcurrentSkipListMap<>(Map.of("s1", new Slot("s1", "", 9, 12)));
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new SlotsView(slots));
        var tab = new Tab(engine, "alice");
        tab.open("/slots");
        tab.event("table-edit", "click", "s1", Map.of(), SuiViewEngine.ToastDelivery.INLINE);

        var backwards = save(tab, "10", "9");
        assertThat(cell(backwards, "to")).containsEntry("validationError", "Ends before it starts.");

        var tooLong = save(tab, "8", "18");
        assertThat(cell(tooLong, "from")).containsEntry("validationError", "At most eight hours.");
        assertThat(slots.get("s1")).isEqualTo(new Slot("s1", "", 9, 12));

        var ok = save(tab, "8", "16");
        assertThat(ok.get(0).getAttributes()).containsEntry("cells", null);
        assertThat(slots.get("s1")).isEqualTo(new Slot("s1", "", 8, 16));
    }

    private static List<UiPatch.Operation> save(Tab tab, String from, String to) {
        return ((SuiViewEngine.PatchResponse) tab.event("table-save", "click", null,
                Map.of("table.from", from, "table.to", to), SuiViewEngine.ToastDelivery.INLINE)).patch().getPatches();
    }

    @Test
    void anEditableColumnMustBeAFieldOfTheForm() {
        var stranger = FormField.integer("from", "From", Slot::from);
        assertThatThrownBy(() -> TableBinding.of(Slot::id, TableColumn.editable(stranger)).editWith(SLOT_FORM))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("\"from\" is not a field of the form");
    }

    @Test
    void outsideARowARuleReadingAMissingFieldIsStillABug() {
        var form = FormBinding.of(FROM).check(v -> v.get(TO) > 0, "x");
        assertThatThrownBy(() -> form.submit(new UiEvent("save", "click", null, Map.of("from", "1"), List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("\"to\" is not a field");
    }
}
