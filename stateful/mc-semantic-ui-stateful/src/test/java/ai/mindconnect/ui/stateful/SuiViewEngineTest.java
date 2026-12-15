package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import ai.mindconnect.ui.stateful.store.VersionConflictException;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuiViewEngineTest {

    // ── views under test ───────────────────────────────────────────────────

    @SuiRoute("/counter")
    public static class CounterView extends SuiView<CounterView.Model> {
        public static class Model {
            int count;          // package-private on purpose: the natural way to write a model class
            String note = "";
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.count = params.queryInt("start", 0);
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            title("Counter " + model.count);
            UiDialog dialog = dialog("Dialog", UiText.of("dlg-body", "count is " + model.count));
            UiForm form = UiForm.of("note-form", null)
                    .field(UiField.text("note", "Note", model.note).asEditable())
                    .action(on(UiAction.primary("Save")).click(e -> {
                        model.note = e.value("note", "");
                        toast("saved");
                    }));
            return UiStack.of(
                    UiText.of("count", "Clicked " + model.count + " times"),
                    on(UiAction.primary("+1")).click(e -> model.count++),
                    on(UiAction.secondary("Dialog")).click(e -> openDialog(dialog)),
                    on(UiAction.secondary("Fail")).click(e -> { model.count = 999; throw new IllegalStateException("kaboom"); }),
                    on(UiAction.link("away", "Other")).click(e -> navigate(OtherView.class, Map.of("who", "bob"))),
                    on(UiAction.link("ext", "Docs")).click(e -> navigate("https://example.org/docs")),
                    form);
        }
    }

    @SuiRoute("/other")
    public static class OtherView extends SuiView<OtherView.Model> {
        public static class Model {
            public String who;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            Model model = new Model();
            model.who = params.query("who", "nobody");
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            UiTable t = UiTable.of("people", "People").column(UiColumn.of("name", "Name"));
            t.row(Map.of("id", "p-" + model.who, "name", model.who));
            t.rowAction(onRow(UiAction.secondary("Pick")).click(e -> model.who = e.rowId()));
            return UiStack.of(UiText.of("hello", "Hello " + model.who), t);
        }
    }

    /**
     * Shows data from outside the model, read before every render into a
     * transient field: the data behind a view, which may move on between calls.
     */
    @SuiRoute("/external")
    public static class ExternalDataView extends SuiView<ExternalDataView.Model> {
        public static class Model {
            int clicks;
            transient String data;
        }

        private final AtomicReference<String> data;

        ExternalDataView(AtomicReference<String> data) {
            this.data = data;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected void beforeRender(Model model) {
            model.data = data.get();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of(
                    UiText.of("data", "Data " + model.data),
                    UiText.of("clicks", "Clicks " + model.clicks),
                    on(UiAction.primary("More")).click(e -> model.clicks++));
        }
    }

    /** A state no client should be handed: several kilobytes that do not compress. */
    @SuiRoute("/big")
    public static class BigStateView extends SuiView<BigStateView.Model> {
        public static class Model {
            String blob;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            byte[] noise = new byte[6000];
            new SecureRandom().nextBytes(noise);
            Model model = new Model();
            model.blob = Base64.getEncoder().encodeToString(noise);
            return model;
        }

        @Override
        protected UiNode render(Model model) {
            return UiText.of("big", "size " + model.blob.length());
        }
    }

    // ── fixture ────────────────────────────────────────────────────────────

    static final byte[] KEY = "a key for the tests, 32 bytes at least, no secret".getBytes(StandardCharsets.UTF_8);

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final InMemoryViewStateStore store = new InMemoryViewStateStore();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final AtomicReference<String> externalData = new AtomicReference<>("v1");
    private final SuiViewEngine engine = engine(store);

    /** Settings for a mode: the client one with a key. */
    static SuiViewSettings settings(StateLocation location) {
        // Threshold 1.0: the test pages are tiny, and a patch that is bigger
        // than 60 % of them would be the budget speaking, not the diff.
        SuiViewSettings settings = SuiViewSettings.defaults().withFullPageThreshold(1.0).withStateLocation(location);
        return location == StateLocation.CLIENT ? settings.withClientStateKey(KEY) : settings;
    }

    private SuiViewEngine engine(ViewStateStore store) {
        return engine(store, settings(StateLocation.SERVER));
    }

    private SuiViewEngine engine(StateLocation location) {
        return engine(store, settings(location));
    }

    private SuiViewEngine engine(ViewStateStore store, SuiViewSettings settings) {
        var engine = new SuiViewEngine(mapper, store, settings, clock);
        engine.register(CounterView::new);
        engine.register(OtherView::new);
        engine.register(() -> new ExternalDataView(externalData));
        engine.register(BigStateView::new);
        return engine;
    }

    private static String idOf(SuiViewEngine.PageResponse r) {
        return r.page().getNavigate().substring(r.page().getNavigate().indexOf("_v=") + 3);
    }

    private SuiViewEngine.Response click(String id, String node, String owner) {
        return engine.event(id, node, "click", null, Map.of(), List.of(), owner, SuiViewEngine.ToastDelivery.INLINE, null);
    }

    private static List<UiPatch.Operation> ops(SuiViewEngine.Response r) {
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    private JsonNode json(Object value) {
        return mapper.valueToTree(value);
    }

    /**
     * One browser tab on an engine: it presents what the last answer told it
     * to — the instance id while the server keeps the state, the packet while
     * the client does — as the SPA would.
     */
    static final class Tab {
        final SuiViewEngine engine;
        final String owner;
        String reference;

        Tab(SuiViewEngine engine, String owner) {
            this.engine = engine;
            this.owner = owner;
        }

        SuiViewEngine.PageResponse open(String route, RouteParams params) {
            SuiViewEngine.PageResponse r = engine.open(route, params, owner, null);
            follow(r);
            return r;
        }

        SuiViewEngine.PageResponse open(String route) {
            return open(route, RouteParams.empty());
        }

        /** The page this tab is on, loaded again — a reload of the same instance. */
        SuiViewEngine.PageResponse reload() {
            SuiViewEngine.PageResponse r = engine.show(reference, owner, null);
            follow(r);
            return r;
        }

        SuiViewEngine.Response event(String node, String event, String row, Map<String, Object> payload,
                                     SuiViewEngine.ToastDelivery delivery) {
            SuiViewEngine.Response r = engine.event(reference, node, event, row, payload, List.of(), owner, delivery, null);
            follow(r);
            return r;
        }

        SuiViewEngine.Response click(String node) {
            return event(node, "click", null, Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        }

        private void follow(SuiViewEngine.Response r) {
            Map<String, String> headers = switch (r) {
                case SuiViewEngine.PageResponse page -> page.headers();
                case SuiViewEngine.PatchResponse patch -> patch.headers();
                case SuiViewEngine.RedirectResponse redirect -> Map.of();
            };
            if (headers.containsKey(SuiViewEndpoint.STATE_HEADER)) {
                reference = headers.get(SuiViewEndpoint.STATE_HEADER);
            } else if (r instanceof SuiViewEngine.PageResponse page) {
                reference = idOf(page);
            }
        }
    }

    private static String textOf(SuiViewEngine.PatchResponse r) {
        return r.patch().getPatches().get(0).getAttributes().get("text").toString();
    }

    // ── both modes ─────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void openRendersTheView(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        SuiViewEngine.PageResponse r = tab.open("/counter", RouteParams.of(Map.of("start", List.of("5"))));
        assertThat(r.page().getTitle()).isEqualTo("Counter 5");
        assertThat(r.version()).isEqualTo(1);
        assertThat(json(r.page()).at("/node/children/1/onClick/url").asText()).startsWith("/sui/s/").endsWith("/plus-1-action/click");
        assertThat(json(r.page()).at("/node/children/1/onClick/method").asText()).isEqualTo("POST");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anEventChangesStateAndAnswersWithTheDifference(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        SuiViewEngine.Response r = tab.click("plus-1-action");
        assertThat(r).isInstanceOf(SuiViewEngine.PatchResponse.class);
        assertThat(((SuiViewEngine.PatchResponse) r).version()).isEqualTo(2);
        assertThat(ops(r)).hasSize(1);
        assertThat(ops(r).get(0).getOp()).isEqualTo(UiPatch.Op.MERGE);
        assertThat(ops(r).get(0).getTargetId()).isEqualTo("count");
        assertThat(ops(r).get(0).getAttributes()).containsEntry("text", "Clicked 1 times");
        assertThat(textOf((SuiViewEngine.PatchResponse) tab.click("plus-1-action"))).isEqualTo("Clicked 2 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void payloadValuesReachTheHandlerAndToastsRideAlong(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        SuiViewEngine.Response r = tab.event("save-action", "click", null, Map.of("note", "hello"),
                SuiViewEngine.ToastDelivery.INLINE);
        UiPatch patch = ((SuiViewEngine.PatchResponse) r).patch();
        assertThat(patch.getToasts()).extracting(UiToast::getMessage).containsExactly("saved");
        // The handler read "hello" and the render shows it: the screen already does, so nothing to patch.
        // (Had the value not reached the state, the field would be patched back to "".)
        assertThat(patch.getPatches()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aDialogOpensFromAListener_andClosesWhenTheUserClosesIt(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        List<UiPatch.Operation> open = ops(tab.click("dialog-action"));
        assertThat(open).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getTargetId()).isEqualTo(TreeDiff.DIALOG_HOST_ID);
            assertThat(op.getNode()).isInstanceOf(UiDialog.class);
            assertThat(op.getNode().getId()).isEqualTo("dialog-dialog");
        });
        List<UiPatch.Operation> close = ops(tab.event("dialog-dialog", "close", null, Map.of(), SuiViewEngine.ToastDelivery.INLINE));
        assertThat(close).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.REMOVE);
            assertThat(op.getTargetId()).isEqualTo("dialog-dialog");
        });
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anEventForAControlThatIsGoneChangesNothing(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        assertThat(ops(tab.click("nope"))).isEmpty();
        assertThat(ops(tab.event("plus-1-action", "change", null, Map.of(), SuiViewEngine.ToastDelivery.INLINE))).isEmpty();
        assertThat(ops(tab.click("plus-1-action"))).singleElement()
                .satisfies(op -> assertThat(op.getAttributes()).containsEntry("text", "Clicked 1 times"));
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anotherOwnerSeesNothing(StateLocation location) {
        SuiViewEngine engine = engine(location);
        var alice = new Tab(engine, "alice");
        alice.open("/counter");
        var mallory = new Tab(engine, "mallory");
        mallory.reference = alice.reference;
        assertThatThrownBy(() -> mallory.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
        assertThatThrownBy(() -> engine.show(alice.reference, "mallory", null))
                .isInstanceOf(StatefulException.UnknownInstance.class);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aFailingHandlerLeavesTheStateAlone(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        assertThatThrownBy(() -> tab.click("fail-action"))
                .isInstanceOf(StatefulException.HandlerFailed.class)
                .hasRootCauseMessage("kaboom");
        // The handler set the count to 999 before it threw; nothing of that was kept.
        assertThat(textOf((SuiViewEngine.PatchResponse) tab.click("plus-1-action"))).isEqualTo("Clicked 1 times");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void navigatingToAnotherViewOpensItInTheSameResponse(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        SuiViewEngine.Response r = tab.click("away");
        assertThat(r).isInstanceOf(SuiViewEngine.PageResponse.class);
        var page = ((SuiViewEngine.PageResponse) r).page();
        assertThat(page.getNavigate()).startsWith("/other?");
        assertThat(json(page).at("/node/children/0/text").asText()).isEqualTo("Hello bob");
        // The tab is on the other view now: its next event goes there.
        assertThat(tab.event("pick-action", "click", "carol", Map.of(), SuiViewEngine.ToastDelivery.INLINE))
                .isInstanceOf(SuiViewEngine.PatchResponse.class);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void navigatingElsewhereIsARedirect(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        SuiViewEngine.Response r = tab.click("ext");
        assertThat(r).isInstanceOf(SuiViewEngine.RedirectResponse.class);
        assertThat(((SuiViewEngine.RedirectResponse) r).url()).isEqualTo("https://example.org/docs");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void rowActionsCarryTheRowIdAndTableColumnsStayStable(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        var json = json(tab.open("/other").page());
        assertThat(json.at("/node/children/1/rowActions/0/onClick/url").asText())
                .startsWith("/sui/s/").endsWith("/pick-action/click?row={id}");
        assertThat(json.at("/node/children/1/columns/0/id").asText()).isEqualTo("people-col-name");

        SuiViewEngine.Response r = tab.event("pick-action", "click", "p-nobody", Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        // The row id becomes the name; the greeting merges, the row is replaced (its id changed).
        assertThat(ops(r)).extracting(UiPatch.Operation::getOp)
                .containsExactlyInAnyOrder(UiPatch.Op.MERGE, UiPatch.Op.REPLACE);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aNoOpEventIsAnEmptyPatch(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/other");
        // Picking the row that is already picked changes nothing — and the
        // factory-made column ids must not make the table look changed.
        SuiViewEngine.Response r = tab.event("pick-action", "click", "nobody", Map.of(), SuiViewEngine.ToastDelivery.INLINE);
        assertThat(ops(r)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void idleInstancesExpire(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        clock.advance(Duration.ofMinutes(31));
        assertThatThrownBy(() -> tab.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void anInstanceInUseDoesNotExpire(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        tab.open("/counter");
        for (int i = 1; i <= 3; i++) {
            clock.advance(Duration.ofMinutes(20));
            assertThat(textOf((SuiViewEngine.PatchResponse) tab.click("plus-1-action"))).isEqualTo("Clicked " + i + " times");
        }
    }

    /** Every patch is computed against the page the answer before it left: the client must apply them in order. */
    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void everyPageAsksTheClientToFireItsTriggersOneAfterTheOther(StateLocation location) {
        var tab = new Tab(engine(location), "alice");
        assertThat(tab.open("/counter").page().getSequentialTriggers()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void unknownRouteIsRefused(StateLocation location) {
        assertThatThrownBy(() -> engine(location).open("/nowhere", RouteParams.empty(), "alice", null))
                .isInstanceOf(StatefulException.UnknownRoute.class);
    }

    // ── the server keeps the state ─────────────────────────────────────────

    @Test
    void openRendersAndAddressesTheInstance() {
        SuiViewEngine.PageResponse r = engine.open("/counter", RouteParams.of(Map.of("start", List.of("5"))), "alice", null);
        assertThat(r.page().getNavigate()).startsWith("/counter?_v=");
        assertThat(r.page().getRequestHeaders()).isNull();
        assertThat(r.headers()).containsExactly(Map.entry(SuiViewEndpoint.VERSION_HEADER, "1"));
        assertThat(store.load(idOf(r))).isPresent();
        assertThat(json(r.page()).at("/node/children/1/onClick/url").asText())
                .isEqualTo("/sui/s/" + idOf(r) + "/plus-1-action/click");
    }

    @Test
    void theStoreHoldsStateAndVersion() {
        String id = idOf(engine.open("/counter", RouteParams.empty(), "alice", null));
        click(id, "plus-1-action", "alice");
        assertThat(store.load(id).orElseThrow().getStateJson()).contains("\"count\":1");
        assertThatThrownBy(() -> click(id, "fail-action", "alice")).isInstanceOf(StatefulException.HandlerFailed.class);
        ViewInstance stored = store.load(id).orElseThrow();
        assertThat(stored.getVersion()).isEqualTo(2);
        assertThat(stored.getStateJson()).contains("\"count\":1");
    }

    @Test
    void deferredToastsAreShownByTheNextShow() {
        String id = idOf(engine.open("/counter", RouteParams.empty(), "alice", null));
        engine.event(id, "save-action", "click", null, Map.of("note", "x"), List.of(), "alice",
                SuiViewEngine.ToastDelivery.DEFERRED, null);
        SuiViewEngine.PageResponse shown = engine.show(id, "alice", null);
        assertThat(shown.page().getToasts()).extracting(UiToast::getMessage).containsExactly("saved");
        assertThat(engine.show(id, "alice", null).page().getToasts()).isNullOrEmpty();
    }

    @Test
    void anExpiredInstanceLeavesTheStore() {
        String id = idOf(engine.open("/counter", RouteParams.empty(), "alice", null));
        clock.advance(Duration.ofMinutes(31));
        assertThatThrownBy(() -> click(id, "plus-1-action", "alice")).isInstanceOf(StatefulException.UnknownInstance.class);
        assertThat(store.load(id)).isEmpty();
    }

    @Test
    void reapDropsWhatTheTimeoutSays() {
        engine.open("/counter", RouteParams.empty(), "alice", null);
        clock.advance(Duration.ofMinutes(10));
        engine.open("/counter", RouteParams.empty(), "alice", null);
        clock.advance(Duration.ofMinutes(25));
        assertThat(engine.reap()).isEqualTo(1);
        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void idleInstancesAreSweptByTheNextCallOnceTheReapIntervalHasPassed() {
        String idle = idOf(engine.open("/counter", RouteParams.empty(), "alice", null));
        clock.advance(Duration.ofMinutes(31));
        engine.open("/counter", RouteParams.empty(), "bob", null);
        assertThat(store.load(idle)).isEmpty();
        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void noReapIntervalSweepsNothingByItself() {
        SuiViewEngine lazy = engine(store, settings(StateLocation.SERVER).withReapInterval(Duration.ZERO));
        String idle = idOf(lazy.open("/counter", RouteParams.empty(), "alice", null));
        clock.advance(Duration.ofMinutes(31));
        lazy.open("/counter", RouteParams.empty(), "bob", null);
        assertThat(store.load(idle)).isPresent();
    }

    @Test
    void anInstanceWhoseRouteNowNamesAnotherViewIsGone() {
        String id = idOf(engine.open("/counter", RouteParams.empty(), "alice", null));
        ViewInstance stored = store.load(id).orElseThrow();
        stored.setViewClass("com.example.RemovedView");
        store.update(stored, stored.getVersion());
        assertThatThrownBy(() -> engine.show(id, "alice", null)).isInstanceOf(StatefulException.UnknownInstance.class);
    }

    @Test
    void aLostRaceIsRetriedOnceAgainstTheFreshState() {
        var flaky = new ViewStateStore() {
            final AtomicBoolean failOnce = new AtomicBoolean(true);

            @Override public Optional<ViewInstance> load(String id) { return store.load(id); }
            @Override public void insert(ViewInstance instance) { store.insert(instance); }
            @Override public void update(ViewInstance instance, long expectedVersion) {
                if (failOnce.getAndSet(false)) {
                    // Somebody else got there first: bump the stored version under us.
                    ViewInstance other = store.load(instance.getId()).orElseThrow();
                    other.setVersion(other.getVersion() + 1);
                    store.update(other, expectedVersion);
                    throw new VersionConflictException(instance.getId(), expectedVersion, other.getVersion());
                }
                store.update(instance, expectedVersion);
            }
            @Override public void touch(String id, Instant at) { store.touch(id, at); }
            @Override public void delete(String id) { store.delete(id); }
            @Override public int expireIdle(Instant idleBefore) { return store.expireIdle(idleBefore); }
            @Override public int trimOwner(String owner, int keep) { return store.trimOwner(owner, keep); }
        };
        SuiViewEngine racy = engine(flaky);
        String id = idOf(racy.open("/counter", RouteParams.empty(), "alice", null));
        SuiViewEngine.Response r = racy.event(id, "plus-1-action", "click", null, Map.of(), List.of(), "alice",
                SuiViewEngine.ToastDelivery.INLINE, null);
        assertThat(((SuiViewEngine.PatchResponse) r).version()).isEqualTo(3);
        assertThat(store.load(id).orElseThrow().getStateJson()).contains("\"count\":1");
    }

    @Test
    void ownerInstanceCountIsBounded() {
        SuiViewEngine bounded = engine(store, settings(StateLocation.SERVER).withMaxInstancesPerOwner(2));
        for (int i = 0; i < 5; i++) {
            clock.advance(Duration.ofSeconds(1));
            bounded.open("/counter", RouteParams.empty(), "alice", null);
        }
        assertThat(store.size()).isEqualTo(2);
    }

    // ── the client keeps the state ─────────────────────────────────────────

    @Test
    void theClientIsHandedThePacketAndTheServerStoresNothing() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        SuiViewEngine.PageResponse opened = tab.open("/counter", RouteParams.of(Map.of("start", List.of("7"))));
        assertThat(opened.page().getNavigate()).isEqualTo("/counter?start=7");
        assertThat(opened.page().getRequestHeaders()).containsOnlyKeys(SuiViewEndpoint.STATE_HEADER);
        assertThat(opened.headers()).containsOnlyKeys(SuiViewEndpoint.STATE_HEADER);
        assertThat(opened.page().getRequestHeaders().get(SuiViewEndpoint.STATE_HEADER))
                .isEqualTo(opened.headers().get(SuiViewEndpoint.STATE_HEADER))
                .startsWith("1.");
        assertThat(json(opened.page()).at("/node/children/1/onClick/url").asText()).isEqualTo("/sui/s/client/plus-1-action/click");

        tab.click("plus-1-action");
        tab.click("dialog-action");
        tab.event("save-action", "click", null, Map.of("note", "x"), SuiViewEngine.ToastDelivery.DEFERRED);
        tab.click("away");
        assertThat(store.size()).isZero();
        assertThat(tab.engine.reap()).isZero();
    }

    @Test
    void eachAnswerCarriesTheNextPacket_anOldOneReplaysTheOldState() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        tab.open("/counter");
        String first = tab.reference;
        tab.click("plus-1-action");
        assertThat(tab.reference).isNotEqualTo(first);
        assertThat(textOf((SuiViewEngine.PatchResponse) tab.click("plus-1-action"))).isEqualTo("Clicked 2 times");
        // A packet is the state it was issued with; nothing on the server knows a newer one.
        tab.reference = first;
        assertThat(textOf((SuiViewEngine.PatchResponse) tab.click("plus-1-action"))).isEqualTo("Clicked 1 times");
    }

    @Test
    void aTamperedPacketIsAnUnknownInstance() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        tab.open("/counter");
        String packet = tab.reference;
        int bodyAt = packet.indexOf('.') + 5;
        char flipped = packet.charAt(bodyAt) == 'A' ? 'B' : 'A';
        tab.reference = packet.substring(0, bodyAt) + flipped + packet.substring(bodyAt + 1);
        assertThatThrownBy(() -> tab.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
        tab.reference = packet.substring(0, packet.lastIndexOf('.') + 1) + "c2lnbmF0dXJl";
        assertThatThrownBy(() -> tab.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
        tab.reference = "not a packet";
        assertThatThrownBy(() -> tab.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
        tab.reference = null;
        assertThatThrownBy(() -> tab.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
    }

    @Test
    void anotherKeyTrustsNoPacket() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        tab.open("/counter");
        byte[] otherKey = "another key, also 32 bytes or more, for the tests".getBytes(StandardCharsets.UTF_8);
        var stranger = new Tab(engine(store, settings(StateLocation.CLIENT).withClientStateKey(otherKey)), "alice");
        stranger.reference = tab.reference;
        assertThatThrownBy(() -> stranger.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
    }

    @Test
    void aPacketForAViewTheRouteNoLongerNamesIsAnUnknownInstance() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        tab.open("/counter");
        // The same key, but /counter is another class there now — a redeploy that moved the route.
        @SuiRoute("/counter")
        class RenamedCounterView extends SuiView<CounterView.Model> {
            @Override protected CounterView.Model initialModel(RouteParams params) { return new CounterView.Model(); }
            @Override protected UiNode render(CounterView.Model model) {
                return UiStack.of(on(UiAction.primary("+1")).click(e -> model.count++));
            }
        }
        var other = new SuiViewEngine(mapper, store, settings(StateLocation.CLIENT), clock);
        other.register(RenamedCounterView::new);
        var moved = new Tab(other, "alice");
        moved.reference = tab.reference;
        assertThatThrownBy(() -> moved.click("plus-1-action")).isInstanceOf(StatefulException.UnknownInstance.class);
    }

    /** Data in a transient field is not in the packet: the old page cannot be rendered again. */
    @Test
    void whenTheDataMovedOnTheAnswerIsTheWholePage() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        tab.open("/external");
        assertThat(tab.click("more-action")).isInstanceOf(SuiViewEngine.PatchResponse.class);

        externalData.set("v2");
        SuiViewEngine.Response r = tab.click("more-action");
        // The client's page still says v1; a patch against what it never got could not apply.
        assertThat(r).isInstanceOf(SuiViewEngine.PageResponse.class);
        var page = json(((SuiViewEngine.PageResponse) r).page());
        assertThat(page.at("/node/children/0/text").asText()).isEqualTo("Data v2");
        assertThat(page.at("/node/children/1/text").asText()).isEqualTo("Clicks 2");
        assertThat(((SuiViewEngine.PageResponse) r).page().getRequestHeaders()).containsKey(SuiViewEndpoint.STATE_HEADER);
        // And from that page on, patches again.
        assertThat(tab.click("more-action")).isInstanceOf(SuiViewEngine.PatchResponse.class);
    }

    @Test
    void aStateTooBigForThePacketFailsNamingTheViewAndTheSize() {
        var tab = new Tab(engine(StateLocation.CLIENT), "alice");
        assertThatThrownBy(() -> tab.open("/big"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(BigStateView.class.getName())
                .hasMessageContaining("over the limit of 4096")
                .hasMessageMatching("(?s).* hands the client \\d+ bytes of state.*")
                .hasMessageContaining("transient")
                .hasMessageContaining("beforeRender");
    }

    @Test
    void clientStateWithoutAKeyFailsWhenTheEngineIsBuilt() {
        var keyless = SuiViewSettings.defaults().withStateLocation(StateLocation.CLIENT);
        assertThatThrownBy(() -> new SuiViewEngine(mapper, store, keyless, clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("withClientStateKey");
        assertThatThrownBy(() -> SuiViewSettings.defaults().withClientStateKey(new byte[16]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(settings(StateLocation.CLIENT).toString()).contains("clientStateKey=set").doesNotContain("Spec");
    }

    /** A clock the tests can move. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) { this.now = now; }
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
