package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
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
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Components on a page: mounted with a part of the model, found there by
 * identity; their ids, form values, events, dialogs, nesting and lists —
 * in both state locations —, and the mistakes they refuse.
 */
class SuiComponentTest {

    // ── components under test ──────────────────────────────────────────────

    /** A count with a note form; tells its parent each +1, offers removal when made removable. */
    public static class Tally extends SuiComponent<Tally.Model> {
        public static class Model {
            String label = "";
            int count;
            String note = "";

            public Model() {
            }

            Model(String label) {
                this.label = label;
            }
        }

        final Event<Integer> changed = event();
        final Event<Model> removed = event();
        private final boolean removable;

        Tally() {
            this(false);
        }

        Tally(boolean removable) {
            this.removable = removable;
        }

        @Override
        protected UiNode render(Model model) {
            UiStack root = UiStack.of(
                    UiText.of("count", model.label + " " + model.count),
                    on(UiAction.primary("+1")).click(e -> changed.fire(++model.count)),
                    UiForm.of("form", null)
                            .field(UiField.text("note", "Note", model.note).asEditable())
                            .action(on(UiAction.primary("Save")).click(e -> model.note = e.value("note", ""))));
            if (removable) root.child(on(UiAction.danger("Remove")).click(e -> removed.fire(model)));
            return root;
        }
    }

    /** Two tallies in one component, which counts what its own tallies tell it. */
    public static class Pair extends SuiComponent<Pair.Model> {
        public static class Model {
            Tally.Model left = new Tally.Model("L");
            Tally.Model right = new Tally.Model("R");
            int total;
        }

        private final Tally tally = new Tally();

        Pair() {
            on(tally.changed, (model, count) -> model.total++);
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(UiText.of("total", "Total " + model.total), tally.of(model.left), tally.of(model.right));
        }
    }

    /** A button and the dialog it opens. */
    public static class Details extends SuiComponent<Details.Model> {
        public static class Model {
            boolean open;
        }

        @Override
        protected UiNode render(Model model) {
            dialog("Details", model.open
                    ? UiStack.of(UiText.of("More."), on(UiAction.secondary("Close")).click(e -> model.open = false))
                    : null);
            return on(UiAction.secondary("Details")).click(e -> model.open = true);
        }
    }

    @SuiRoute("/components")
    public static class ComponentsView extends SuiView<ComponentsView.Model> {
        public static class Model {
            int changes;
            Tally.Model a = new Tally.Model("A");
            Tally.Model b = new Tally.Model("B");
            Pair.Model pair = new Pair.Model();
            Pair.Model pair2 = new Pair.Model();
            Details.Model details = new Details.Model();
            Map<String, Tally.Model> lines = new LinkedHashMap<>();
            int nextLine = 1;
            Tally.Model editing;
        }

        private final Tally tally = new Tally();
        private final Tally line = new Tally(true);
        private final Pair pair = new Pair();
        private final Details details = new Details();

        ComponentsView() {
            on(tally.changed, (model, count) -> model.changes++);
            on(line.removed, (model, removed) -> model.lines.values().remove(removed));
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.lines.put("1", new Tally.Model("Line 1"));
            model.lines.put("2", new Tally.Model("Line 2"));
            model.nextLine = 3;
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            UiStack lines = UiStack.of("lines");
            model.lines.values().forEach(l -> lines.child(line.of(l)));
            on(dialog("Edit", tally.of(model.editing))).close(e -> model.editing = null);
            return UiStack.of(
                    UiText.of("changes", "Changes " + model.changes),
                    tally.of(model.a),
                    tally.of(model.b),
                    pair.of(model.pair),
                    pair.of(model.pair2),
                    details.of(model.details),
                    on(UiAction.secondary("Edit")).click(e -> model.editing = new Tally.Model("E")),
                    on(UiAction.secondary("Add line")).click(e -> {
                        String key = String.valueOf(model.nextLine++);
                        model.lines.put(key, new Tally.Model("Line " + key));
                    }),
                    lines);
        }
    }

    // ── a view whose render is the test's: paths, ids and mistakes ─────────

    public static class Holder {
        Tally.Model t;
    }

    public static class Probe {
        Tally.Model one = new Tally.Model("one");
        List<Tally.Model> list = new ArrayList<>(List.of(new Tally.Model("l0"), new Tally.Model("l1")));
        Map<String, Tally.Model> map = new LinkedHashMap<>(Map.of("k7", new Tally.Model("k7")));
        Tally.Model editing;
        List<Tally.Model> rows = new ArrayList<>();
        Holder x = new Holder();
        Holder y = new Holder();
        Tabled tabled = new Tabled();
        String text = "hello";
        boolean flag;

        public static class Tabled {
            TableState table = new TableState();
        }
    }

    /** Shows a string: a part of the model that is a value. */
    public static class Label extends SuiComponent<String> {
        @Override
        protected UiNode render(String text) {
            return UiText.of(text);
        }
    }

    /** Shows a whole {@link Probe}. */
    public static class Whole extends SuiComponent<Probe> {
        @Override
        protected UiNode render(Probe probe) {
            return UiText.of(probe.text);
        }
    }

    @SuiRoute("/probe")
    public static class ProbeView extends SuiView<Probe> {
        final Tally tally = new Tally();
        private final Consumer<Probe> init;
        private final BiFunction<ProbeView, Probe, UiNode> render;

        ProbeView(Consumer<Probe> init, BiFunction<ProbeView, Probe, UiNode> render) {
            this.init = init;
            this.render = render;
        }

        @Override
        protected Probe initialModel(RouteParams params) {
            Probe probe = new Probe();
            init.accept(probe);
            return probe;
        }

        @Override
        protected UiNode render(Probe probe) {
            return render.apply(this, probe);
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

    private List<String> idsOf(UiNode node) {
        List<String> ids = new ArrayList<>();
        collectIds(mapper.valueToTree(node), ids);
        return ids;
    }

    private static ProbeView lastProbe;

    private static SuiViewEngine.PageResponse openProbe(BiFunction<ProbeView, Probe, UiNode> render) {
        return openProbe(probe -> { }, render);
    }

    private static SuiViewEngine.PageResponse openProbe(Consumer<Probe> init, BiFunction<ProbeView, Probe, UiNode> render) {
        var engine = new SuiViewEngine(new ObjectMapper(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(StateLocation.SERVER));
        engine.register(() -> lastProbe = new ProbeView(init, render));
        return engine.open("/probe", RouteParams.empty(), "alice", null);
    }

    // ── both locations ─────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentsListenerChangesItsOwnModel_thePatchNamesItsPrefixedId(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("b.plus-1-action"))).extracting(UiPatch.Operation::getTargetId)
                .containsExactlyInAnyOrder("b.count", "changes");
        assertThat(ops(tab.click("b.plus-1-action"))).filteredOn(op -> op.getTargetId().equals("b.count")).singleElement()
                .satisfies(op -> assertThat(op.getAttributes()).containsEntry("text", "B 2"));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void oneComponentObjectMountedTwiceKeepsTwoCountsIdsAndFormValues(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        List<String> ids = idsOf(tab.open("/components").page().getNode());
        assertThat(ids).doesNotHaveDuplicates()
                .contains("a", "b", "a.note", "b.note", "a.save-action", "b.save-action", "a.form", "b.form");

        tab.click("a.plus-1-action");
        tab.click("a.plus-1-action");
        assertThat(ops(tab.click("b.plus-1-action"))).filteredOn(op -> op.getTargetId().equals("b.count")).singleElement()
                .satisfies(op -> assertThat(op.getAttributes()).containsEntry("text", "B 1"));

        // Each form sends its own fields; the listener reads them by the local name. The field shows
        // what its listener read, as the screen does: nothing to patch. Had the value not reached a's
        // model, a.note would be patched back to "".
        assertThat(ops(save(tab, "a.save-action", Map.of("a.note", "for a")))).isEmpty();
        // Even with the other mount's field in the payload, b reads its own.
        assertThat(ops(save(tab, "b.save-action", Map.of("b.note", "for b", "a.note", "not for b")))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aComponentInsideAComponentChainsThePrefixes(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("pair.left.plus-1-action"))).extracting(UiPatch.Operation::getTargetId)
                .containsExactlyInAnyOrder("pair.left.count", "pair.total");
        assertThat(ops(save(tab, "pair.right.save-action", Map.of("pair.right.note", "deep")))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anEventReachesTheParentWithItsModelOfTheFiringMount(StateLocation location) {
        var tab = opened(location);
        // The view hears its own tallies, a and b, …
        assertThat(ops(tab.click("a.plus-1-action"))).filteredOn(op -> op.getTargetId().equals("changes")).singleElement()
                .satisfies(op -> assertThat(op.getAttributes()).containsEntry("text", "Changes 1"));
        // … not the tallies inside a pair: those are the pair's, and each pair counts its own.
        var deep = ops(tab.click("pair2.right.plus-1-action"));
        assertThat(deep).extracting(UiPatch.Operation::getTargetId).containsExactlyInAnyOrder("pair2.right.count", "pair2.total");
        assertThat(deep).filteredOn(op -> op.getTargetId().equals("pair2.total")).singleElement()
                .satisfies(op -> assertThat(op.getAttributes()).containsEntry("text", "Total 1"));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogDeclaredByAComponentOpensAndCloses(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("details.details-action"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getTargetId()).isEqualTo(TreeDiff.DIALOG_HOST_ID);
            assertThat(op.getNode().getId()).isEqualTo("details.details-dialog");
        });
        assertThat(ops(tab.click("details.close-action"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("details.details-dialog");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogOfAMountedComponentIsNamedAfterTheMount_withoutContentThereIsNone(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        var page = tab.open("/components").page();
        assertThat(page.getDialogs()).isNullOrEmpty();
        assertThat(idsOf(page.getNode())).noneMatch(id -> id.contains("dialog"));

        assertThat(ops(tab.click("edit-action"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getNode().getId()).isEqualTo("editing-dialog");
            assertThat(idsOf(op.getNode())).contains("editing", "editing.count", "editing.plus-1-action");
        });
        // The dialog's tally is the view's tally: its event reaches the view.
        assertThat(ops(tab.click("editing.plus-1-action"))).extracting(UiPatch.Operation::getTargetId)
                .containsExactlyInAnyOrder("editing.count", "changes");
        assertThat(ops(tab.event("editing-dialog", "close", null, Map.of(), SuiViewEngine.ToastDelivery.INLINE)))
                .singleElement().satisfies(op -> {
                    assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
                    assertThat(op.getTargetId()).isEqualTo("editing-dialog");
                });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aMapOfComponentsIsKeyedByItsKeys_addRemoveAndAnEventOnOne(StateLocation location) {
        var tab = opened(location);
        assertThat(ops(tab.click("add-line-action"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getTargetId()).isEqualTo("lines");
            // A component's root without an id is named after the mount.
            assertThat(op.getNode().getId()).isEqualTo("lines.3");
        });
        assertThat(ops(tab.click("lines.2.remove-action"))).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("lines.2");
        });
        assertThat(ops(tab.click("lines.3.plus-1-action"))).singleElement().satisfies(op -> {
            assertThat(op.getTargetId()).isEqualTo("lines.3.count");
            assertThat(op.getAttributes()).containsEntry("text", "Line 3 1");
        });
        // The removed line left no listener behind.
        assertThatThrownBy(() -> tab.click("lines.2.plus-1-action")).isInstanceOf(StatefulException.UnboundEvent.class);
    }

    // ── where a part is found ──────────────────────────────────────────────

    @Test
    void aPartIsFoundByFieldListIndexAndMapKey() {
        var page = openProbe((view, p) -> UiStack.of(
                view.tally.of(p.one), view.tally.of(p.list.get(1)), view.tally.of(p.map.get("k7")))).page();
        assertThat(idsOf(page.getNode())).contains("one.count", "list.1.count", "map.k7.count");
    }

    @Test
    void theShortestPathWins_anObjectAlsoInARowOfALoadedPageIsFoundWhereItIsEdited() {
        var page = openProbe(p -> {
            p.editing = new Tally.Model("e");
            p.rows.add(new Tally.Model("r0"));
            p.rows.add(p.editing);
        }, (view, p) -> view.tally.of(p.editing)).page();
        assertThat(page.getNode().getId()).isEqualTo("editing");
    }

    @Test
    void anObjectAtTwoEquallyShortPlacesNeedsAName() {
        assertThatThrownBy(() -> openProbe(p -> p.x.t = p.y.t = new Tally.Model("t"), (view, p) -> view.tally.of(p.x.t)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sits at two places in ProbeView's model, x.t and y.t")
                .hasMessageContaining("of(\"name\", part)");
        var page = openProbe(p -> p.x.t = p.y.t = new Tally.Model("t"), (view, p) -> view.tally.of("shared", p.x.t)).page();
        assertThat(page.getNode().getId()).isEqualTo("shared");
    }

    @Test
    void aValueHasNoPlaceOfItsOwn_theErrorShowsTheNamedForm() {
        var label = new Label();
        assertThatThrownBy(() -> openProbe((view, p) -> label.of(p.text)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("got the value \"hello\"")
                .hasMessageContaining("of(\"name\", part)");
        var named = new Label();
        assertThat(openProbe((view, p) -> named.of("greeting", p.text)).page().getNode().getId()).isEqualTo("greeting");
    }

    @Test
    void anObjectNotInTheModelIsRefused() {
        assertThatThrownBy(() -> openProbe((view, p) -> view.tally.of(new Tally.Model("stray"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("an object that is not in ProbeView's model (Model)")
                .hasMessageContaining("keep it in a field of the model");
    }

    @Test
    void theWholeModelIsNoPart() {
        var whole = new Whole();
        assertThatThrownBy(() -> openProbe((view, p) -> whole.of(p)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("whole model");
    }

    @Test
    void nullRendersNothing() {
        var page = openProbe((view, p) -> UiStack.of(UiText.of("before"), view.tally.of(p.editing), UiText.of("after"))).page();
        assertThat(idsOf(page.getNode())).noneMatch(id -> id.contains("count"));
        assertThat(((UiStack) page.getNode()).getChildren()).hasSize(2);
    }

    // ── automatic ids ──────────────────────────────────────────────────────

    @Test
    void aNodeWithoutAnIdIsNamedAfterItsLabelAndKind_madeUniqueByANumber() {
        var page = openProbe((view, p) -> UiStack.of(
                view.on(UiAction.primary("Save")).click(e -> { }),
                view.on(UiAction.primary("Save")).click(e -> { }),
                view.on(UiAction.secondary("+1")).click(e -> { }),
                view.on(UiAction.secondary("−1")).click(e -> { }),
                view.on(UiAction.secondary("-5")).click(e -> { }),
                view.on(UiAction.secondary("New product")).click(e -> { }))).page();
        assertThat(idsOf(page.getNode())).contains("save-action", "save-action-2", "plus-1-action", "minus-1-action",
                "minus-5-action", "new-product-action");
    }

    record Row(String id, String name) { }

    static final TableBinding<Row> ROWS = TableBinding.of(Row::id, TableColumn.of("name", "Name", Row::name));

    /** A component with a table whose state is not in its model. */
    public static class Listing extends SuiComponent<Tally.Model> {
        @Override
        protected UiNode render(Tally.Model model) {
            return UiStack.of(UiText.of("count", "x"), on(UiAction.primary("Go")).click(e -> { }),
                    table(ROWS, new TableState(), new TablePage<>(List.of(new Row("r1", "One")), 1)));
        }
    }

    @Test
    void aComponentPrefixesWrittenAndMadeIds_itsRootIsTheMount_rowsAndColumnsKeepTheirs() {
        var listing = new Listing();
        // The table's state is not in the model: named explicitly by the error.
        assertThatThrownBy(() -> openProbe((view, p) -> listing.of(p.one)))
                .hasMessageContaining("table(...) got an object that is not in Listing at \"one\"'s model");

        class Good extends SuiComponent<Probe.Tabled> {
            @Override
            protected UiNode render(Probe.Tabled model) {
                return UiStack.of(UiText.of("count", "x"), on(UiAction.primary("Go")).click(e -> { }),
                        table(ROWS, model.table, new TablePage<>(List.of(new Row("r1", "One")), 1)));
            }
        }
        var good = new Good();
        var page = openProbe((view, p) -> good.of(p.tabled)).page();
        var ids = idsOf(page.getNode());
        assertThat(page.getNode().getId()).isEqualTo("tabled");
        assertThat(ids).contains("tabled.count", "tabled.go-action", "tabled.table", "r1").doesNotContain("tabled.r1");
        assertThat(ids).anyMatch(id -> id.startsWith("tabled.table") && id.contains("col-name"));
    }

    @Test
    void anchorsOfNodesWithoutIdStayWhenASiblingWithAnIdComesAndGoes() {
        BiFunction<ProbeView, Probe, UiNode> render = (view, p) -> {
            UiStack stack = UiStack.of(UiText.of("first"));
            if (p.flag) stack.child(UiText.of("flag", "flag"));
            return stack.child(UiText.of("second"));
        };
        var without = (UiStack) openProbe(render).page().getNode();
        var with = (UiStack) openProbe(p -> p.flag = true, render).page().getNode();
        assertThat(without.getId()).isEqualTo("sui-root");
        assertThat(without.getChildren()).extracting(UiNode::getId).containsExactly("sui-root~0", "sui-root~1");
        assertThat(with.getChildren()).extracting(UiNode::getId).containsExactly("sui-root~0", "flag", "sui-root~1");
    }

    @Test
    void anIdUsedTwiceFailsLoudly() {
        assertThatThrownBy(() -> openProbe((view, p) -> UiStack.of(UiText.of("x", "1"), UiText.of("x", "2"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("the id \"x\" is used twice on the page");
    }

    // ── mistakes ───────────────────────────────────────────────────────────

    @Test
    void onAndOfOutsideRenderAreRefused() {
        var loose = new Tally();
        assertThatThrownBy(() -> loose.on(UiAction.primary("x")).click(e -> { }))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("mount it with of(...)");
        assertThatThrownBy(() -> loose.of(new Tally.Model()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("call it in render");

        openProbe((view, p) -> view.tally.of(p.one));
        assertThatThrownBy(() -> lastProbe.tally.on(UiAction.primary("x")).click(e -> { }))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("only allowed while Tally.render() runs");
    }

    @Test
    void anEventFiredWhileRenderingOrOutsideAListenerIsRefused() {
        assertThatThrownBy(() -> openProbe((view, p) -> {
            view.tally.changed.fire(1);
            return view.tally.of(p.one);
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("an event fired while rendering");

        openProbe((view, p) -> view.tally.of(p.one));
        assertThatThrownBy(() -> lastProbe.tally.changed.fire(1))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("fired from outside its listeners");
    }

    @Test
    void twoMountsAtOnePlaceAreRefused() {
        assertThatThrownBy(() -> openProbe((view, p) -> UiStack.of(view.tally.of("t", p.one), view.tally.of("t", p.list.get(0)))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("is mounted twice at \"t\"");
    }

    @Test
    void aMountNameThatWouldBreakTheIdIsRefused() {
        for (String name : List.of("a b", "a/b", "", "a..b")) {
            assertThatThrownBy(() -> openProbe((view, p) -> view.tally.of(name, p.one)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("letters, digits");
        }
        assertThat(openProbe((view, p) -> view.tally.of("a.b", p.one)).page().getNode().getId()).isEqualTo("a.b");
    }
}
