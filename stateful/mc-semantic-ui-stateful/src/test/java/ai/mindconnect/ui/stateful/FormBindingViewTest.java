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
    static final FormBinding<Person> PERSON_FORM = FormBinding.ofRecord(Person.class, NAME, AGE);

    static final FormField<Note, String> TEXT = FormField.text("text", "Note", Note::text).maxLength(5);
    static final FormBinding<Note> NOTE_FORM = FormBinding.ofRecord(Note.class, TEXT);

    /** The person form as a component, used twice; its model holds the person it edits. */
    public static class PersonEditor extends SuiComponent<PersonEditor.Model> {
        public static class Model {
            Person person = new Person(null, null);
        }

        private final List<Person> saved;

        PersonEditor(List<Person> saved) {
            this.saved = saved;
        }

        @Override
        protected UiNode render(Model model) {
            return form(PERSON_FORM, model.person)
                    .action(on(UiAction.primary("Save")).click(e -> PERSON_FORM.writeRecordIfValid(e, model.person)
                            .ifPresent(person -> {
                                model.person = person;
                                saved.add(person);
                            })));
        }
    }

    @SuiRoute("/forms")
    public static class FormsView extends SuiView<FormsView.Model> {
        public static class Model {
            Person person = new Person("Ann", 30);
            Note note = new Note(null);
            PersonEditor.Model first = new PersonEditor.Model();
            PersonEditor.Model second = new PersonEditor.Model();
        }

        private final List<Person> people;
        private final List<Note> notes;
        private final PersonEditor editor;

        FormsView(List<Person> people, List<Note> notes) {
            this.people = people;
            this.notes = notes;
            this.editor = new PersonEditor(people);
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    form(PERSON_FORM, model.person)
                            .action(on(UiAction.primary("Save person")).click(e -> PERSON_FORM.writeRecordIfValid(e, model.person)
                                    .ifPresent(person -> {
                                        model.person = person;
                                        people.add(person);
                                    }))),
                    form(NOTE_FORM, model.note)
                            .action(on(UiAction.primary("Save note")).click(e -> NOTE_FORM.writeRecordIfValid(e, model.note)
                                    .ifPresent(note -> {
                                        model.note = note;
                                        notes.add(note);
                                    }))),
                    editor.of(model.first),
                    editor.of(model.second));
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

        var invalid = submit(tab, "save-person-action", Map.of("name", " ", "age", "abc"));
        assertThat(merged(invalid, "name")).containsEntry("validationError", "Required.").doesNotContainKey("value");
        assertThat(merged(invalid, "age")).containsEntry("validationError", "Enter a whole number.").doesNotContainKey("value");
        assertThat(people).isEmpty();

        var ruleBroken = submit(tab, "save-person-action", Map.of("name", "Bea", "age", "-5"));
        assertThat(merged(ruleBroken, "name")).containsEntry("validationError", null);
        assertThat(merged(ruleBroken, "age")).containsEntry("validationError", "Must be at least 0.").doesNotContainKey("value");

        var valid = submit(tab, "save-person-action", Map.of("name", "Bea", "age", "31"));
        assertThat(people).containsExactly(new Person("Bea", 31));
        assertThat(merged(valid, "age")).containsEntry("validationError", null).doesNotContainKey("value");
        assertThat(targets(valid)).containsExactly("age");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void twoBoundFormsOnOnePageKeepTheirOwnInputAndErrors(StateLocation location) {
        var tab = opened(location);
        submit(tab, "save-person-action", Map.of("name", "", "age", "1"));

        var note = submit(tab, "save-note-action", Map.of("text", "too long"));
        assertThat(targets(note)).containsExactly("text");
        assertThat(merged(note, "text")).containsEntry("validationError", "At most 5 characters.");

        var saved = submit(tab, "save-note-action", Map.of("text", "short"));
        assertThat(targets(saved)).containsExactly("text");
        assertThat(notes).containsExactly(new Note("short"));

        // The person form still has its error.
        var again = submit(tab, "save-person-action", Map.of("name", "", "age", "1"));
        assertThat(again).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aBoundFormInAComponentUsedTwiceReadsItsOwnFieldsByLocalName(StateLocation location) {
        var tab = opened(location);

        var first = submit(tab, "first.save-action", Map.of("first.name", "Cid", "first.age", "-1", "second.name", "x"));
        assertThat(targets(first)).containsExactly("first.age");
        assertThat(merged(first, "first.age")).containsEntry("validationError", "Must be at least 0.");

        var second = submit(tab, "second.save-action", Map.of("second.name", "Dee", "second.age", "40"));
        assertThat(people).containsExactly(new Person("Dee", 40));
        // The fields show what was typed, as the screen does: nothing to patch.
        assertThat(targets(second)).isEmpty();
    }
}
