package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An external validator on a form and on a table's row: order of the checks, object checks, rendering. */
class FormValidatorTest {

    static class Member {
        String id;
        String name;
        Integer age;

        Member(String id, String name, Integer age) {
            this.id = id;
            this.name = name;
            this.age = age;
        }
    }

    record Pass(String name, Integer age) { }

    /** Names may not be "root"; a name "kid" needs an age under 18; a name "x" is wrong as a whole. */
    static final class RuleBook<T> implements FormValidator<T> {
        final List<String> fieldsAsked = new ArrayList<>();
        private final java.util.function.Function<T, String> name;
        private final java.util.function.Function<T, Integer> age;

        RuleBook(java.util.function.Function<T, String> name, java.util.function.Function<T, Integer> age) {
            this.name = name;
            this.age = age;
        }

        @Override
        public String validateField(FormField<T, ?> field, Object value) {
            fieldsAsked.add(field.name());
            return field.name().equals("name") && "root".equals(value) ? "Reserved." : null;
        }

        @Override
        public Map<String, String> validateObject(T object) {
            Map<String, String> messages = new LinkedHashMap<>();
            if ("kid".equals(name.apply(object)) && age.apply(object) >= 18) messages.put("age", "A kid is under 18.");
            if ("x".equals(name.apply(object))) messages.put("", "Not a member.");
            return messages;
        }

        @Override
        public void customize(FormField<T, ?> field, UiField rendered) {
            if (field.name().equals("age")) rendered.setRequired(true);
        }
    }

    static final FormField<Member, String> NAME = FormField.text("name", "Name", (Member m) -> m.name, (m, v) -> m.name = v).required();
    static final FormField<Member, Integer> AGE = FormField.integer("age", "Age", (Member m) -> m.age, (m, v) -> m.age = v).min(0);

    private static UiEvent submitted(Object... nameValue) {
        Map<String, Object> payload = new LinkedHashMap<>();
        for (int i = 0; i < nameValue.length; i += 2) payload.put((String) nameValue[i], nameValue[i + 1]);
        return new UiEvent("save", "click", null, payload, List.of(), null);
    }

    @Test
    void theValidatorRunsAfterTheFieldsOwnRulesAndOnlyForWhatPassedThem() {
        var rules = new RuleBook<Member>(m -> m.name, m -> m.age);
        var form = FormBinding.of(NAME, AGE).validateWith(rules);
        var state = new FormState();

        assertThat(form.submitInto(submitted("name", "", "age", "abc"), state)).isEmpty();
        assertThat(state.fieldError("name")).isEqualTo("Required.");
        assertThat(state.fieldError("age")).isEqualTo("Enter a whole number.");
        assertThat(rules.fieldsAsked).isEmpty();

        assertThat(form.submitInto(submitted("name", "root", "age", "3"), state)).isEmpty();
        assertThat(state.fieldError("name")).isEqualTo("Reserved.");
        assertThat(state.fieldError("age")).isNull();
        assertThat(rules.fieldsAsked).containsExactly("name", "age");
    }

    @Test
    void anObjectMessageSetsTheBeanBackAndLandsOnItsFieldOrAboveTheForm() {
        var form = FormBinding.of(NAME, AGE).validateWith(new RuleBook<>(m -> m.name, m -> m.age));
        var member = new Member("m1", "Ann", 30);

        var page = new OneForm<>(form);
        assertThat(form.writeBeanIfValid(page.event(Map.of("name", "kid", "age", "20")), member)).isFalse();
        assertThat(member.name).isEqualTo("Ann");
        assertThat(member.age).isEqualTo(30);
        assertThat(page.kept().fieldError("age")).isEqualTo("A kid is under 18.");
        assertThat(page.kept().input("age")).isEqualTo("20");

        assertThat(form.writeBeanIfValid(page.event(Map.of("name", "x", "age", "20")), member)).isFalse();
        assertThat(page.kept().formError()).isEqualTo("Not a member.");
        assertThat(member.name).isEqualTo("Ann");

        assertThat(form.writeBeanIfValid(page.event(Map.of("name", "kid", "age", "9")), member)).isTrue();
        assertThat(member.name).isEqualTo("kid");
        assertThat(page.kept()).isNull();
    }

    @Test
    void aRecordIsCheckedOnceBuilt() {
        var name = FormField.text("name", "Name", Pass::name).required();
        var age = FormField.integer("age", "Age", Pass::age);
        var form = FormBinding.ofRecord(Pass.class, name, age).validateWith(new RuleBook<>(Pass::name, Pass::age));
        var page = new OneForm<>(form);

        assertThat(form.writeRecordIfValid(page.event(Map.of("name", "kid", "age", "40")), null)).isEmpty();
        assertThat(page.kept().fieldError("age")).isEqualTo("A kid is under 18.");
        assertThat(form.writeRecordIfValid(page.event(Map.of("name", "kid", "age", "4")), null)).contains(new Pass("kid", 4));
    }

    @Test
    void theValidatorAdjustsTheRenderedFieldBeforeTheFieldsOwnCustomisation() {
        var hinted = FormField.integer("age", "Age", (Member m) -> m.age).customize(f -> f.setHint("years"));
        var form = FormBinding.of(NAME, hinted).validateWith(new RuleBook<>(m -> m.name, m -> m.age));

        List<UiField> fields = new ArrayList<>();
        form.render(null, null, id -> id, (field, ui) -> fields.add(ui));
        assertThat(fields.get(0).isRequired()).isTrue();
        assertThat(fields.get(1).isRequired()).isTrue();
        assertThat(fields.get(1).getHint()).isEqualTo("years");
    }

    @Test
    void oneValidatorPerBinding() {
        var form = FormBinding.of(NAME).validateWith(new RuleBook<>(m -> m.name, m -> m.age));
        assertThatThrownBy(() -> form.validateWith(new RuleBook<>(m -> m.name, m -> m.age)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TableBinding.of((Member m) -> m.id, TableColumn.of("id", "Id", (Member m) -> m.id))
                .validateWith(new RuleBook<>(m -> m.name, m -> m.age))).isInstanceOf(IllegalStateException.class);
    }

    // ── a table row, through the engine ────────────────────────────────────

    static final FormBinding<Member> MEMBER_FORM = FormBinding.of(NAME, AGE).validateWith(new RuleBook<>(m -> m.name, m -> m.age));
    static final TableBinding<Member> MEMBER_TABLE = TableBinding.of((Member m) -> m.id,
            TableColumn.editable(NAME), TableColumn.editable(AGE)).validateWith(new RuleBook<>(m -> m.name, m -> m.age));

    @SuiRoute("/members")
    public static class MembersView extends SuiView<MembersView.Model> {
        public static class Model {
            TableState table = new TableState();
            transient TablePage<Member> rows;
        }

        private final Map<String, Member> members;

        MembersView(Map<String, Member> members) {
            this.members = members;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected void beforeRender(Model model) {
            model.rows = new TablePage<>(List.copyOf(members.values()), members.size());
        }

        @Override
        protected UiNode render(Model model) {
            return table(MEMBER_TABLE, model.table, model.rows, null,
                    (row, values) -> MEMBER_FORM.writeBeanIfValid(values, row, members.get(row.id())));
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    @SuppressWarnings("unchecked")
    void anEditedRowIsCheckedFieldByFieldAndAsAWholeBean(StateLocation location) {
        Map<String, Member> members = new ConcurrentSkipListMap<>(Map.of("m1", new Member("m1", "Ann", 30)));
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new MembersView(members));
        var tab = new Tab(engine, "alice");
        tab.open("/members");

        var edit = ((SuiViewEngine.PatchResponse) tab.event("table-edit", "click", "m1", Map.of(),
                SuiViewEngine.ToastDelivery.INLINE)).patch().getPatches();
        Map<String, Object> cells = (Map<String, Object>) edit.get(0).getAttributes().get("cells");
        assertThat((Map<String, Object>) cells.get("age")).containsEntry("required", true);

        var reserved = save(tab, "root", "3");
        assertThat(((Map<String, Object>) ((Map<String, Object>) reserved.get(0).getAttributes().get("cells")).get("name")))
                .containsEntry("validationError", "Reserved.");

        var tooOld = save(tab, "kid", "30");
        assertThat(((Map<String, Object>) ((Map<String, Object>) tooOld.get(0).getAttributes().get("cells")).get("age")))
                .containsEntry("validationError", "A kid is under 18.");
        assertThat(members.get("m1").name).isEqualTo("Ann");

        var ok = save(tab, "kid", "8");
        assertThat(ok.get(0).getAttributes()).containsEntry("cells", null);
        assertThat(members.get("m1").name).isEqualTo("kid");
        assertThat(members.get("m1").age).isEqualTo(8);
    }

    private static List<UiPatch.Operation> save(Tab tab, String name, String age) {
        return ((SuiViewEngine.PatchResponse) tab.event("table-save", "click", null,
                Map.of("table.name", name, "table.age", age), SuiViewEngine.ToastDelivery.INLINE)).patch().getPatches();
    }
}
