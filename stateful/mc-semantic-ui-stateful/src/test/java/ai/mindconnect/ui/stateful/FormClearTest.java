package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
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

/** The answer is the difference to the screen as the user left it: a form cleared by the view is cleared in the browser. */
class FormClearTest {

    record Note(String text, Integer stars) { }

    static final FormField<Note, String> TEXT = FormField.text("text", "Text", Note::text).required();
    static final FormField<Note, Integer> STARS = FormField.integer("stars", "Stars", Note::stars);
    static final FormBinding<Note> NOTE_FORM = FormBinding.ofRecord(Note.class, TEXT, STARS);

    @SuiRoute("/notes")
    public static class NotesView extends SuiView<NotesView.Model> {
        public static class Model {
            public Note draft = new Note(null, null);
            public List<String> notes = new ArrayList<>();
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("count", model.notes.size() + " notes"),
                    form(NOTE_FORM, model.draft)
                            .action(on(UiAction.primary("Add")).click(e -> NOTE_FORM.writeRecordIfValid(e, model.draft)
                                    .ifPresent(note -> {
                                        model.notes.add(note.text());
                                        model.draft = new Note(null, null);
                                    })))
                            .action(on(UiAction.secondary("Tick")).click(e -> model.notes.add("tick"))));
        }
    }

    private static Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(NotesView::new);
        var tab = new Tab(engine, "alice");
        tab.open("/notes");
        return tab;
    }

    private static List<UiPatch.Operation> add(Tab tab, Map<String, Object> typed) {
        var r = tab.event("add-action", "click", null, typed, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private static Map<String, Object> mergeOf(List<UiPatch.Operation> ops, String id) {
        return ops.stream().filter(op -> id.equals(op.getTargetId())).findFirst().orElseThrow().getAttributes();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aValidSubmitClearsWhatWasTyped(StateLocation location) {
        var ops = add(opened(location), Map.of("text", "Ann", "stars", "4"));

        assertThat(mergeOf(ops, "text")).containsKey("value");
        assertThat(mergeOf(ops, "text").get("value")).isIn(null, "");
        assertThat(mergeOf(ops, "stars").get("value")).isIn(null, "");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void inputTheHandlerDidNotReadStaysAsTyped(StateLocation location) {
        var r = opened(location).event("tick-action", "click", null, Map.of("text", "half-typed", "stars", "2"),
                SuiViewEngine.ToastDelivery.INLINE);
        var ops = ((SuiViewEngine.PatchResponse) r).patch().getPatches();

        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactly("count");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anInvalidSubmitLeavesTheTypedValuesAlone(StateLocation location) {
        var ops = add(opened(location), Map.of("text", "", "stars", "many"));

        assertThat(mergeOf(ops, "text")).doesNotContainKey("value").containsKey("validationError");
        assertThat(mergeOf(ops, "stars")).doesNotContainKey("value").containsKey("validationError");
    }
}
