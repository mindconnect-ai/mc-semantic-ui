package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Components on a page: their own state, ids, form values, dialogs, nesting and lists — in both state locations. */
class SuiComponentTest {

    // ── components under test ──────────────────────────────────────────────

    /** A count with a note form; tells the parent when it changed, offers removal when the parent wants it. */
    public static class Tally extends SuiComponent<Tally.State> {
        public static class State {
            int count;
            String note = "";
        }

        private final String label;
        private Runnable changed = () -> { };
        private Runnable removed;

        Tally(String label) {
            this.label = label;
        }

        Tally onChanged(Runnable listener) {
            this.changed = listener;
            return this;
        }

        Tally onRemoved(Runnable listener) {
            this.removed = listener;
            return this;
        }

        @Override
        protected UiNode render(State s) {
            UiStack root = UiStack.of(id("root"))
                    .child(UiText.of(id("count"), label + " " + s.count))
                    .child(on(UiAction.primary(id("inc"), "+1")).click(e -> {
                        s.count++;
                        changed.run();
                    }))
                    .child(UiForm.of(id("form"), null)
                            .field(UiField.text(id("note"), "Note", s.note).asEditable())
                            .action(on(UiAction.primary(id("save"), "Save")).click(e -> s.note = e.value("note", ""))));
            if (removed != null) root.child(on(UiAction.danger(id("remove"), "Remove")).click(e -> removed.run()));
            return root;
        }
    }

    /** Two tallies in one component. */
    public static class Pair extends SuiComponent<Pair.State> {
        public static class State {
            Tally.State left = new Tally.State();
            Tally.State right = new Tally.State();
        }

        @Override
        protected UiNode render(State s) {
            return UiStack.of(id("root"))
                    .child(child("left", s.left, new Tally("L")))
                    .child(child("right", s.right, new Tally("R")));
        }
    }

    /** A button and the dialog it opens. */
    public static class Details extends SuiComponent<Details.State> {
        public static class State {
            boolean open;
        }

        @Override
        protected UiNode render(State s) {
            if (s.open) {
                UiDialog d = UiDialog.of("Details", null,
                        on(UiAction.secondary(id("hide"), "Close")).click(e -> s.open = false));
                d.setId(id("dialog"));
                dialog(d);
            }
            return on(UiAction.secondary(id("show"), "Details")).click(e -> s.open = true);
        }
    }

    @SuiRoute("/components")
    public static class ComponentsView extends SuiView<ComponentsView.State> {
        public static class State {
            int changes;
            Tally.State a = new Tally.State();
            Tally.State b = new Tally.State();
            Pair.State pair = new Pair.State();
            Details.State details = new Details.State();
            Map<String, Tally.State> lines = new LinkedHashMap<>();
            int nextLine = 1;
        }

        @Override
        protected State initialState(RouteParams params) {
            State s = new State();
            s.lines.put("1", new Tally.State());
            s.lines.put("2", new Tally.State());
            s.nextLine = 3;
            return s;
        }

        @Override
        protected UiNode render(State s) {
            UiStack lines = UiStack.of("lines");
            s.lines.forEach((key, line) -> lines.child(child("line-" + key, line,
                    new Tally("Line " + key).onRemoved(() -> s.lines.remove(key)))));
            return UiStack.of("page")
                    .child(UiText.of("changes", "Changes " + s.changes))
                    .child(child("a", s.a, new Tally("A").onChanged(() -> s.changes++)))
                    .child(child("b", s.b, new Tally("B")))
                    .child(child("pair", s.pair, new Pair()))
                    .child(child("details", s.details, new Details()))
                    .child(on(UiAction.secondary("add-line", "Add line"))
                            .click(e -> s.lines.put(String.valueOf(s.nextLine++), new Tally.State())))
                    .child(lines);
        }
    }

    /** A view whose render is the test's: for what must fail. */
    @SuiRoute("/probe")
    public static class ProbeView extends SuiView<Tally.State> {
        private final BiFunction<ProbeView, Tally.State, UiNode> render;

        ProbeView(BiFunction<ProbeView, Tally.State, UiNode> render) {
            this.render = render;
        }

        @Override
        protected Tally.State initialState(RouteParams params) {
            return new Tally.State();
        }

        @Override
        protected UiNode render(Tally.State s) {
            return render.apply(this, s);
        }
    }

    // ── fixture ────────────────────────────────────────────────────────────

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private SuiViewEngine engine(StateLocation location) {
        var engine = new SuiViewEngine(mapper, new InMemoryViewStateStore(), SuiViewEngineTest.settings(location));
        engine.register(ComponentsView::new);
        return engine;
    }

    private Tab opened(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/components");
        return tab;
    }

    private static List<UiPatch.Operation> ops(SuiViewEngine.Response r) {
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private static SuiViewEngine.Response save(Tab tab, String node, Map<String, Object> payload) {
        return tab.event(node, "click", null, payload, SuiViewEngine.ToastDelivery.INLINE);
    }

    private static void collectIds(JsonNode node, List<String> ids) {
        if (node.isObject()) {
            if (node.has("type") && node.path("id").isTextual()) ids.add(node.get("id").asText());
            node.forEach(child -> collectIds(child, ids));
        } else if (node.isArray()) {
            node.forEach(child -> collectIds(child, ids));
        }
    }

    // ── both modes ─────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentsListenerChangesItsOwnState_thePatchNamesItsNamespacedId(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("b.inc"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.MERGE);
            assertThat(op.getTargetId()).isEqualTo("b.count");
            assertThat(op.getAttributes()).containsEntry("text", "B 1");
        });
        assertThat(ops(tab.click("b.inc")).get(0).getAttributes()).containsEntry("text", "B 2");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void twoInstancesOnOnePageHaveTheirOwnStateIdsAndFormValues(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        List<String> ids = new ArrayList<>();
        collectIds(mapper.valueToTree(tab.open("/components").page()), ids);
        assertThat(ids).doesNotHaveDuplicates().contains("a.note", "b.note", "a.save", "b.save", "a.form", "b.form");

        // Each form sends its own fields; the handler reads them by the local name.
        assertThat(ops(save(tab, "a.save", Map.of("a.note", "for a")))).singleElement().satisfies(op -> {
            assertThat(op.getTargetId()).isEqualTo("a.note");
            assertThat(op.getAttributes()).containsEntry("value", "for a");
        });
        // Even with the other instance's field in the payload, b reads its own.
        assertThat(ops(save(tab, "b.save", Map.of("b.note", "for b", "a.note", "not for b")))).singleElement()
                .satisfies(op -> {
                    assertThat(op.getTargetId()).isEqualTo("b.note");
                    assertThat(op.getAttributes()).containsEntry("value", "for b");
                });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentInsideAComponentIsNamespacedTwice(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("pair.left.inc"))).singleElement().satisfies(op -> {
            assertThat(op.getTargetId()).isEqualTo("pair.left.count");
            assertThat(op.getAttributes()).containsEntry("text", "L 1");
        });
        assertThat(ops(save(tab, "pair.right.save", Map.of("pair.right.note", "deep")))).singleElement()
                .satisfies(op -> assertThat(op.getTargetId()).isEqualTo("pair.right.note"));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aCallbackChangesTheParentInTheSameEvent_onePatchShowsBoth(StateLocation location) {
        var tab = opened(location);
        List<UiPatch.Operation> ops = ops(tab.click("a.inc"));
        assertThat(ops).extracting(UiPatch.Operation::getTargetId).containsExactlyInAnyOrder("changes", "a.count");
        assertThat(ops).filteredOn(op -> op.getTargetId().equals("changes")).singleElement()
                .satisfies(op -> assertThat(op.getAttributes()).containsEntry("text", "Changes 1"));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogDeclaredByAComponentOpensAndCloses(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("details.show"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getTargetId()).isEqualTo(TreeDiff.DIALOG_HOST_ID);
            assertThat(op.getNode().getId()).isEqualTo("details.dialog");
        });
        assertThat(ops(tab.click("details.hide"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("details.dialog");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aListOfComponentsKeyedByData_addRemoveAndAnEventOnOne(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("add-line"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getTargetId()).isEqualTo("lines");
            assertThat(op.getNode().getId()).isEqualTo("line-3.root");
        });
        assertThat(ops(tab.click("line-2.remove"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("line-2.root");
        });
        assertThat(ops(tab.click("line-3.inc"))).singleElement().satisfies(op -> {
            assertThat(op.getTargetId()).isEqualTo("line-3.count");
            assertThat(op.getAttributes()).containsEntry("text", "Line 3 1");
        });
        // The removed line left no listener behind.
        assertThatThrownBy(() -> tab.click("line-2.inc")).isInstanceOf(StatefulException.UnboundEvent.class);
    }

    // ── mistakes ───────────────────────────────────────────────────────────

    private static SuiViewEngine.PageResponse openProbe(BiFunction<ProbeView, Tally.State, UiNode> render) {
        var engine = new SuiViewEngine(new ObjectMapper(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(StateLocation.SERVER));
        engine.register(() -> new ProbeView(render));
        return engine.open("/probe", RouteParams.empty(), "alice", null);
    }

    @Test
    void idAndOnOutsideRenderAreRefused() {
        var loose = new Tally("loose");
        assertThatThrownBy(() -> loose.id("x"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("pass it to child(...)");
        assertThatThrownBy(() -> loose.on(UiAction.primary("x", "x")).click(e -> { }))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("pass it to child(...)");

        var rendered = new ArrayList<Tally>();
        openProbe((view, s) -> {
            var tally = new Tally("t");
            rendered.add(tally);
            return view.child("t", s, tally);
        });
        assertThatThrownBy(() -> rendered.get(0).id("x"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("only allowed while Tally \"t\".render() runs");
    }

    @Test
    void twoChildrenWithOneNameAreRefused() {
        assertThatThrownBy(() -> openProbe((view, s) -> UiStack.of("root")
                .child(view.child("t", s, new Tally("1")))
                .child(view.child("t", new Tally.State(), new Tally("2")))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("two children named \"t\"");
    }

    @Test
    void aChildNameThatWouldBreakTheIdIsRefused() {
        for (String name : List.of("a.b", "a b", "a/b", "")) {
            assertThatThrownBy(() -> openProbe((view, s) -> view.child(name, s, new Tally("t"))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("letters, digits");
        }
    }

    @Test
    void aChildWithoutStateIsRefused() {
        assertThatThrownBy(() -> openProbe((view, s) -> view.child("t", null, new Tally("t"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("child \"t\" got no state");
    }

    @Test
    void aComponentRenderedTwiceIsRefused() {
        assertThatThrownBy(() -> openProbe((view, s) -> {
            var tally = new Tally("t");
            return UiStack.of("root").child(view.child("one", s, tally)).child(view.child("two", new Tally.State(), tally));
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("make a new one per child");
    }

    @Test
    void aComponentBindingAnIdNotItsOwnIsRefused() {
        class Careless extends SuiComponent<Tally.State> {
            @Override
            protected UiNode render(Tally.State s) {
                return on(UiAction.primary("save", "Save")).click(e -> { });
            }
        }
        assertThatThrownBy(() -> openProbe((view, s) -> view.child("c", s, new Careless())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("spell it id(\"save\")");
    }
}
