package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Bound forms on a page, driven through the engine in both state locations. */
class FormBindingViewTest {

    record Person(String name, Integer age) { }

    record Note(String text) { }

    static final FormField<Person, String> NAME = FormField.text("name", "Name", Person::name).required();
    static final FormField<Person, Integer> AGE = FormField.integer("age", "Age", Person::age).min(0);
    static final FormBinding<Person> PERSON_FORM = FormBinding.of(NAME, AGE);

    static final FormField<Note, String> TEXT = FormField.text("text", "Note", Note::text).maxLength(5);
    static final FormBinding<Note> NOTE_FORM = FormBinding.of(TEXT);

    /** The person form as a component whose whole state is its form state. */
    public static class PersonEditor extends SuiComponent<FormState> {
        private final List<Person> saved;

        PersonEditor(List<Person> saved) {
            this.saved = saved;
        }

        @Override
        protected UiNode render(FormState s) {
            return form("form", PERSON_FORM, s)
                    .action(on(UiAction.primary(id("save"), "Save")).click(e ->
                            PERSON_FORM.submit(e, s).ifPresent(v -> saved.add(new Person(v.get(NAME), v.get(AGE))))));
        }
    }

    @SuiRoute("/forms")
    public static class FormsView extends SuiView<FormsView.State> {
        public static class State {
            FormState person;
            FormState note;
            FormState first;
            FormState second;
        }

        private final List<Person> people;
        private final List<Note> notes;

        FormsView(List<Person> people, List<Note> notes) {
            this.people = people;
            this.notes = notes;
        }

        @Override
        protected State initialState(RouteParams params) {
            State s = new State();
            s.person = PERSON_FORM.stateOf(new Person("Ann", 30));
            s.note = NOTE_FORM.stateOf(null);
            s.first = PERSON_FORM.stateOf(null);
            s.second = PERSON_FORM.stateOf(null);
            return s;
        }

        @Override
        protected UiNode render(State s) {
            return UiStack.of("page")
                    .child(form("person", PERSON_FORM, s.person)
                            .action(on(UiAction.primary("save-person", "Save")).click(e -> PERSON_FORM.submit(e, s.person)
                                    .ifPresent(v -> people.add(new Person(v.get(NAME), v.get(AGE)))))))
                    .child(form("note", NOTE_FORM, s.note)
                            .action(on(UiAction.primary("save-note", "Save")).click(e -> NOTE_FORM.submit(e, s.note)
                                    .ifPresent(v -> notes.add(new Note(v.get(TEXT)))))))
                    .child(child("first", s.first, new PersonEditor(people)))
                    .child(child("second", s.second, new PersonEditor(people)));
        }
    }

    private final List<Person> people = new ArrayList<>();
    private final List<Note> notes = new ArrayList<>();

    private Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new FormsView(people, notes));
        var tab = new Tab(engine, "alice");
        tab.open("/forms");
        return tab;
    }

    private static List<UiPatch.Operation> submit(Tab tab, String node, Map<String, Object> payload) {
        var r = tab.event(node, "click", null, payload, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    /** The attributes the patch merges into {@code targetId}. */
    private static Map<String, Object> merged(List<UiPatch.Operation> ops, String targetId) {
        return ops.stream().filter(op -> op.getOp() == UiPatch.Op.MERGE && targetId.equals(op.getTargetId()))
                .findFirst().orElseThrow(() -> new AssertionError("no MERGE of " + targetId + " in " + ops))
                .getAttributes();
    }

    private static List<String> targets(List<UiPatch.Operation> ops) {
        return ops.stream().map(UiPatch.Operation::getTargetId).toList();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anInvalidSubmitShowsFieldErrorsAndKeepsTheInput_aValidOneSavesAndClearsThem(StateLocation location) {
        var tab = opened(location);

        var invalid = submit(tab, "save-person", Map.of("name", " ", "age", "abc"));
        assertThat(merged(invalid, "name")).containsEntry("validationError", "Required.").containsEntry("value", " ");
        assertThat(merged(invalid, "age")).containsEntry("validationError", "Enter a whole number.").containsEntry("value", "abc");
        assertThat(people).isEmpty();

        var ruleBroken = submit(tab, "save-person", Map.of("name", "Bea", "age", "-5"));
        assertThat(merged(ruleBroken, "name")).containsEntry("validationError", null);
        assertThat(merged(ruleBroken, "age")).containsEntry("validationError", "Must be at least 0.").containsEntry("value", "-5");

        var valid = submit(tab, "save-person", Map.of("name", "Bea", "age", "31"));
        assertThat(people).containsExactly(new Person("Bea", 31));
        assertThat(merged(valid, "age")).containsEntry("validationError", null).containsEntry("value", "31");
        assertThat(targets(valid)).containsExactly("age");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void twoBoundFormsOnOnePageKeepTheirOwnInputAndErrors(StateLocation location) {
        var tab = opened(location);
        submit(tab, "save-person", Map.of("name", "", "age", "1"));

        var note = submit(tab, "save-note", Map.of("text", "too long"));
        assertThat(targets(note)).containsExactly("text");
        assertThat(merged(note, "text")).containsEntry("validationError", "At most 5 characters.");

        var saved = submit(tab, "save-note", Map.of("text", "short"));
        assertThat(targets(saved)).containsExactly("text");
        assertThat(notes).containsExactly(new Note("short"));

        // The person form still has its error.
        var again = submit(tab, "save-person", Map.of("name", "", "age", "1"));
        assertThat(again).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aBoundFormInAComponentUsedTwiceReadsItsOwnFieldsByLocalName(StateLocation location) {
        var tab = opened(location);

        var first = submit(tab, "first.save", Map.of("first.name", "Cid", "first.age", "-1", "second.name", "x"));
        assertThat(targets(first)).containsExactlyInAnyOrder("first.name", "first.age");
        assertThat(merged(first, "first.age")).containsEntry("validationError", "Must be at least 0.");

        var second = submit(tab, "second.save", Map.of("second.name", "Dee", "second.age", "40"));
        assertThat(people).containsExactly(new Person("Dee", 40));
        assertThat(targets(second)).containsExactlyInAnyOrder("second.name", "second.age");
        assertThat(merged(second, "second.name")).containsEntry("value", "Dee").doesNotContainKey("validationError");
    }
}
